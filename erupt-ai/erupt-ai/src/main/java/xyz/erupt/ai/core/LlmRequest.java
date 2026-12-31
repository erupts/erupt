package xyz.erupt.ai.core;

import lombok.Getter;
import lombok.Setter;
import xyz.erupt.ai.constants.ConfirmAnswer;
import xyz.erupt.ai.constants.ResponseFormat;
import xyz.erupt.ai.vo.ChangeConfirm;

import java.util.List;
import java.util.function.Function;

/**
 * @author YuePeng
 * date 2025/4/15 22:28
 */
@Getter
@Setter
public class LlmRequest {

    private String url;

    private String apiKey;

    private String model;

    private Double temperature;

    private Double top_p;

    private Boolean autoCallTool = false;

    // Inject the prompts of registered SystemPromptProviders (toolbox usage guidance).
    // Only erupt-ai's own chat entry turns this on; programmatic callers (canvas,
    // staff, notice...) build their own prompts and must not inherit them
    private Boolean systemPromptProviders = false;

    private Boolean strictTools = true;

    private boolean thinking = false;

    private ResponseFormat responseFormat = ResponseFormat.text;

    private String agentPrompt;

    private String contextPrompt;

    // Request-scoped tool objects (langchain4j @Tool methods) driving a ReAct
    // loop for this call only; independent from autoCallTool, which exposes the
    // global toolbox and MCP tools instead
    private List<Object> tools;

    // Puts a change a toolbox tool is about to make to the user and waits for the answer;
    // null where nobody is there to ask, as in an AI staff task
    private Function<ChangeConfirm, ConfirmAnswer> confirm;

}
