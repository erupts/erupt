package xyz.erupt.ai.mcp;

import jakarta.servlet.http.HttpServletRequest;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import xyz.erupt.ai.vo.mcp.McpRequest;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * MCP 2026-07-28 over HTTP: no handshake, every request names its version and capabilities in {@code _meta}
 * and repeats version, method and tool name in headers. Requests without them are the older, initialize-based protocol.
 */
public class McpProtocol {

    public static final String VERSION = "2026-07-28";

    // the last version that opens with initialize
    public static final String LEGACY_VERSION = "2025-11-25";

    public static final List<String> SUPPORTED_VERSIONS = List.of(VERSION, LEGACY_VERSION);

    public static final String DISCOVER = "server/discover";
    public static final String TOOLS_LIST = "tools/list";
    public static final String TOOLS_CALL = "tools/call";

    public static final String META_SERVER_INFO = "io.modelcontextprotocol/serverInfo";
    private static final String META_VERSION = "io.modelcontextprotocol/protocolVersion";
    private static final String META_CAPABILITIES = "io.modelcontextprotocol/clientCapabilities";

    private static final String HEADER_VERSION = "MCP-Protocol-Version";
    private static final String HEADER_METHOD = "Mcp-Method";
    private static final String HEADER_NAME = "Mcp-Name";

    private static final String BASE64_PREFIX = "=?base64?";
    private static final String BASE64_SUFFIX = "?=";

    @Getter
    @AllArgsConstructor
    public enum Code {
        METHOD_NOT_FOUND(-32601, HttpStatus.NOT_FOUND),
        INVALID_PARAMS(-32602, HttpStatus.BAD_REQUEST),
        // the request is well-formed, so the answer travels as an ordinary JSON-RPC response
        UNKNOWN_TOOL(-32602, HttpStatus.OK),
        HEADER_MISMATCH(-32020, HttpStatus.BAD_REQUEST),
        UNSUPPORTED_VERSION(-32022, HttpStatus.BAD_REQUEST);

        private final int code;
        private final HttpStatus status;
    }

    public record Failure(Code code, String message, Object data) {
        public Failure(Code code, String message) {
            this(code, message, null);
        }
    }

    public static boolean isNewerThanLegacy(String version) {
        return null != version && version.compareTo(LEGACY_VERSION) > 0;
    }

    // a new version in the header alone is enough: such a request must fail as a modern one, not fall back
    public static boolean isModern(HttpServletRequest http, McpRequest request) {
        Map<?, ?> meta = meta(request);
        return isNewerThanLegacy(http.getHeader(HEADER_VERSION))
                || (meta.containsKey(META_VERSION) || meta.containsKey(META_CAPABILITIES)) && !LEGACY_VERSION.equals(meta.get(META_VERSION));
    }

    /**
     * @return what is wrong with a modern request's metadata, null when it may be served
     */
    public static Failure check(HttpServletRequest http, McpRequest request) {
        Map<?, ?> meta = meta(request);
        if (!(meta.get(META_VERSION) instanceof String version)) return new Failure(Code.INVALID_PARAMS, "Missing _meta " + META_VERSION);
        if (!version.equals(http.getHeader(HEADER_VERSION))) return mismatch(HEADER_VERSION);
        if (!VERSION.equals(version)) return new Failure(Code.UNSUPPORTED_VERSION, "Unsupported protocol version",
                Map.of("supported", SUPPORTED_VERSIONS, "requested", version));
        if (!(meta.get(META_CAPABILITIES) instanceof Map)) return new Failure(Code.INVALID_PARAMS, "Missing _meta " + META_CAPABILITIES);
        String method = http.getHeader(HEADER_METHOD);
        if (null == method || !method.equals(request.getMethod())) return mismatch(HEADER_METHOD);
        if (TOOLS_CALL.equals(method)) {
            String name = decode(http.getHeader(HEADER_NAME));
            if (null == name || !name.equals(request.getParams().getName())) return mismatch(HEADER_NAME);
        }
        return null;
    }

    /**
     * The Origin rule of the specification. It is no protection by itself, as an older-protocol request skips it:
     * the bearer token is what keeps strangers out.
     */
    public static boolean isForeignOrigin(HttpServletRequest http) {
        String origin = http.getHeader(HttpHeaders.ORIGIN);
        if (null == origin) return false;
        try {
            String authority = URI.create(origin).getRawAuthority();
            return null == authority || !authority.equalsIgnoreCase(http.getHeader(HttpHeaders.HOST));
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    private static Map<?, ?> meta(McpRequest request) {
        return null != request.getParams() && request.getParams().getMeta() instanceof Map<?, ?> meta ? meta : Map.of();
    }

    private static Failure mismatch(String header) {
        return new Failure(Code.HEADER_MISMATCH, "Header mismatch: " + header + " is missing or differs from the request body");
    }

    // null for a value that claims to be Base64 and is not
    private static String decode(String value) {
        if (null == value || !value.startsWith(BASE64_PREFIX) || !value.endsWith(BASE64_SUFFIX)
                || value.length() < BASE64_PREFIX.length() + BASE64_SUFFIX.length()) return value;
        try {
            return new String(Base64.getDecoder().decode(value.substring(BASE64_PREFIX.length(), value.length() - BASE64_SUFFIX.length())),
                    StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

}
