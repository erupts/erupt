package xyz.erupt.ai.resume;

import dev.langchain4j.data.message.ChatMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.lang.Nullable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import xyz.erupt.ai.config.AiProp;
import xyz.erupt.ai.constants.AiConst;
import xyz.erupt.ai.constants.ChatSenderType;
import xyz.erupt.ai.constants.SseEvent;
import xyz.erupt.ai.core.LlmCore;
import xyz.erupt.ai.core.LlmRequest;
import xyz.erupt.ai.core.SseListener;
import xyz.erupt.ai.model.AiChatMessage;
import xyz.erupt.ai.model.LLM;
import xyz.erupt.ai.model.LLMAgent;
import xyz.erupt.ai.service.LLMService;
import xyz.erupt.ai.vo.ToolCallRecord;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.jpa.dao.EruptDao;
import xyz.erupt.upms.service.EruptSessionService;

import jakarta.annotation.Resource;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Runs chat generations in background tasks and streams their cached events to one or
 * more SSE subscribers. Only active when {@code erupt.ai.resumable-stream} is enabled;
 * the legacy path in {@link LLMService#sendSse} stays untouched.
 */
@Service
@Slf4j
public class ResumableChatService {

    // How long a finished reply holds the terminal event open for a pending chat title
    private static final long TITLE_WAIT_SECONDS = 20;

    // Fallback delay before forcing a terminal event when a stopped upstream stream ignores interrupts
    private static final long STOP_FALLBACK_MS = 200;

    @Resource
    private AiProp aiProp;

    @Resource
    private EruptDao eruptDao;

    @Resource
    private EruptSessionService eruptSessionService;

    @Resource
    private LLMService llmService;

    @Resource
    private StreamEventStore eventStore;

    @Resource(name = "aiStreamGenerationExecutor")
    private Executor executor;

    private final Clock clock;

    private final Map<String, Generation> active = new ConcurrentHashMap<>();

    public ResumableChatService(@Nullable Clock clock) {
        this.clock = null == clock ? Clock.systemUTC() : clock;
    }

    /**
     * Registers a new generation and submits it to the background executor after the
     * current transaction commits (so the user message exists before the model reads it).
     */
    public String start(MetaContext metaContext, Boolean autoToolCall, LLMAgent llmAgent,
                        LlmCore llm, LLM llmModel, AiChatMessage chatMessage,
                        String userMessage, List<ChatMessage> chatContext,
                        String contextPrompt, CompletableFuture<String> title, Long userId) {
        synchronized (active) {
            long running = active.values().stream()
                    .filter(g -> !g.terminalSent.get())
                    .count();
            int globalMax = aiProp.getMaxConcurrentGenerationsTotal();
            if (globalMax > 0 && running >= globalMax) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                        "Too many active generations (limit " + globalMax + ")");
            }
            int max = aiProp.getMaxConcurrentGenerationsPerUser();
            long userRunning = active.values().stream()
                    .filter(g -> userId.equals(g.userId) && !g.terminalSent.get())
                    .count();
            if (max > 0 && userRunning >= max) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                        "Too many concurrent generations for this user (limit " + max + ")");
            }
            String generationId = UUID.randomUUID().toString();
            Generation generation = new Generation(generationId, metaContext, autoToolCall, llmAgent,
                    llm, llmModel, chatMessage, userMessage, chatContext, contextPrompt, title, userId);
            if (!eventStore.tryAcquireActive(generationId, userId, clock.millis())) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                        "Too many active generations across instances");
            }
            try {
                eventStore.register(new GenerationRecord(generationId, chatMessage.getChatId(), userId, clock.millis()));
            } catch (StreamLimitExceededException e) {
                eventStore.releaseActive(generationId);
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                        "Generation event cache is full; retry later");
            }
            active.put(generationId, generation);
            submitGeneration(generation);
            return generationId;
        }
    }

    /**
     * Submits the worker after transaction commit. A rejected submission must still release
     * the quota slot and cache a terminal error so an already-attached SSE subscriber cannot hang.
     */
    private void submitGeneration(Generation generation) {
        afterCommit(() -> {
            try {
                executor.execute(() -> run(generation));
            } catch (RejectedExecutionException e) {
                log.warn("Generation executor rejected generation {}: {}", generation.generationId, e.getMessage());
                finishWithError(generation, "Generation queue is full; please retry");
                active.remove(generation.generationId);
                eventStore.releaseActive(generation.generationId);
            }
        });
    }

    public long currentSeq(String generationId) {
        return eventStore.currentSeq(generationId);
    }

    private void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    public GenerationRecord getGeneration(String generationId) {
        return eventStore.find(generationId);
    }

    /**
     * Subscribes an SSE connection to a generation. Replays cached events with seq > lastSeq
     * and then streams live events, deduplicating by seq. A dropped connection only closes
     * the subscription; the background generation is unaffected.
     */
    public SseEmitter subscribe(GenerationRecord record, long lastSeq) {
        StreamSubscription subscription = eventStore.subscribe(record.getGenerationId(), lastSeq);
        if (null == subscription) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Generation expired or not found");
        }
        SseEmitter emitter = new SseEmitter(aiProp.getSseTimeout());
        emitter.onTimeout(subscription::close);
        emitter.onError(t -> subscription.close());
        emitter.onCompletion(subscription::close);
        try {
            executor.execute(() -> streamEvents(record.getGenerationId(), lastSeq, subscription, emitter));
        } catch (RejectedExecutionException e) {
            subscription.close();
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Stream subscriber queue is full");
        }
        return emitter;
    }

    private void streamEvents(String generationId, long lastSeq, StreamSubscription subscription, SseEmitter emitter) {
        long lastSent = lastSeq;
        boolean done = false;
        long deadline = clock.millis() + Math.max(1000L, aiProp.getSseTimeout());
        try {
            for (StreamEvent event : subscription.replay()) {
                if (event.getSeq() > lastSent) {
                    sendEvent(emitter, event);
                    lastSent = event.getSeq();
                }
                if (event.isTerminal()) {
                    done = true;
                    break;
                }
            }
            while (!done) {
                StreamEvent event = subscription.poll(500);
                if (null == event) {
                    if (subscription.isClosed()) {
                        break;
                    }
                    if (eventStore.find(generationId) == null) {
                        sendEvent(emitter, new StreamEvent(generationId, lastSent + 1,
                                SseEvent.TOKEN, "Generation expired", clock.millis()));
                        sendEvent(emitter, new StreamEvent(generationId, lastSent + 2,
                                SseEvent.DONE, null, clock.millis()));
                        break;
                    }
                    if (clock.millis() >= deadline) {
                        sendEvent(emitter, new StreamEvent(generationId, lastSent + 1,
                                SseEvent.TOKEN, "Stream timed out", clock.millis()));
                        sendEvent(emitter, new StreamEvent(generationId, lastSent + 2,
                                SseEvent.DONE, null, clock.millis()));
                        break;
                    }
                    continue;
                }
                if (event.getSeq() > lastSent) {
                    sendEvent(emitter, event);
                    lastSent = event.getSeq();
                }
                if (event.isTerminal()) done = true;
            }
            if (done) emitter.complete();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            // Client closed the SSE connection; generation keeps running in the background
            log.debug("SSE subscription ended for generation {}: {}", generationId, e.getMessage());
        } finally {
            subscription.close();
        }
    }

    private void sendEvent(SseEmitter emitter, StreamEvent event) throws Exception {
        emitter.send(SseEmitter.event()
                .id(String.valueOf(event.getSeq()))
                .data(GsonFactory.getGson().toJson(event.toSseBody())));
    }

    /** Stops all active generations of a chat and caches their terminal event. */
    public void stopByChatId(Long chatId) {
        llmService.stopChat(chatId);
        // Redis backend raises a cluster-wide stop signal so the owning instance's worker
        // observes the stop even when /stop lands on another node.
        eventStore.requestStop(chatId);
        List<Generation> targets;
        synchronized (active) {
            targets = active.values().stream().filter(g -> chatId.equals(g.chatId)).toList();
        }
        for (Generation generation : targets) {
            generation.stopped.set(true);
            generation.stopReason = "stopped";
            Thread worker = generation.worker;
            if (null != worker) worker.interrupt();
            try {
                executor.execute(() -> {
                    try {
                        Thread.sleep(STOP_FALLBACK_MS);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    if (!generation.terminalSent.get()) finishStopped(generation, "stopped", false);
                });
            } catch (RejectedExecutionException e) {
                finishStopped(generation, "stopped", false);
            }
        }
    }

    /** Scheduled watchdog enforcing the single-generation duration limit. */
    @Scheduled(fixedDelay = 1000)
    public void checkTimeouts() {
        long max = aiProp.getMaxGenerationDuration().toMillis();
        if (max <= 0) return;
        long now = clock.millis();
        for (Generation generation : active.values()) {
            if (now - generation.startedAtMillis >= max && !generation.stopped.get()) {
                finishStopped(generation, "timeout", true);
            }
        }
    }

    private void run(Generation g) {
        try {
            MetaContext.set(g.metaContext);
            MetaContext.registerVar(AiConst.VAR_CHAT_ID, g.chatId);
            g.worker = Thread.currentThread();
            eruptSessionService.remove(AiConst.CHAT_STOP_KEY + g.chatId);
            LlmRequest llmRequest = g.llmModel.toLlmRequest();
            if (null != g.llmAgent) {
                g.llmAgent.mergeToLLmRequest(llmRequest);
                llmRequest.setAgentPrompt(llmService.resolveAgentPrompt(g.llmAgent));
            }
            llmRequest.setAutoCallTool(g.autoToolCall);
            llmRequest.setSystemPromptProviders(true);
            llmRequest.setContextPrompt(g.contextPrompt);
            g.title.whenComplete((text, error) -> {
                if (null != text && !g.stopped.get() && !g.terminalSent.get()) {
                    append(g, SseEvent.TITLE, text);
                }
            });
            g.llm.chatSse(llmRequest, g.userMessage,
                    llmService.readImages(g.chatMessage.getImages()), g.chatContext,
                    it -> onStreamEvent(g, it));
        } catch (Exception e) {
            log.error("Resumable LLM error [{}]: {}", g.generationId, e.getMessage(), e);
            if (g.stopped.get()) {
                finishStopped(g, null == g.stopReason ? "stopped" : g.stopReason, false);
            } else {
                finishWithError(g, e.toString());
            }
        } finally {
            // Upstream adapters may return silently after an interrupt without emitting a finish
            // event; always guarantee a cached terminal event so subscribers cannot hang.
            if (!g.terminalSent.get()) {
                finishStopped(g, null == g.stopReason ? "stopped" : g.stopReason, false);
            }
            active.remove(g.generationId);
            eventStore.releaseActive(g.generationId);
            MetaContext.remove();
        }
    }

    private void onStreamEvent(Generation g, SseListener it) {
        if (g.stopped.get() || g.terminalSent.get()) return;
        if (null != it.getToolResult()) {
            g.toolCallList.add(new ToolCallRecord(it.getToolName(), it.getToolArgs(),
                    it.getToolResult(), java.time.LocalDateTime.now()));
        } else if (null != it.getThrowable()) {
            String message = it.getThrowable().getMessage();
            if (!g.partialText.isEmpty()) message = "\n\n" + message;
            finishWithError(g, message);
        } else if (it.isFinish()) {
            finishNormally(g, it);
        } else if (null != it.getCurrMessage()) {
            (it.isThinking() ? g.partialThinking : g.partialText).append(it.getCurrMessage());
            if (g.stopped.get()) {
                finishStopped(g, null == g.stopReason ? "stopped" : g.stopReason, false);
                return;
            }
            if (durationExceeded(g)) {
                finishStopped(g, "timeout", true);
                return;
            }
            if (eventStore.isStopRequested(g.chatId)
                    || (llmService.isChatStopped(g.chatId) && stopCheckDue(g))) {
                finishStopped(g, "stopped", false);
                return;
            }
            appendChunkedToken(g, it.getCurrMessage());
        }
        if (null != it.getCall() && !g.stopped.get() && !g.terminalSent.get()) {
            append(g, SseEvent.CALL, it.getCall());
        }
    }

    private boolean stopCheckDue(Generation g) {
        long now = clock.millis();
        if (now - g.lastStopCheck.get() < 500) return false;
        g.lastStopCheck.set(now);
        return true;
    }

    private boolean durationExceeded(Generation g) {
        long max = aiProp.getMaxGenerationDuration().toMillis();
        return max > 0 && clock.millis() - g.startedAtMillis >= max;
    }

    private void appendChunkedToken(Generation g, String text) {
        if (null == text) return;
        int chunkSize = Math.max(1, aiProp.getMessageChunkSize());
        if (text.length() > chunkSize) {
            append(g, SseEvent.CALL, null);
            for (int i = 0; i < text.length(); i += chunkSize) {
                if (g.stopped.get() || g.terminalSent.get() || eventStore.isStopRequested(g.chatId)) return;
                int end = Math.min(i + chunkSize, text.length());
                append(g, SseEvent.TOKEN, text.substring(i, end));
                if (aiProp.getMessageDelay() > 0) {
                    try {
                        Thread.sleep(aiProp.getMessageDelay());
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        } else {
            append(g, SseEvent.TOKEN, text);
            append(g, SseEvent.CALL, null);
        }
    }

    private void finishNormally(Generation g, SseListener it) {
        if (g.stopped.get()) {
            finishStopped(g, null == g.stopReason ? "stopped" : g.stopReason, false);
            return;
        }
        if (!g.terminalSent.compareAndSet(false, true)) return;
        try {
            String titleText = g.title.get(TITLE_WAIT_SECONDS, TimeUnit.SECONDS);
            if (null != titleText) append(g, SseEvent.TITLE, titleText);
            String message = it.getAiMessage() != null && it.getAiMessage().text() != null
                    ? it.getAiMessage().text() : "";
            String thinking = it.getAiMessage() != null ? it.getAiMessage().thinking() : null;
            String toolCalls = g.toolCallList.isEmpty() ? null : GsonFactory.getGson().toJson(g.toolCallList);
            if (null != it.getUsage()) g.chatMessage.setTokens(it.getUsage().inputTokenCount());
            eruptDao.mergeAndFlush(g.chatMessage);
            eruptDao.persistAndFlush(AiChatMessage.create(g.chatId, g.llmModel.getLlm(),
                    g.llmModel.getModel(), ChatSenderType.MODEL, message, thinking, toolCalls,
                    null == it.getUsage() ? 0 : it.getUsage().outputTokenCount()));
            append(g, SseEvent.DONE, null);
        } catch (Exception e) {
            log.error("Failed to persist completed generation [{}]: {}", g.generationId, e.getMessage(), e);
            append(g, SseEvent.DONE, null);
        }
    }

    private void finishWithError(Generation g, String reason) {
        if (!g.terminalSent.compareAndSet(false, true)) return;
        g.stopped.set(true);
        g.stopReason = "error";
        String safeReason = null == reason ? "error" : (reason.length() > 200 ? reason.substring(0, 200) : reason);
        llmService.stopChat(g.chatId);
        String content = g.partialText + (g.partialText.isEmpty() ? safeReason : "\n\n" + safeReason);
        String toolCalls = g.toolCallList.isEmpty() ? null : GsonFactory.getGson().toJson(g.toolCallList);
        AiChatMessage error = AiChatMessage.create(g.chatId, g.llmModel.getLlm(), g.llmModel.getModel(),
                ChatSenderType.MODEL, content,
                g.partialThinking.isEmpty() ? null : g.partialThinking.toString(), toolCalls, 0);
        error.setInterrupted(true);
        try {
            eruptDao.persistAndFlush(error);
        } catch (Exception e) {
            log.error("Failed to persist failed generation [{}]: {}", g.generationId, e.getMessage(), e);
        } finally {
            eventStore.appendTerminal(g.generationId, safeReason);
            eventStore.releaseActive(g.generationId);
            interruptWorker(g);
        }
    }

    private void finishStopped(Generation g, String reason, boolean raiseStopSignal) {
        if (!g.terminalSent.compareAndSet(false, true)) return;
        g.stopped.set(true);
        g.stopReason = null == reason ? "stopped" : reason;
        // Only raise the stop signal when terminating due to timeout: stopByChatId has already
        // raised it, and re-raising it later (e.g. from the fallback) could stop a new generation
        if (raiseStopSignal) llmService.stopChat(g.chatId);
        String toolCalls = g.toolCallList.isEmpty() ? null : GsonFactory.getGson().toJson(g.toolCallList);
        AiChatMessage stopped = AiChatMessage.create(g.chatId, g.llmModel.getLlm(), g.llmModel.getModel(),
                ChatSenderType.MODEL, g.partialText.isEmpty() ? null : g.partialText.toString(),
                g.partialThinking.isEmpty() ? null : g.partialThinking.toString(), toolCalls, 0);
        stopped.setInterrupted(true);
        try {
            eruptDao.persistAndFlush(stopped);
        } catch (Exception e) {
            log.error("Failed to persist stopped generation [{}]: {}", g.generationId, e.getMessage(), e);
        } finally {
            append(g, SseEvent.DONE, null);
            eventStore.releaseActive(g.generationId);
            interruptWorker(g);
        }
    }

    private void interruptWorker(Generation g) {
        Thread worker = g.worker;
        if (null != worker && worker != Thread.currentThread()) worker.interrupt();
    }

    private StreamEvent append(Generation g, SseEvent event, String data) {
        try {
            return eventStore.append(g.generationId, event, data);
        } catch (StreamLimitExceededException e) {
            log.warn("Generation {} hit event cache limit: {}", g.generationId, e.getMessage());
            finishWithError(g, "Generation terminated: " + e.getMessage());
            return null;
        }
    }

    private final class Generation {
        final String generationId;
        final MetaContext metaContext;
        final Boolean autoToolCall;
        final LLMAgent llmAgent;
        final LlmCore llm;
        final LLM llmModel;
        final AiChatMessage chatMessage;
        final String userMessage;
        final List<ChatMessage> chatContext;
        final String contextPrompt;
        final CompletableFuture<String> title;
        final Long userId;
        final Long chatId;
        final long startedAtMillis;
        final StringBuilder partialText = new StringBuilder();
        final StringBuilder partialThinking = new StringBuilder();
        final List<ToolCallRecord> toolCallList = Collections.synchronizedList(new ArrayList<>());
        final AtomicBoolean stopped = new AtomicBoolean(false);
        final AtomicBoolean terminalSent = new AtomicBoolean(false);
        final AtomicLong lastStopCheck;
        volatile Thread worker;
        volatile String stopReason;

        Generation(String generationId, MetaContext metaContext, Boolean autoToolCall, LLMAgent llmAgent,
                   LlmCore llm, LLM llmModel, AiChatMessage chatMessage, String userMessage,
                   List<ChatMessage> chatContext, String contextPrompt, CompletableFuture<String> title,
                   Long userId) {
            this.generationId = generationId;
            this.metaContext = metaContext;
            this.autoToolCall = autoToolCall;
            this.llmAgent = llmAgent;
            this.llm = llm;
            this.llmModel = llmModel;
            this.chatMessage = chatMessage;
            this.userMessage = userMessage;
            this.chatContext = chatContext;
            this.contextPrompt = contextPrompt;
            this.title = title;
            this.userId = userId;
            this.chatId = chatMessage.getChatId();
            this.startedAtMillis = clock.millis();
            this.lastStopCheck = new AtomicLong(startedAtMillis - 500);
        }
    }

}
