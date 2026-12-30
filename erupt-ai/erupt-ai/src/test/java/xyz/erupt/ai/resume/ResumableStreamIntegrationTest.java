package xyz.erupt.ai.resume;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.output.TokenUsage;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.PropertyValues;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.servlet.server.ServletWebServerFactory;
import org.springframework.context.annotation.AnnotationConfigUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.CommonAnnotationBeanPostProcessor;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import xyz.erupt.ai.config.AiProp;
import xyz.erupt.ai.constants.SseEvent;
import xyz.erupt.ai.controller.ChatController;
import xyz.erupt.ai.core.LlmCore;
import xyz.erupt.ai.core.LlmRequest;
import xyz.erupt.ai.core.SseListener;
import xyz.erupt.ai.model.AiChat;
import xyz.erupt.ai.model.AiChatMessage;
import xyz.erupt.ai.model.LLM;
import xyz.erupt.ai.service.ChatTitleService;
import xyz.erupt.ai.service.LLMService;
import xyz.erupt.core.controller.advice.EruptExceptionAdvice;
import xyz.erupt.core.constant.EruptRestPath;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.prop.EruptProp;
import xyz.erupt.core.service.EruptFileService;
import xyz.erupt.core.service.EruptUploadCeiling;
import xyz.erupt.core.util.EruptSpringUtil;
import xyz.erupt.jpa.dao.EruptDao;
import xyz.erupt.jpa.dao.EruptLambdaQuery;
import xyz.erupt.upms.model.EruptUserVo;
import xyz.erupt.upms.service.EruptSessionService;
import xyz.erupt.upms.service.EruptUserService;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Real HTTP SSE integration tests over an embedded Tomcat with a deterministic fake model
 * stream (no network calls, no API keys, no paid models). Covers reconnect replay, race,
 * stop, TTL, legacy switch-off, ownership, concurrency and duration limits.
 */
@SpringBootTest(classes = ResumableStreamIntegrationTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public class ResumableStreamIntegrationTest {

    private static final String FAKE_CODE = "fake-resume-stream";

    private static final long OWNER_UID = 1L;

    private static final AtomicLong CHAT_SEQ = new AtomicLong(100L);

    @LocalServerPort
    private int port;

    @Autowired
    private AiProp aiProp;

    @Autowired
    private MutableClock clock;

    @Autowired
    private StreamEventStore eventStore;

    @Autowired
    private FakeEruptDao fakeDao;

    @Autowired
    private FakeEruptSessionService fakeSession;

    @Autowired
    private AtomicLong currentUid;

    @Autowired
    private ResumableChatService resumableChatService;

    @Autowired
    @org.springframework.beans.factory.annotation.Qualifier("aiStreamGenerationExecutor")
    private Executor normalExecutor;

    private FakeLlmCore fakeModel;

    private long chatId;

    private final long otherUserChatId = 20L;

    @BeforeEach
    public void setUp() {
        aiProp.setResumableStream(true);
        aiProp.setAutoTitle(false);
        aiProp.setMessageChunkSize(100);
        aiProp.setMessageDelay(0);
        aiProp.setMaxConcurrentGenerationsPerUser(3);
        aiProp.setMaxConcurrentGenerationsTotal(64);
        aiProp.setMaxGenerationDuration(Duration.ofMinutes(10));
        aiProp.setEventCacheTtl(Duration.ofMinutes(30));
        aiProp.setMaxEventsPerGeneration(4096);
        aiProp.setMaxEventBytesPerGeneration(4L * 1024 * 1024);
        aiProp.setMaxCachedGenerations(256);
        aiProp.setMaxCachedEvents(100_000);
        aiProp.setMaxCachedBytes(64L * 1024 * 1024);
        aiProp.setMaxBufferedEventsPerSubscriber(1024);
        aiProp.setSseTimeout(60_000L);
        // Move the shared test clock forward beyond TTL so prior tests' cached generations
        // are purged and global cap tests stay isolated.
        clock.advanceMillis(Duration.ofHours(1).toMillis());
        eventStore.purgeExpired();
        currentUid.set(OWNER_UID);
        fakeDao.clear();
        fakeSession.clear();
        chatId = CHAT_SEQ.incrementAndGet();
        fakeDao.chats.put(chatId, chat(chatId, OWNER_UID));
        fakeDao.chats.put(otherUserChatId, chat(otherUserChatId, 2L));
        fakeModel = FakeLlmCore.create(FAKE_CODE, 12, 25);
    }

    private static AiChat chat(Long id, Long uid) {
        AiChat chat = new AiChat();
        chat.setId(id);
        chat.setTitle("Test chat " + id);
        chat.setEruptUser(new EruptUserVo(uid));
        return chat;
    }

    // --- 1. Disconnect mid-stream, reconnect with Last-Event-ID: no gaps, no duplicates ---

    @Test
    public void reconnectReplaysMissingEventsAndTerminalWithoutGapsOrDuplicates() throws Exception {
        String generationId;
        try (SseConnection first = send(chatId, "hello")) {
            List<SseRecord> initial = first.readUntil(3, 5000);
            assertEquals(3, initial.size());
            assertEquals(List.of(1L, 2L, 3L), initial.stream().map(SseRecord::seq).toList());
            generationId = initial.get(0).generationId();
            assertNotNull(generationId);
        }
        // The HTTP connection is closed; generation must continue on the background thread

        try (SseConnection resumed = resume(chatId, generationId, null, "3")) {
            List<SseRecord> replayed = resumed.readUntilDone(10_000);
            assertEquals(10, replayed.stream().filter(r -> r.event() == SseEvent.TOKEN).count(), "events=" + replayed);
            assertEquals(22, replayed.size(), "all remaining events must be replayed");
            assertEquals(List.of(4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L, 12L, 13L,
                            14L, 15L, 16L, 17L, 18L, 19L, 20L, 21L, 22L, 23L, 24L, 25L),
                    replayed.stream().map(SseRecord::seq).toList(), "seq must be strictly continuous");
            assertEquals(SseEvent.DONE, replayed.get(replayed.size() - 1).event());
        }
        AiChatMessage modelMessage = fakeDao.lastModelMessage(chatId);
        assertNotNull(modelMessage);
        assertNotEquals(Boolean.TRUE, modelMessage.getInterrupted(), "completed generation must not be interrupted");
    }

    // --- 2. Race: cached replay while new chunks arrive ---

    @Test
    public void reconnectDuringActiveAppendHasNoGapOrDuplicate() throws Exception {
        fakeModel = FakeLlmCore.create(FAKE_CODE, 40, 5);
        String generationId;
        try (SseConnection first = send(chatId, "race")) {
            List<SseRecord> initial = first.readUntil(5, 5000);
            generationId = initial.get(0).generationId();
        }
        // Reconnect with lastSeq=0, i.e. full replay overlapped by live append
        try (SseConnection resumed = resume(chatId, generationId, null, null)) {
            List<SseRecord> all = resumed.readUntilDone(10_000);
            List<Long> seqs = all.stream().map(SseRecord::seq).toList();
            assertEquals(seqs.size(), seqs.stream().distinct().count(), "duplicate seq");
            for (int i = 1; i <= seqs.size(); i++) {
                assertEquals((long) i, seqs.get(i - 1), "missing seq " + i);
            }
            assertEquals(40, all.stream().filter(r -> r.event() == SseEvent.TOKEN).count());
        }
    }

    // --- 3. Active stop terminates background generation and marks interrupted ---

    @Test
    public void activeStopTerminatesBackgroundGenerationAndPersistsInterrupted() throws Exception {
        fakeModel = FakeLlmCore.create(FAKE_CODE, 200, 30);
        String generationId;
        try (SseConnection first = send(chatId, "stop me")) {
            generationId = first.readUntil(3, 5000).get(0).generationId();
        }
        // Give the background task a moment to enter the blocking loop
        assertTrue(fakeModel.tokensProduced.await(3, TimeUnit.SECONDS));
        int producedBeforeStop = (int) fakeModel.produced.get();

        HttpURLConnection stop = open("/ai/chat/stop?chatId=" + chatId, "GET");
        assertEquals(200, stop.getResponseCode());
        stop.disconnect();

        // Generation must stop promptly, well before the remaining 200 tokens
        long deadline = System.currentTimeMillis() + 3000;
        while (fakeModel.produced.get() == producedBeforeStop && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        Thread.sleep(100);
        assertTrue(fakeModel.produced.get() - producedBeforeStop < 10,
                "generation did not stop promptly: " + (fakeModel.produced.get() - producedBeforeStop));

        try (SseConnection resumed = resume(chatId, generationId, null, "0")) {
            List<SseRecord> all = resumed.readUntilDone(5000);
            assertEquals(SseEvent.DONE, all.get(all.size() - 1).event(), "terminal event must be cached");
        }
        AiChatMessage modelMessage = fakeDao.lastModelMessage(chatId);
        assertNotNull(modelMessage);
        assertEquals(Boolean.TRUE, modelMessage.getInterrupted(), "stop must persist interrupted");
        assertTrue(fakeSession.exist(xyz.erupt.ai.constants.AiConst.CHAT_STOP_KEY + chatId));
    }

    // --- 4. TTL expiry ---

    @Test
    public void ttlExpiryRejectsReconnectWithExplicitNotFound() throws Exception {
        String generationId;
        try (SseConnection first = send(chatId, "ttl")) {
            generationId = first.readUntil(2, 5000).get(0).generationId();
        }
        clock.advanceMillis(Duration.ofMinutes(31).toMillis());
        assertEquals(404, resumeStatus(chatId, generationId, null, "1"));
    }

    // --- 5. Switch off: legacy behavior regression ---

    @Test
    public void switchOffUsesLegacyPathAndLegacyInterruptedSemantics() throws Exception {
        aiProp.setResumableStream(false);
        fakeModel = FakeLlmCore.create(FAKE_CODE, 30, 40, true);
        try (SseConnection legacy = send(chatId, "legacy")) {
            List<SseRecord> events = legacy.readUntil(3, 5000);
            assertEquals(3, events.size());
            assertNull(events.get(0).generationId(), "legacy payload must not carry generationId");
        }
        // Legacy LLMService marks the stream interrupted when the client disconnects
        long deadline = System.currentTimeMillis() + 4000;
        AiChatMessage message = null;
        while (System.currentTimeMillis() < deadline) {
            message = fakeDao.lastModelMessage(chatId);
            if (message != null) break;
            Thread.sleep(20);
        }
        assertNotNull(message, "legacy path must persist an interrupted message on disconnect");
        assertEquals(Boolean.TRUE, message.getInterrupted());
        assertEquals(404, resumeStatus(chatId, "anything", null, null), "resume endpoint is disabled");
    }

    // --- 6. Ownership validation ---

    @Test
    public void ownershipCheckRejectsOtherUserAndOtherChat() throws Exception {
        String generationId;
        try (SseConnection first = send(chatId, "owned")) {
            generationId = first.readUntil(2, 5000).get(0).generationId();
        }
        currentUid.set(2L);
        // User 2 owns chat 20 but not chat 10 nor this generation
        assertEquals(404, resumeStatus(chatId, generationId, null, "0"));
        assertEquals(404, resumeStatus(otherUserChatId, generationId, null, "0"));
        currentUid.set(OWNER_UID);
        // Owner with mismatched chatId is rejected too
        assertEquals(404, resumeStatus(otherUserChatId, generationId, null, "0"));
        // lastSeq query param works for fetch-based streams (no Last-Event-ID header)
        try (SseConnection resumed = resume(chatId, generationId, 2L, null)) {
            List<SseRecord> all = resumed.readUntilDone(10_000);
            assertEquals(3L, all.get(0).seq(), "lastSeq param must skip already received events");
        }
    }

    // --- 7. Concurrency limit ---

    @Test
    public void concurrencyLimitRejectsNewGenerationForSameUser() throws Exception {
        aiProp.setMaxConcurrentGenerationsPerUser(1);
        fakeModel = FakeLlmCore.create(FAKE_CODE, 100, 30);
        try (SseConnection first = send(chatId, "first")) {
            assertEquals(1, first.readUntil(1, 5000).size());
        }
        // Generation continues in background; same user cannot start another
        assertEquals(429, sendStatus(chatId, "second"));
        // Another user is not affected by this user's limit
        currentUid.set(2L);
        assertEquals(200, sendStatus(otherUserChatId, "other user"));
        currentUid.set(OWNER_UID);
        HttpURLConnection stop = open("/ai/chat/stop?chatId=" + chatId, "GET");
        assertEquals(200, stop.getResponseCode());
        stop.disconnect();
    }

    // --- 8. Duration limit ---

    @Test
    public void durationLimitTerminatesGenerationAndPersistsInterrupted() throws Exception {
        aiProp.setMaxGenerationDuration(Duration.ofMillis(150));
        fakeModel = FakeLlmCore.create(FAKE_CODE, 1000, 10);
        String generationId;
        try (SseConnection first = send(chatId, "long")) {
            generationId = first.readUntil(2, 5000).get(0).generationId();
        }
        // Watchdog runs every second on real time; fake clock is advanced to trigger immediately
        clock.advanceMillis(200);
        long deadline = System.currentTimeMillis() + 4000;
        AiChatMessage message = null;
        while (System.currentTimeMillis() < deadline) {
            message = fakeDao.lastModelMessage(chatId);
            if (message != null) break;
            Thread.sleep(20);
        }
        assertNotNull(message, "duration limit must terminate and persist");
        assertEquals(Boolean.TRUE, message.getInterrupted(), "timeout must persist interrupted");
        try (SseConnection resumed = resume(chatId, generationId, null, "0")) {
            List<SseRecord> all = resumed.readUntilDone(5000);
            assertFalse(all.isEmpty());
            assertEquals(SseEvent.DONE, all.get(all.size() - 1).event(),
                    "terminal event must be cached after timeout");
        }
    }

    // --- 9. Error terminal event ---

    @Test
    public void modelErrorIsCachedAndPersistsInterrupted() throws Exception {
        fakeModel = FakeLlmCore.create(FAKE_CODE, 2, 10);
        fakeModel.error = new RuntimeException("mock upstream failure");
        String generationId;
        try (SseConnection first = send(chatId, "error")) {
            generationId = first.readUntil(1, 5000).get(0).generationId();
        }
        try (SseConnection resumed = resume(chatId, generationId, null, "0")) {
            List<SseRecord> all = resumed.readUntilDone(5000);
            assertEquals(SseEvent.DONE, all.get(all.size() - 1).event());
            assertTrue(all.stream().anyMatch(r -> r.event() == SseEvent.TOKEN
                    && r.data() != null && r.data().contains("mock upstream failure")));
        }
        assertEquals(Boolean.TRUE, fakeDao.lastModelMessage(chatId).getInterrupted());
    }

    // --- 10. Ownership on every chatId entry point (404, no existence leak) ---

    @Test
    public void ownershipCheckCoversEveryChatEntryPointWithNotFound() throws Exception {
        fakeModel = FakeLlmCore.create(FAKE_CODE, 12, 25);
        String generationId;
        try (SseConnection first = send(chatId, "owned")) {
            generationId = first.readUntil(2, 5000).get(0).generationId();
        }
        currentUid.set(2L);
        // Cross-user: none of the endpoints may reveal that chatId or generationId exists
        assertEquals(404, sendStatus(chatId, "intrusion"));
        assertEquals(404, resumeStatus(chatId, generationId, null, "0"));
        assertEquals(404, requestStatus("/ai/chat/stop?chatId=" + chatId, "GET"));
        assertEquals(404, requestStatus("/ai/chat/delete-chat?chatId=" + chatId, "GET"));
        assertEquals(404, requestStatus("/ai/chat/rename-chat?chatId=" + chatId + "&title=hijack", "POST"));
        assertEquals(404, requestStatus("/ai/chat/messages?chatId=" + chatId + "&size=10&index=1", "GET"));

        currentUid.set(OWNER_UID);
        // Cross-chat for the same user
        assertEquals(404, resumeStatus(otherUserChatId, generationId, null, "0"));
        assertEquals(404, requestStatus("/ai/chat/stop?chatId=" + otherUserChatId, "GET"));
        assertEquals(404, requestStatus("/ai/chat/delete-chat?chatId=" + otherUserChatId, "GET"));
        assertEquals(404, requestStatus("/ai/chat/rename-chat?chatId=" + otherUserChatId + "&title=hijack", "POST"));
        assertEquals(404, requestStatus("/ai/chat/messages?chatId=" + otherUserChatId + "&size=10&index=1", "GET"));

        // A stop on another chat owned by the same user must not terminate this generation
        long siblingChatId = CHAT_SEQ.incrementAndGet();
        fakeDao.chats.put(siblingChatId, chat(siblingChatId, OWNER_UID));
        assertEquals(200, requestStatus("/ai/chat/stop?chatId=" + siblingChatId, "GET"));
        try (SseConnection resumed = resume(chatId, generationId, null, "0")) {
            List<SseRecord> all = resumed.readUntilDone(10_000);
            assertEquals(SseEvent.DONE, all.get(all.size() - 1).event());
            assertEquals(12, all.stream().filter(r -> r.event() == SseEvent.TOKEN).count());
        }
        assertNotEquals(Boolean.TRUE, fakeDao.lastModelMessage(chatId).getInterrupted(),
                "unrelated stop must not interrupt this chat's generation");
    }

    // --- 11. Last-Event-ID cursor validation (400 for invalid / ahead / foreign) ---

    @Test
    public void invalidAheadAndForeignCursorAreRejectedWithBadRequest() throws Exception {
        fakeModel = FakeLlmCore.create(FAKE_CODE, 8, 20);
        String generationId;
        try (SseConnection first = send(chatId, "cursor")) {
            generationId = first.readUntil(2, 5000).get(0).generationId();
        }
        long currentSeq = eventStore.currentSeq(generationId);
        assertTrue(currentSeq >= 2);
        long start = System.currentTimeMillis();
        assertEquals(400, resumeStatus(chatId, generationId, null, "abc"));
        assertEquals(400, resumeStatus(chatId, generationId, null, "-1"));
        assertEquals(400, resumeStatus(chatId, generationId, null, "other-gen:1"));
        assertEquals(400, resumeStatus(chatId, generationId, null, String.valueOf(currentSeq + 1)));
        assertEquals(400, resumeStatus(chatId, generationId, currentSeq + 100, null));
        assertTrue(System.currentTimeMillis() - start < 3000, "ahead cursor must fail promptly, not hang");

        try (SseConnection resumed = resume(chatId, generationId, null, generationId + ":1")) {
            List<SseRecord> all = resumed.readUntilDone(10_000);
            assertEquals(2L, all.get(0).seq(), "composite Last-Event-ID with matching generationId is accepted");
            assertEquals(SseEvent.DONE, all.get(all.size() - 1).event());
            for (int i = 0; i < all.size(); i++) {
                assertEquals(i + 2L, all.get(i).seq(), "seq must be continuous after cursor");
            }
        }
    }

    // --- 12. Memory hard cap: explicit error terminal, no silent gap ---

    @Test
    public void perGenerationEventCapTerminatesWithExplicitErrorAndNoSilentGap() throws Exception {
        aiProp.setMaxEventsPerGeneration(6);
        fakeModel = FakeLlmCore.create(FAKE_CODE, 30, 5);
        String generationId;
        try (SseConnection first = send(chatId, "cap")) {
            generationId = first.readUntil(2, 5000).get(0).generationId();
        }
        try (SseConnection resumed = resume(chatId, generationId, null, "0")) {
            List<SseRecord> all = resumed.readUntilDone(5000);
            assertEquals(SseEvent.DONE, all.get(all.size() - 1).event(), "over-cap generation must terminate");
            assertTrue(all.stream().anyMatch(r -> r.event() == SseEvent.TOKEN
                    && r.data() != null && r.data().contains("maxEventsPerGeneration")),
                    "client must receive an explicit error, not a silent truncated stream");
            long startSeq = 1L;
            for (int i = 0; i < all.size(); i++) {
                assertEquals(startSeq + i, all.get(i).seq(), "seq must be gapless");
            }
            assertEquals(1L, all.stream().filter(r -> r.event() == SseEvent.DONE).count());
        }
        assertTrue(eventStore.find(generationId).isTruncated());
        assertEquals(Boolean.TRUE, fakeDao.lastModelMessage(chatId).getInterrupted());
        assertTrue(fakeModel.produced.get() < 30, "worker must stop after cap is hit");
    }

    // --- 13. Global active generation cap + executor rejection quota release ---

    @Test
    public void globalActiveGenerationCapRejects429AndReleasesQuota() throws Exception {
        aiProp.setMaxConcurrentGenerationsTotal(1);
        fakeModel = FakeLlmCore.create(FAKE_CODE, 200, 30);
        long otherChat = CHAT_SEQ.incrementAndGet();
        fakeDao.chats.put(otherChat, chat(otherChat, 2L));

        currentUid.set(2L);
        String generationId;
        try (SseConnection first = send(otherChat, "global")) {
            generationId = first.readUntil(2, 5000).get(0).generationId();
        }
        currentUid.set(OWNER_UID);
        assertEquals(429, sendStatus(chatId, "blocked by global cap"));
        // Stop the other user's generation so the global slot is released
        currentUid.set(2L);
        assertEquals(200, requestStatus("/ai/chat/stop?chatId=" + otherChat, "GET"));
        try (SseConnection done = resume(otherChat, generationId, null, "0")) {
            List<SseRecord> events = done.readUntilDone(5000);
            assertFalse(events.isEmpty());
            assertEquals(SseEvent.DONE, events.get(events.size() - 1).event(), "terminal cached after stop");
        }
        currentUid.set(OWNER_UID);
        fakeModel = FakeLlmCore.create(FAKE_CODE, 4, 5);
        try (SseConnection allowed = send(chatId, "after release")) {
            assertEquals(200, allowed.status());
            List<SseRecord> events = allowed.readUntilDone(10_000);
            assertFalse(events.isEmpty());
            assertEquals(SseEvent.DONE, events.get(events.size() - 1).event(), "new generation completes");
        }
    }

    @Test
    public void executorRejectionReleasesQuotaAndCachesErrorTerminal() throws Exception {
        AtomicInteger submissions = new AtomicInteger();
        Executor rejecting = task -> {
            if (submissions.incrementAndGet() == 1) {
                throw new RejectedExecutionException("test rejection");
            }
            normalExecutor.execute(task);
        };
        ReflectionTestUtils.setField(resumableChatService, "executor", rejecting);
        try (SseConnection first = send(chatId, "reject me")) {
            List<SseRecord> events = first.readUntilDone(5000);
            assertEquals(SseEvent.DONE, events.get(events.size() - 1).event());
            assertTrue(events.stream().anyMatch(r -> r.data() != null && r.data().contains("queue is full")),
                    "rejection must surface an explicit error terminal");
        }
        ReflectionTestUtils.setField(resumableChatService, "executor", normalExecutor);
        fakeModel = FakeLlmCore.create(FAKE_CODE, 4, 5);
        try (SseConnection after = send(chatId, "after rejection")) {
            assertEquals(200, after.status());
            List<SseRecord> events = after.readUntilDone(10_000);
            assertFalse(events.isEmpty());
            assertEquals(SseEvent.DONE, events.get(events.size() - 1).event(), "quota was released after rejection");
        }
    }

    // --- 14. Concurrent stop / complete / timeout: exactly one terminal ---

    @Test
    public void concurrentStopCompleteAndTimeoutProduceExactlyOneTerminal() throws Exception {
        aiProp.setMaxGenerationDuration(Duration.ofMillis(100));
        fakeModel = FakeLlmCore.create(FAKE_CODE, 100, 10);
        String generationId;
        try (SseConnection first = send(chatId, "race terminal")) {
            generationId = first.readUntil(2, 5000).get(0).generationId();
        }
        clock.advanceMillis(200);
        CountDownLatch go = new CountDownLatch(1);
        Thread stopper = new Thread(() -> {
            try {
                go.await();
                requestStatus("/ai/chat/stop?chatId=" + chatId, "GET");
            } catch (Exception ignored) {
            }
        });
        Thread watchdog = new Thread(() -> {
            try {
                go.await();
                resumableChatService.checkTimeouts();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });
        stopper.start();
        watchdog.start();
        go.countDown();
        stopper.join(5000);
        watchdog.join(5000);

        try (SseConnection resumed = resume(chatId, generationId, null, "0")) {
            List<SseRecord> all = resumed.readUntilDone(5000);
            assertEquals(1L, all.stream().filter(r -> r.event() == SseEvent.DONE).count(),
                    "exactly one terminal event must be cached");
            assertEquals(SseEvent.DONE, all.get(all.size() - 1).event(), "no events after terminal");
            for (int i = 0; i < all.size(); i++) {
                assertEquals(i + 1L, all.get(i).seq(), "seq must be gapless");
            }
        }
        long interruptedMessages = fakeDao.persisted.stream()
                .filter(o -> o instanceof AiChatMessage m && Long.valueOf(chatId).equals(m.getChatId())
                        && m.getSenderType() == xyz.erupt.ai.constants.ChatSenderType.MODEL
                        && Boolean.TRUE.equals(m.getInterrupted()))
                .count();
        assertEquals(1L, interruptedMessages, "only one finisher may persist an interrupted message");
    }

    // --- HTTP helpers ---

    private int requestStatus(String path, String method) throws Exception {
        HttpURLConnection conn = open(path, method);
        int status = conn.getResponseCode();
        conn.disconnect();
        return status;
    }

    private String base() {
        return "http://127.0.0.1:" + port + EruptRestPath.ERUPT_API;
    }

    private SseConnection send(long chatId, String message) throws Exception {
        return new SseConnection(open("/ai/chat/send?chatId=" + chatId
                + "&message=" + java.net.URLEncoder.encode(message, StandardCharsets.UTF_8), "GET"));
    }

    private int sendStatus(long chatId, String message) throws Exception {
        HttpURLConnection conn = open("/ai/chat/send?chatId=" + chatId
                + "&message=" + java.net.URLEncoder.encode(message, StandardCharsets.UTF_8), "GET");
        int status = conn.getResponseCode();
        conn.disconnect();
        return status;
    }

    private SseConnection resume(long chatId, String generationId, Long lastSeq, String lastEventId) throws Exception {
        String url = "/ai/chat/resume?chatId=" + chatId + "&generationId=" + generationId
                + (null == lastSeq ? "" : "&lastSeq=" + lastSeq);
        HttpURLConnection conn = open(url, "GET");
        if (lastEventId != null) conn.setRequestProperty("Last-Event-ID", lastEventId);
        conn.connect();
        return new SseConnection(conn);
    }

    private int resumeStatus(long chatId, String generationId, Long lastSeq, String lastEventId) throws Exception {
        try (SseConnection conn = resume(chatId, generationId, lastSeq, lastEventId)) {
            return conn.conn.getResponseCode();
        }
    }

    private HttpURLConnection open(String path, String method) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(base() + path).openConnection();
        conn.setRequestMethod(method);
        conn.setRequestProperty("Accept", "text/event-stream, application/json, */*");
        conn.setConnectTimeout(3000);
        conn.setReadTimeout(10_000);
        return conn;
    }

    private record SseRecord(long seq, String generationId, SseEvent event, String data) {
    }

    /** Minimal SSE line reader over a real HTTP connection; close() simulates client disconnect. */
    private static final class SseConnection implements AutoCloseable {
        final HttpURLConnection conn;
        private final BufferedReader reader;
        private int httpStatus = -1;

        SseConnection(HttpURLConnection conn) throws Exception {
            this.conn = conn;
            conn.connect();
            this.httpStatus = conn.getResponseCode();
            if (httpStatus >= 400) {
                System.out.println("SSE HTTP " + httpStatus + " " + conn.getURL()
                        + " body=" + new String(conn.getErrorStream().readAllBytes(), StandardCharsets.UTF_8));
                this.reader = null;
                return;
            }
            this.reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
        }

        int status() {
            return httpStatus;
        }

        List<SseRecord> readUntil(int count, long timeoutMs) throws Exception {
            List<SseRecord> result = new ArrayList<>();
            if (reader == null) return result;
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (result.size() < count && System.currentTimeMillis() < deadline) {
                SseRecord record = readOne();
                if (record != null) result.add(record);
                else Thread.sleep(5);
            }
            return result;
        }

        List<SseRecord> readUntilDone(long timeoutMs) throws Exception {
            List<SseRecord> result = new ArrayList<>();
            if (reader == null) return result;
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                SseRecord record = readOne();
                if (record == null) {
                    Thread.sleep(5);
                    continue;
                }
                result.add(record);
                if (record.event() == SseEvent.DONE) break;
            }
            return result;
        }

        private SseRecord readOne() throws Exception {
            String idLine = null;
            String dataLine = null;
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    if (dataLine == null) return null;
                    JsonObject json = JsonParser.parseString(dataLine).getAsJsonObject();
                    long seq = null == idLine ? -1 : Long.parseLong(idLine);
                    String generationId = json.has("generationId") && !json.get("generationId").isJsonNull()
                            ? json.get("generationId").getAsString() : null;
                    SseEvent event = SseEvent.valueOf(json.get("event").getAsString());
                    String data = json.has("data") && !json.get("data").isJsonNull()
                            ? json.get("data").getAsString() : null;
                    return new SseRecord(seq, generationId, event, data);
                }
                if (line.startsWith("id:")) idLine = line.substring(3).trim();
                else if (line.startsWith("data:")) dataLine = line.substring(5).trim();
            }
            return null;
        }

        @Override
        public void close() throws Exception {
            if (reader != null) reader.close();
            conn.disconnect();
        }
    }

    // --- Fake model stream (no external calls) ---

    private static final class FakeLlmCore extends LlmCore {
        private final String code;
        private final int totalTokens;
        private final long delayMs;
        private final boolean async;
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch tokensProduced = new CountDownLatch(1);
        final AtomicLong produced = new AtomicLong();
        volatile Throwable error;

        // LlmCore's constructor registers by code() before subclass fields are initialized,
        // so pass the code through a ThreadLocal during construction.
        private static final ThreadLocal<String> INIT_CODE = new ThreadLocal<>();

        static FakeLlmCore create(String code, int totalTokens, long delayMs) {
            return create(code, totalTokens, delayMs, false);
        }

        static FakeLlmCore create(String code, int totalTokens, long delayMs, boolean async) {
            INIT_CODE.set(code);
            try {
                return new FakeLlmCore(code, totalTokens, delayMs, async);
            } finally {
                INIT_CODE.remove();
            }
        }

        private FakeLlmCore(String code, int totalTokens, long delayMs, boolean async) {
            this.code = code;
            this.totalTokens = totalTokens;
            this.delayMs = delayMs;
            this.async = async;
        }

        @Override
        public String code() {
            return INIT_CODE.get() != null ? INIT_CODE.get() : code;
        }

        @Override
        public String model() {
            return "fake-model";
        }

        @Override
        public String api() {
            return "fake";
        }

        @Override
        public ChatModel buildChatModel(LlmRequest llmRequest, List<ChatMessage> chatMessages) {
            return null;
        }

        @Override
        public StreamingChatModel buildStreamingChatModel(LlmRequest llmRequest, List<ChatMessage> chatMessages,
                                                          Consumer<SseListener> listener) {
            return null;
        }

        @Override
        public void chatSse(LlmRequest llmRequest, String userMessage, List<ImageContent> images,
                            List<ChatMessage> chatContext, Consumer<SseListener> listener) {
            started.countDown();
            if (async) {
                // Real streaming adapters emit from an upstream thread after the controller
                // has returned, so the container can fire SseEmitter.onCompletion on disconnect.
                Thread worker = new Thread(() -> emitTokens(listener), "fake-async-model");
                worker.setDaemon(true);
                worker.start();
            } else {
                emitTokens(listener);
            }
        }

        private void emitTokens(Consumer<SseListener> listener) {
            try {
                for (int i = 0; i < totalTokens; i++) {
                    if (Thread.currentThread().isInterrupted()) return;
                    String token = "T" + i + " ";
                    produced.incrementAndGet();
                    if (i == 0) tokensProduced.countDown();
                    listener.accept(SseListener.builder().currMessage(token).build());
                    if (delayMs > 0) Thread.sleep(delayMs);
                }
                if (error != null) {
                    listener.accept(SseListener.builder().isFinish(true).throwable(error).build());
                } else {
                    listener.accept(SseListener.builder().isFinish(true)
                            .aiMessage(AiMessage.from("fake reply"))
                            .usage(new TokenUsage(10, 10)).build());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    // --- Minimal Spring test context ---

    @SpringBootConfiguration
    @EnableWebMvc
    @EnableAsync
    @EnableScheduling
    static class TestApp {

        @Bean
        ServletWebServerFactory servletWebServerFactory() {
            return new TomcatServletWebServerFactory(0);
        }

        @Bean
        DispatcherServlet dispatcherServlet(org.springframework.web.context.WebApplicationContext context) {
            return new DispatcherServlet(context);
        }

        @Bean
        AiProp aiProp() {
            return new AiProp();
        }

        @Bean
        MutableClock clock() {
            return new MutableClock();
        }

        @Bean
        AtomicLong currentUid() {
            return new AtomicLong(OWNER_UID);
        }

        @Bean
        EruptSpringUtil eruptSpringUtil() {
            return new EruptSpringUtil();
        }

        @Bean
        I18nTranslate i18nTranslate() {
            return new I18nTranslate() {
                @Override
                public String translate(String lang, String key) {
                    return key;
                }
            };
        }

        @Bean
        EruptProp eruptProp() {
            EruptProp prop = new EruptProp();
            prop.setDefaultLocales("en-US");
            return prop;
        }

        @Bean
        StreamEventStore streamEventStore(AiProp aiProp, MutableClock clock) {
            return new InMemoryStreamEventStore(aiProp, clock);
        }

        @Bean(name = "aiStreamGenerationExecutor")
        Executor aiStreamGenerationExecutor() {
            ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
            executor.setCorePoolSize(8);
            executor.setMaxPoolSize(32);
            executor.setQueueCapacity(128);
            executor.setThreadNamePrefix("test-ai-stream-");
            executor.initialize();
            return executor;
        }

        // All beans here are wired explicitly in @Bean methods. Replace Spring's @Resource
        // post-processor with a no-op so the heavyweight production DAO/service dependency
        // graph is not needed in this lightweight HTTP SSE test context.
        @Bean
        static BeanFactoryPostProcessor skipAnnotationInjection() {
            return beanFactory -> {
                ConfigurableListableBeanFactory clbf = (ConfigurableListableBeanFactory) beanFactory;
                if (clbf.containsBeanDefinition(AnnotationConfigUtils.COMMON_ANNOTATION_PROCESSOR_BEAN_NAME)) {
                    AbstractBeanDefinition bd = (AbstractBeanDefinition) clbf.getBeanDefinition(
                            AnnotationConfigUtils.COMMON_ANNOTATION_PROCESSOR_BEAN_NAME);
                    bd.setBeanClass(NoOpCommonAnnotationBeanPostProcessor.class);
                }
            };
        }

        // Production-grade advice: without a controller-local ResponseStatusException
        // handler it would turn every 400/404/429 from ChatController into a 500.
        @Bean
        EruptExceptionAdvice eruptExceptionAdvice() {
            EruptExceptionAdvice advice = new EruptExceptionAdvice();
            ReflectionTestUtils.setField(advice, "uploadCeiling", mock(EruptUploadCeiling.class));
            return advice;
        }

        @Bean
        EntityManagerFactory entityManagerFactory() {
            return mock(EntityManagerFactory.class);
        }

        @Bean
        FakeEruptDao fakeEruptDao() {
            return new FakeEruptDao();
        }

        @Bean
        FakeEruptSessionService fakeEruptSessionService() {
            return new FakeEruptSessionService();
        }

        @Bean
        EruptUserService eruptUserService(AtomicLong currentUid) {
            EruptUserService service = mock(EruptUserService.class);
            when(service.getCurrentUid()).thenAnswer(inv -> currentUid.get());
            return service;
        }

        @Bean
        ChatTitleService chatTitleService() {
            ChatTitleService service = mock(ChatTitleService.class);
            when(service.generate(any(), any(), any(), any(), any()))
                    .thenReturn(CompletableFuture.completedFuture(null));
            return service;
        }

        @Bean
        EruptFileService eruptFileService() {
            return mock(EruptFileService.class);
        }

        @Bean
        LLMService llmService(AiProp aiProp, FakeEruptDao dao, FakeEruptSessionService session, EruptProp eruptProp) {
            LLMService service = new LLMService();
            ReflectionTestUtils.setField(service, "aiProp", aiProp);
            ReflectionTestUtils.setField(service, "eruptDao", dao);
            ReflectionTestUtils.setField(service, "eruptSessionService", session);
            ReflectionTestUtils.setField(service, "eruptProp", eruptProp);
            return service;
        }

        @Bean
        ResumableChatService resumableChatService(MutableClock clock, AiProp aiProp, FakeEruptDao dao,
                                                  FakeEruptSessionService session, LLMService llmService,
                                                  StreamEventStore store,
                                                  @org.springframework.beans.factory.annotation.Qualifier("aiStreamGenerationExecutor")
                                                  Executor executor) {
            ResumableChatService service = new ResumableChatService(clock);
            ReflectionTestUtils.setField(service, "aiProp", aiProp);
            ReflectionTestUtils.setField(service, "eruptDao", dao);
            ReflectionTestUtils.setField(service, "eruptSessionService", session);
            ReflectionTestUtils.setField(service, "llmService", llmService);
            ReflectionTestUtils.setField(service, "eventStore", store);
            ReflectionTestUtils.setField(service, "executor", executor);
            return service;
        }

        @Bean
        ChatController chatController(AiProp aiProp, FakeEruptDao dao, LLMService llmService,
                                      ChatTitleService chatTitleService, EruptUserService userService,
                                      EruptFileService fileService, ResumableChatService resumableChatService) {
            ChatController controller = new ChatController();
            ReflectionTestUtils.setField(controller, "aiProp", aiProp);
            ReflectionTestUtils.setField(controller, "eruptDao", dao);
            ReflectionTestUtils.setField(controller, "llmService", llmService);
            ReflectionTestUtils.setField(controller, "chatTitleService", chatTitleService);
            ReflectionTestUtils.setField(controller, "eruptUserService", userService);
            ReflectionTestUtils.setField(controller, "eruptFileService", fileService);
            ReflectionTestUtils.setField(controller, "resumableChatService", resumableChatService);
            return controller;
        }
    }

    private static final class NoOpCommonAnnotationBeanPostProcessor extends CommonAnnotationBeanPostProcessor {
        @Override
        public PropertyValues postProcessProperties(PropertyValues pvs, Object bean, String beanName) {
            return pvs;
        }
    }

    private static final class FakeEruptDao extends EruptDao {
        final Map<Long, AiChat> chats = new ConcurrentHashMap<>();
        final List<Object> persisted = new CopyOnWriteArrayList<>();

        void clear() {
            chats.clear();
            persisted.clear();
        }

        AiChatMessage lastModelMessage(Long chatId) {
            for (int i = persisted.size() - 1; i >= 0; i--) {
                Object obj = persisted.get(i);
                if (obj instanceof AiChatMessage m && chatId.equals(m.getChatId())
                        && m.getSenderType() == xyz.erupt.ai.constants.ChatSenderType.MODEL) {
                    return m;
                }
            }
            return null;
        }

        @Override
        public void persist(Object obj) {
            persisted.add(obj);
        }

        @Override
        public void persistAndFlush(Object obj) {
            persisted.add(obj);
        }

        @Override
        public <T> T mergeAndFlush(T obj) {
            return obj;
        }

        @Override
        public void detach(Object obj) {
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> EruptLambdaQuery<T> lambdaQuery(Class<T> eruptClass) {
            EruptLambdaQuery<T> query = mock(EruptLambdaQuery.class);
            List<Object> eqValues = new ArrayList<>();
            lenient().when(query.eq(any(), any())).thenAnswer(inv -> {
                eqValues.add(inv.getArgument(1));
                return query;
            });
            lenient().when(query.with(any())).thenReturn(query);
            lenient().when(query.with()).thenReturn(query);
            lenient().when(query.isNotNull(any())).thenReturn(query);
            lenient().when(query.orderByDesc(any())).thenReturn(query);
            lenient().when(query.limit(any())).thenReturn(query);
            lenient().when(query.offset(any())).thenReturn(query);
            lenient().when(query.one()).thenAnswer(inv -> {
                Long chatId = eqValues.stream().filter(Long.class::isInstance)
                        .map(Long.class::cast).findFirst().orElse(null);
                AiChat chat = chats.get(chatId);
                if (eruptClass == AiChat.class && eqValues.size() >= 2 && null != chat) {
                    Long ownerId = eqValues.get(1) instanceof Long uid ? uid : null;
                    if (null == ownerId || !ownerId.equals(chat.getEruptUser().getId())) return null;
                }
                return (T) chat;
            });
            lenient().when(query.first()).thenAnswer(inv -> {
                if (eruptClass == LLM.class) return (T) fakeLlm();
                return null;
            });
            lenient().when(query.exists()).thenReturn(false);
            lenient().when(query.list()).thenReturn(List.of());
            return query;
        }

        private static LLM fakeLlm() {
            LLM llm = new LLM();
            llm.setId(100L);
            llm.setLlm(FAKE_CODE);
            llm.setModel("fake-model");
            llm.setName("Fake Model");
            llm.setDefaultLLM(true);
            llm.setEnable(true);
            llm.setConfig("{}");
            return llm;
        }
    }

    private static final class FakeEruptSessionService extends EruptSessionService {
        private final Map<String, String> data = new ConcurrentHashMap<>();

        void clear() {
            data.clear();
        }

        @Override
        public void put(String key, String str, long timeout, TimeUnit timeUnit) {
            data.put(key, str);
        }

        @Override
        public void remove(String key) {
            data.remove(key);
        }

        @Override
        public boolean exist(String key) {
            return data.containsKey(key);
        }

        @Override
        public Object get(String key) {
            return data.get(key);
        }
    }

}
