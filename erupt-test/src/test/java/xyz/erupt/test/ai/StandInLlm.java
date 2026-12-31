package xyz.erupt.test.ai;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.output.TokenUsage;
import org.springframework.stereotype.Component;
import xyz.erupt.ai.core.LlmCore;
import xyz.erupt.ai.core.LlmRequest;
import xyz.erupt.ai.core.SseListener;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * A model that answers every request with {@link #answer} and calls no provider, registered in the one
 * application context every test shares (see the testing notes in AGENTS.md). It lets a test drive the
 * real path around a model call: the system prompt assembly, the transaction, the persistence.
 */
@Component
public class StandInLlm extends LlmCore {

    static final String CODE = "StandIn";

    static volatile String answer = "";

    // the tool a streamed reply calls before it answers, null for none
    static volatile ToolExecutionRequest call;

    // what the tool returned to the model, and the tools it was offered
    static volatile String returned;

    static volatile List<ToolSpecification> offered;

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String model() {
        return "stand-in";
    }

    @Override
    public String api() {
        return "http://localhost";
    }

    @Override
    public ChatModel buildChatModel(LlmRequest llmRequest, List<ChatMessage> chatMessages) {
        return new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest chatRequest) {
                return ChatResponse.builder().aiMessage(AiMessage.from(answer)).build();
            }
        };
    }

    @Override
    public StreamingChatModel buildStreamingChatModel(LlmRequest llmRequest, List<ChatMessage> chatMessages, Consumer<SseListener> listener) {
        return new StreamingChatModel() {
            @Override
            public void doChat(ChatRequest request, StreamingChatResponseHandler handler) {
                offered = request.toolSpecifications();
                boolean answered = request.messages().get(request.messages().size() - 1) instanceof ToolExecutionResultMessage result && null != (returned = result.text());
                ChatResponse response = ChatResponse.builder().tokenUsage(new TokenUsage(1, 1))
                        .aiMessage(null == call || answered ? AiMessage.from(answer) : AiMessage.from(call)).build();
                // as a real client does: on the common pool, outside the transaction of the request
                CompletableFuture.runAsync(() -> handler.onCompleteResponse(response));
            }
        };
    }

}
