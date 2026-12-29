package xyz.erupt.ai.vo.mcp;

import com.google.gson.annotations.SerializedName;
import lombok.Getter;
import lombok.Setter;

import java.util.Map;

@Getter
@Setter
public class McpRequest {

    private String jsonrpc = "2.0";

    private Object id;          // String or Integer

    private String method;

    private RequestParams params;


    @Getter
    @Setter
    public static class RequestParams {

        private String name;

        private Map<String, Object> arguments;

        // initialize only: the version the client speaks
        private String protocolVersion;

        // an Object: an older client's odd value is ignored, not a parse error
        @SerializedName("_meta")
        private Object meta;
    }

}
