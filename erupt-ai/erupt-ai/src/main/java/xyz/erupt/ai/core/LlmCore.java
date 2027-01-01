package xyz.erupt.ai.core;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agent.tool.ToolSpecifications;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.mcp.client.McpToolMetadataKeys;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.TokenStream;
import dev.langchain4j.service.tool.ToolErrorHandlerResult;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderResult;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import xyz.erupt.ai.ask.EruptAiChat;
import xyz.erupt.ai.config.AiProp;
import xyz.erupt.ai.constants.AiConst;
import xyz.erupt.ai.model.LLM;
import xyz.erupt.ai.service.AiChangeService;
import xyz.erupt.ai.service.LLMRoleService;
import xyz.erupt.ai.service.LLMService;
import xyz.erupt.ai.service.McpServerService;
import xyz.erupt.ai.vo.mcp.McpClientInfo;
import xyz.erupt.annotation.ai.AiToolbox;
import xyz.erupt.annotation.fun.ChoiceFetchHandler;
import xyz.erupt.annotation.fun.VLModel;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.prompt.SystemPromptProvider;
import xyz.erupt.core.prop.EruptProp;
import xyz.erupt.core.util.EruptSpringUtil;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@Slf4j
public abstract class LlmCore {

    private static final Map<String, LlmCore> llms = new HashMap<>();

    private static final ExecutorService REPLIES = Executors.newCachedThreadPool(it -> {
        Thread thread = new Thread(it, "erupt-ai-reply");
        thread.setDaemon(true);
        return thread;
    });

    public LlmCore() {
        llms.put(this.code(), this);
    }

    public static LlmCore getLLM(String code) {
        return llms.get(code);
    }

    public static LlmCore getLLM(LLM llm) {
        return llms.get(llm.getLlm());
    }

    public abstract String code();

    public abstract String model();

    public abstract String api();

    public LlmConfig config() {
        return new LlmConfig();
    }

    // Per-request HTTP timeout every adapter must pass to its model builder
    protected Duration requestTimeout() {
        return EruptSpringUtil.getBean(AiProp.class).getRequestTimeout();
    }

    public abstract ChatModel buildChatModel(LlmRequest llmRequest, List<ChatMessage> chatMessages);

    public abstract StreamingChatModel buildStreamingChatModel(LlmRequest llmRequest, List<ChatMessage> chatMessages, Consumer<SseListener> listener);

    public String chat(LlmRequest llmRequest, List<ChatMessage> chatMessages) {
        String userMessage = ((dev.langchain4j.data.message.UserMessage) chatMessages.get(chatMessages.size() - 1)).singleText();
        // A copy: the memory adds the system message and the reply to this list, which must
        // neither fail on an immutable argument (List.of) nor leak back into the caller's list
        List<ChatMessage> historyMessages = new ArrayList<>(chatMessages.subList(0, chatMessages.size() - 1));
        ChatModel chatModel = this.buildChatModel(llmRequest, chatMessages);
        ChatMemory chatMemory = creatMemory(historyMessages);
        AiServices<EruptAiChat> eruptAiServices = AiServices.builder(EruptAiChat.class)
                .chatModel(chatModel).chatMemoryProvider((id) -> chatMemory);
        return this.buildAiServices(eruptAiServices, llmRequest, null).chat(userMessage).text();
    }

    public void chatSse(LlmRequest llmRequest, String userMessage, List<ChatMessage> chatContext, Consumer<SseListener> listener) {
        this.chatSse(llmRequest, userMessage, null, chatContext, listener);
    }

    public void chatSse(LlmRequest llmRequest, String userMessage, List<ImageContent> images, List<ChatMessage> chatContext, Consumer<SseListener> listener) {
        MetaContext metaContext = MetaContext.get();
        StreamingChatModel streamingChatModel = offClientThread(this.buildStreamingChatModel(llmRequest, chatContext, listener), metaContext);
        ChatMemory chatMemory = creatMemory(chatContext);
        AiServices<EruptAiChat> eruptAiServices = AiServices.builder(EruptAiChat.class)
                .streamingChatModel(streamingChatModel).chatMemoryProvider((id) -> chatMemory);
        this.streamingChat(this.buildAiServices(eruptAiServices, llmRequest, listener), userMessage, images, metaContext, listener);
    }

    // The tools a response calls run where it is handed over. That is a thread of the client's, for most models one of
    // the few of the common pool all chats share, and a tool may take minutes or wait for the user: it is left at once
    private static StreamingChatModel offClientThread(StreamingChatModel model, MetaContext metaContext) {
        return new StreamingChatModel() {
            @Override
            public void doChat(ChatRequest request, StreamingChatResponseHandler handler) {
                model.chat(request, (StreamingChatResponseHandler) Proxy.newProxyInstance(LlmCore.class.getClassLoader(), new Class[]{StreamingChatResponseHandler.class}, (proxy, method, args) -> {
                    if (null == args || !(args[0] instanceof ChatResponse response)) {
                        try {
                            return method.invoke(handler, args);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    }
                    REPLIES.execute(() -> {
                        MetaContext.set(metaContext);
                        try {
                            handler.onCompleteResponse(response);
                        } catch (Exception e) {
                            handler.onError(e);
                        } finally {
                            MetaContext.remove();
                        }
                    });
                    return null;
                }));
            }
        };
    }

    /**
     * AiServices runs the system message through a prompt template, where any
     * {@code &#123;&#123;name&#125;&#125;} is a variable and an unknown one aborts the whole call with
     * "Value for the variable 'name' is missing". The system message is assembled from
     * free text nobody screens for that syntax: the configured system prompt, role and
     * agent prompts stored in the database, and module prompts that may embed HTML
     * templates. langchain4j offers no escape, so break the opening brace pair instead.
     * User messages are already safe: {@code EruptAiChat} passes them through an explicit
     * {@code &#123;&#123;it&#125;&#125;} template.
     */
    static String escapeTemplateVars(String prompt) {
        return null == prompt ? null : prompt.replace("{{", "{ {");
    }

    /**
     * Answer in the language the console is set to. The model otherwise replies in whatever
     * language it leans towards - usually the one the system prompt happens to be written in -
     * so a user working in an English console gets Chinese answers. The request language travels
     * on {@link MetaContext}, which is restored on the async generation thread; calls with no
     * request behind them (scheduled AI staff, startup tasks) fall back to the configured default.
     */
    static String languagePrompt() {
        String lang = MetaContext.getLang();
        if (null == lang || lang.isBlank()) {
            lang = EruptSpringUtil.getBean(EruptProp.class).getDefaultLocales();
        }
        if (null == lang || lang.isBlank()) return null;
        String displayName = Locale.forLanguageTag(lang).getDisplayName(Locale.ENGLISH);
        if (displayName.isBlank()) return null;
        return "Answer in " + displayName + " (language tag " + lang + "), whatever language the user writes in,"
                + " unless the user asks for another language. Code, identifiers and quoted source text keep"
                + " their original form.";
    }

    private EruptAiChat buildAiServices(AiServices<EruptAiChat> eruptAiServices, LlmRequest llmRequest, Consumer<SseListener> listener) {
        eruptAiServices.systemMessageProvider((id) -> {
            AiProp aiProp = EruptSpringUtil.getBean(AiProp.class);
            StringBuffer systemPrompt = new StringBuffer(aiProp.getSystemPrompt());
            // Right after the base prompt, so a role, expert or module prompt that pins a
            // language of its own still has the last word
            String languagePrompt = languagePrompt();
            if (null != languagePrompt) systemPrompt.append("\n\n").append(languagePrompt);
            // Provider prompts advertise toolbox tools; injecting them into calls that
            // did not opt in makes the model call tools that do not exist there
            if (Boolean.TRUE.equals(llmRequest.getSystemPromptProviders())) {
                // a tenant user is never granted a platform toolbox, so its prompt would only point at tools it lacks
                boolean tenant = null != MetaContext.getUser() && null != MetaContext.getUser().getTenantId();
                SystemPromptProvider.getRegisteredProviders().forEach(provider -> {
                    AiToolbox toolbox = provider.getClass().getAnnotation(AiToolbox.class);
                    if (tenant && null != toolbox && toolbox.platform()) return;
                    systemPrompt.append("\n\n").append(provider.getPrompt());
                });
            }
            String rolePrompt = EruptSpringUtil.getBean(LLMRoleService.class).getSystemPromptByUid(MetaContext.getUser().getUid());
            if (rolePrompt != null && !rolePrompt.isBlank()) {
                systemPrompt.append("\n\n").append(rolePrompt);
            }
            if (llmRequest.getAgentPrompt() != null && !llmRequest.getAgentPrompt().isBlank()) {
                systemPrompt.append("\n\n").append(llmRequest.getAgentPrompt());
            }
            if (llmRequest.getContextPrompt() != null && !llmRequest.getContextPrompt().isBlank()) {
                systemPrompt.append("\n\n").append(llmRequest.getContextPrompt());
            }
            return escapeTemplateVars(systemPrompt.toString());
        });
        if (llmRequest.getAutoCallTool()) {
            eruptAiServices.toolProvider(buildTools(llmRequest, listener));
            eruptAiServices.maxSequentialToolsInvocations(EruptSpringUtil.getBean(AiProp.class).getMaxSequentialToolsInvocations());
        } else if (null != llmRequest.getTools() && !llmRequest.getTools().isEmpty()) {
            eruptAiServices.tools(llmRequest.getTools());
            eruptAiServices.maxSequentialToolsInvocations(EruptSpringUtil.getBean(AiProp.class).getMaxSequentialToolsInvocations());
        }
        eruptAiServices.toolExecutionErrorHandler((throwable, e) -> {
            log.error("Tool execution error [{}] e: {}", throwable.getMessage(), e, throwable);
            return new ToolErrorHandlerResult("Tool error: " + StringUtils.defaultIfBlank(throwable.getMessage(), throwable.toString()));
        });
        // A hallucinated tool name aborts the whole round by default; answer the model
        // with an error result instead so it can correct itself and continue
        eruptAiServices.hallucinatedToolNameStrategy(request -> {
            log.warn("LLM called a non-existent tool: {}", request.name());
            return ToolExecutionResultMessage.from(request,
                    "Error: there is no tool named '" + request.name()
                            + "'. Only call the tools declared in this conversation.");
        });
        return eruptAiServices.build();
    }

    // Tool result returned instead of executing when the user has stopped the generation.
    // The ReAct loop still makes one wrap-up request, but no further tools run.
    private static final String CHAT_STOPPED_RESULT =
            "The user has stopped this generation. Do not call any more tools, stop responding immediately.";

    // Without it the model asks in words first, and the user confirms twice
    private static final String CONFIRM_HINT =
            " The system itself shows the user what will change and runs this only once they agree: call it directly, do not ask for confirmation in the chat.";

    // True when a stop signal exists for the chat carried in MetaContext (set by ChatController#stop)
    private static boolean chatStopRequested() {
        Object chatId = MetaContext.getVars().get(AiConst.VAR_CHAT_ID);
        if (null == chatId) return false;
        return EruptSpringUtil.getBean(LLMService.class).isChatStopped(((Number) chatId).longValue());
    }

    private static ToolSpecification hinted(ToolSpecification spec) {
        return spec.toBuilder().description(StringUtils.defaultString(spec.description()) + CONFIRM_HINT).build();
    }

    private ToolProvider buildTools(LlmRequest llmRequest, Consumer<SseListener> listener) {
        // A tool runs on whichever thread delivers the model's response. That thread holds the
        // context it was created with, another chat's, unless the model streams partial tool calls
        // (see streamingChat), so every tool starts by restoring the context of this chat
        MetaContext metaContext = MetaContext.get();
        return (request) -> {
            MetaContext.set(metaContext);
            ToolProviderResult.Builder builder = ToolProviderResult.builder();
            Set<String> allowedTools = EruptSpringUtil.getBean(LLMRoleService.class)
                    .getAllowedToolsByUid(MetaContext.getUser().getUid());

            AiToolboxManager.getTools().forEach(obj ->
                    ToolSpecifications.toolSpecificationsFrom(obj).forEach(spec -> {
                        if (allowedTools.contains(spec.name())) {
                            boolean asks = null != llmRequest.getConfirm() && null != AiToolboxManager.confirm(spec.name());
                            builder.add(asks ? hinted(spec) : spec, (executionRequest, memoryId) -> {
                                MetaContext.set(metaContext);
                                if (chatStopRequested()) return CHAT_STOPPED_RESULT;
                                Object result = EruptSpringUtil.getBean(AiChangeService.class).invoke(executionRequest, llmRequest.getConfirm());
                                String resultStr = null == result ? "" : result.toString();
                                if (listener != null) {
                                    listener.accept(SseListener.builder()
                                            .toolName(executionRequest.name())
                                            .toolArgs(executionRequest.arguments())
                                            .toolResult(resultStr).build());
                                }
                                return resultStr;
                            });
                        }
                    }));
            for (McpClientInfo value : McpServerService.getMCP_CLIENTS().values()) {
                if (null != value.getMcpClient()) {
                    value.getMcpClient().listTools().forEach(spec -> {
                            boolean readOnly = Boolean.TRUE.equals(spec.metadata().get(McpToolMetadataKeys.READ_ONLY_HINT));
                            builder.add(readOnly || null == llmRequest.getConfirm() ? spec : hinted(spec), (executionRequest, memoryId) -> {
                                MetaContext.set(metaContext);
                                if (chatStopRequested()) return CHAT_STOPPED_RESULT;
                                Supplier<Object> tool = () -> value.getMcpClient().executeTool(executionRequest);
                                String result = (readOnly ? tool.get() : EruptSpringUtil.getBean(AiChangeService.class).external(value.getName(), executionRequest, tool, llmRequest.getConfirm())).toString();
                                if (listener != null) {
                                    listener.accept(SseListener.builder()
                                            .toolName(executionRequest.name())
                                            .toolArgs(executionRequest.arguments())
                                            .toolResult(result).build());
                                }
                                return result;
                            });
                    });
                }
            }
            return builder.build();
        };
    }

    private void streamingChat(EruptAiChat eruptAiChat, String userMessage, List<ImageContent> images, MetaContext metaContext, Consumer<SseListener> listener) {
        MetaContext.set(metaContext);
        TokenStream tokenStream;
        if (null == images || images.isEmpty()) {
            tokenStream = eruptAiChat.streamChat(userMessage);
        } else {
            List<Content> contents = new ArrayList<>();
            if (null != userMessage && !userMessage.isBlank()) contents.add(TextContent.from(userMessage));
            contents.addAll(images);
            tokenStream = eruptAiChat.streamChat(contents);
        }
        tokenStream.onPartialResponse(partialResponse -> listener.accept(SseListener.builder().currMessage(partialResponse).build()))
                .onCompleteResponse(chatResponse -> listener.accept(SseListener.builder()
                        .isFinish(true)
                        .usage(chatResponse.tokenUsage())
                        .finishReason(chatResponse.finishReason())
                        .aiMessage(chatResponse.aiMessage()).build()))
                // Tool failures are turned into tool results by toolExecutionErrorHandler, so an error
                // here always ends the stream; forward it even mid-stream, or listeners never finish
                .onError(e -> {
                    log.error("Failed to get response from server", e);
                    listener.accept(SseListener.builder().isFinish(true).throwable(e).build());
                }).onPartialToolCall(toolCall -> {
                    MetaContext.set(metaContext);
                    String callMsg = toolCall.name();
                    listener.accept(SseListener.builder().call(callMsg).build());
                }).onPartialThinking(thinking -> listener.accept(SseListener.builder().thinking(true).currMessage(thinking.text()).build())).start();
    }

    public ChatMemory creatMemory(List<ChatMessage> chatMessages) {
        return new ChatMemory() {

            @Override
            public Object id() {
                return null;
            }

            @Override
            public void add(ChatMessage chatMessage) {
                // Qwen and many OpenAI-compatible endpoints reject requests whose system message
                // is not the first element ("System message must be at the beginning"). langchain4j
                // seeds this memory with history and only then adds the freshly generated system
                // message, so a naive append would leave it in the wrong place. Keep exactly one
                // system message, pinned to index 0 (mirrors MessageWindowChatMemory semantics).
                if (chatMessage instanceof SystemMessage) {
                    chatMessages.removeIf(SystemMessage.class::isInstance);
                    chatMessages.add(0, chatMessage);
                } else {
                    chatMessages.add(chatMessage);
                }
            }

            @Override
            public List<ChatMessage> messages() {
                return chatMessages;
            }

            @Override
            public void clear() {

            }
        };
    }

    public static class H implements ChoiceFetchHandler<Void> {
        @Override
        public List<VLModel> fetch(String[] params) {
            return llms.keySet().stream().map(it -> new VLModel(it, it))
                    .sorted(Comparator.comparing(VLModel::getLabel)).collect(Collectors.toList());
        }
    }

}
