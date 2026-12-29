package xyz.erupt.test.ai;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.mcp.client.DefaultMcpClient;
import dev.langchain4j.mcp.client.McpClient;
import dev.langchain4j.mcp.client.transport.http.StreamableHttpMcpTransport;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionTemplate;
import xyz.erupt.ai.config.AiMCPProp;
import xyz.erupt.ai.mcp.McpProtocol;
import xyz.erupt.ai.model.LLMRole;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.prop.EruptProp;
import xyz.erupt.core.util.EruptInformation;
import xyz.erupt.core.util.Erupts;
import xyz.erupt.test.EruptApplicationTests;
import xyz.erupt.upms.model.EruptOpenApi;
import xyz.erupt.upms.model.EruptRole;
import xyz.erupt.upms.model.EruptUser;
import xyz.erupt.upms.model.EruptUserVo;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Both MCP protocols on one endpoint, over real HTTP: the 2026-07-28 one, where every request stands alone,
 * and the initialize-based ones, whose answers are recorded in mcp-legacy.jsonl from before the new one came.
 */
class McpProtocolTest extends EruptApplicationTests {

    private static final String ECHO = "mcpEchoFilters";

    private static final String PROBE = "mcpSessionProbe";

    // exists, but the role is not given it
    private static final String FORBIDDEN = "mcpReadUser";

    private static final String VERSION_KEY = "io.modelcontextprotocol/protocolVersion";

    private static final String CAPABILITIES_KEY = "io.modelcontextprotocol/clientCapabilities";

    private final String mark = Erupts.generateCode(8);

    private final HttpClient client = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Resource
    private AiMCPProp mcpProp;

    @Resource
    private EruptProp eruptProp;

    @Resource
    private TransactionTemplate transactionTemplate;

    private EruptUser user;

    private EruptRole role;

    private LLMRole aiRole;

    private EruptOpenApi openApi;

    private record Reply(int status, String text) {
        JsonObject json() {
            return JsonParser.parseString(text).getAsJsonObject();
        }

        JsonObject result() {
            return json().getAsJsonObject("result");
        }

        int error() {
            return json().getAsJsonObject("error").get("code").getAsInt();
        }
    }

    @BeforeEach
    void setUp() {
        mcpProp.setServerEnabled(true);
        transactionTemplate.executeWithoutResult(tx -> {
            role = new EruptRole();
            role.setCode("mcp-" + mark);
            role.setName("mcp");
            role.setStatus(true);
            eruptDao.persist(role);
            aiRole = new LLMRole();
            aiRole.setRole(role);
            aiRole.setTools(Set.of(ECHO, PROBE));
            eruptDao.persist(aiRole);
            user = new EruptUser();
            user.setAccount("mcp-" + mark);
            user.setName("mcp");
            user.setIsAdmin(false);
            user.setStatus(true);
            user.setRoles(new HashSet<>(Set.of(role)));
            eruptDao.persist(user);
            eruptDao.flush();
            openApi = new EruptOpenApi();
            openApi.setName("mcp");
            openApi.setSecret(mark);
            openApi.setStatus(true);
            openApi.setEruptUser(eruptDao.find(EruptUserVo.class, user.getId()));
            eruptDao.persist(openApi);
        });
    }

    @AfterEach
    void tearDown() {
        mcpProp.setServerEnabled(false);
        eruptProp.setCsrfInspect(true);
        MetaContext.remove();
        transactionTemplate.executeWithoutResult(tx -> List.of(openApi, aiRole, user, role)
                .forEach(it -> eruptDao.delete(eruptDao.getEntityManager().merge(it))));
    }

    // key order is not compared: the old answers come from Map.of, which shuffles it per JVM
    @Test
    void anOlderClientGetsTheAnswersItAlwaysGot() throws Exception {
        String recorded;
        try (var in = getClass().getResourceAsStream("/mcp-legacy.jsonl")) {
            recorded = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        for (String line : recorded.lines().toList()) {
            JsonObject expected = JsonParser.parseString(line).getAsJsonObject();
            Map<String, String> headers = new HashMap<>();
            if (expected.has("version")) headers.put("MCP-Protocol-Version", expected.get("version").getAsString());
            if (expected.has("origin")) headers.put("Origin", expected.get("origin").getAsString());
            Reply reply = this.post(expected.get("request").toString(), headers);
            String text = reply.text().replace("\"" + EruptInformation.getEruptVersion() + "\"", "\"ERUPT_VERSION\"");
            JsonElement answer = text.isEmpty() ? JsonNull.INSTANCE : JsonParser.parseString(text);
            assertEquals(expected.get("status").getAsInt(), reply.status(), line);
            assertEquals(expected.get("response"), answer, line);
        }
    }

    // the one change to the older protocol: initialize never agrees to a version that has no initialize
    @Test
    void initializeAnswersANewVersionWithTheLastOneItCanSpeak() throws Exception {
        Reply reply = this.post("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2026-07-28\"}}", Map.of());
        assertEquals("2025-11-25", reply.result().get("protocolVersion").getAsString());
    }

    // a real client of the older protocol: the one erupt itself connects to other servers with
    @Test
    void langchain4jsClientStillConnects() throws Exception {
        try (McpClient old = DefaultMcpClient.builder().transport(StreamableHttpMcpTransport.builder()
                .url("http://127.0.0.1:" + port + "/mcp").customHeaders(Map.of("Authorization", "Bearer " + mark)).build()).build()) {
            assertEquals(List.of(ECHO, PROBE), old.listTools().stream().map(ToolSpecification::name).toList());
            assertEquals(user.getAccount(), old.executeTool(ToolExecutionRequest.builder().name(PROBE).arguments("{}").build()).resultText());
        }
    }

    @Test
    void aModernClientDiscoversListsAndCalls() throws Exception {
        JsonObject discovered = this.modern("server/discover", null).result();
        assertComplete(discovered);
        assertEquals("[\"2026-07-28\",\"2025-11-25\"]", discovered.get("supportedVersions").toString());
        assertEquals("{\"tools\":{}}", discovered.get("capabilities").toString());
        assertNotCached(discovered);

        JsonObject listed = this.modern("tools/list", null).result();
        assertComplete(listed);
        assertNotCached(listed);
        assertEquals(List.of(ECHO, PROBE), toolNames(listed));

        Reply called = this.modern("tools/call", PROBE);
        assertEquals(200, called.status());
        assertComplete(called.result());
        assertFalse(called.result().get("isError").getAsBoolean());
        assertEquals(user.getAccount(), text(called), "the tool runs in the caller's own session");
    }

    @Test
    void aToolsOwnErrorReachesTheClientAsText() throws Exception {
        this.setTools(Set.of(FORBIDDEN));
        Reply reply = this.modern("tools/call", FORBIDDEN);
        assertEquals(200, reply.status());
        assertComplete(reply.result());
        assertTrue(reply.result().get("isError").getAsBoolean());
        assertFalse(text(reply).isBlank());
    }

    @Test
    void anUnknownToolAndAForbiddenOneAreToldApartByNobody() throws Exception {
        Reply unknown = this.modern("tools/call", "noSuchTool"), forbidden = this.modern("tools/call", FORBIDDEN);
        assertEquals(-32602, unknown.error());
        assertEquals("Unknown tool: noSuchTool", unknown.json().getAsJsonObject("error").get("message").getAsString());
        assertEquals(unknown.status(), forbidden.status());
        assertEquals(unknown.json(), JsonParser.parseString(forbidden.text().replace(FORBIDDEN, "noSuchTool")));
    }

    @Test
    void aRoleChangeShowsInTheNextRequest() throws Exception {
        assertEquals(List.of(ECHO, PROBE), toolNames(this.modern("tools/list", null).result()));
        this.setTools(Set.of(PROBE));
        assertEquals(List.of(PROBE), toolNames(this.modern("tools/list", null).result()));
        assertEquals(-32602, this.modern("tools/call", ECHO).error());
    }

    @Test
    void methodsOfTheOlderProtocolAreUnknownToTheNewOne() throws Exception {
        for (String method : List.of("initialize", "ping", "resources/list", "prompts/list", "subscriptions/listen", "nope")) {
            Reply reply = this.modern(method, null);
            assertEquals(404, reply.status(), method);
            assertEquals(-32601, reply.error(), method);
        }
    }

    @Test
    void metadataIsRequiredInEveryRequest() throws Exception {
        Map<String, String> headers = headers("tools/list", null);
        // a new version in the header must not fall back to the older protocol
        assertRejected(-32602, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}", headers);
        assertRejected(-32602, body("tools/list", null, Map.of()), headers);
        assertRejected(-32602, body("tools/list", null, Map.of(CAPABILITIES_KEY, Map.of())), headers);
        assertRejected(-32602, body("tools/list", null, Map.of(CAPABILITIES_KEY, Map.of())), Map.of());
        assertRejected(-32602, body("tools/list", null, Map.of(VERSION_KEY, McpProtocol.VERSION)), headers);
        assertRejected(-32602, body("tools/list", null, Map.of(VERSION_KEY, McpProtocol.VERSION, CAPABILITIES_KEY, "none")), headers);
    }

    @Test
    void anUnsupportedVersionIsAnsweredWithTheSupportedOnes() throws Exception {
        for (String version : List.of("2099-01-01", "1900-01-01")) {
            Map<String, String> headers = headers("tools/list", null);
            headers.put("MCP-Protocol-Version", version);
            Reply reply = this.post(body("tools/list", null, meta(version)), headers);
            assertEquals(400, reply.status());
            assertEquals(-32022, reply.error());
            assertEquals(JsonParser.parseString("{\"supported\":[\"2026-07-28\",\"2025-11-25\"],\"requested\":\"" + version + "\"}"),
                    reply.json().getAsJsonObject("error").get("data"));
        }
    }

    @Test
    void headersMustSayWhatTheBodySays() throws Exception {
        String body = body("tools/call", PROBE, meta(McpProtocol.VERSION));
        for (String header : List.of("MCP-Protocol-Version", "Mcp-Method", "Mcp-Name")) {
            Map<String, String> headers = headers("tools/call", PROBE);
            headers.remove(header);
            assertRejected(-32020, body, headers);
            headers.put(header, "other");
            assertRejected(-32020, body, headers);
        }
        Map<String, String> headers = headers("tools/call", PROBE);
        headers.put("Mcp-Method", "Tools/Call");
        assertRejected(-32020, body, headers);
        headers = headers("tools/call", PROBE);
        headers.put("Mcp-Name", PROBE.toUpperCase());
        assertRejected(-32020, body, headers);

        headers.put("Mcp-Name", base64(PROBE));
        assertEquals(200, this.post(body, headers).status());
        for (String wrong : List.of(base64(ECHO), "=?base64?***?=", "=?base64?=", "=?BASE64?" + base64(PROBE).substring(9))) {
            headers.put("Mcp-Name", wrong);
            assertRejected(-32020, body, headers);
        }
        // a name outside ASCII compares after decoding
        assertEquals("Unknown tool: caf\u00e9", this.post(body("tools/call", "caf\u00e9", meta(McpProtocol.VERSION)),
                headers("tools/call", base64("caf\u00e9"))).json().getAsJsonObject("error").get("message").getAsString());
    }

    @Test
    void aForeignOriginIsTurnedAwayBeforeItsTokenIsRead() throws Exception {
        String host = "127.0.0.1:" + port;
        Map<String, Integer> origins = new HashMap<>();
        origins.put("http://" + host, 200);
        origins.put("https://" + host, 200);
        for (String foreign : List.of("null", "http://127.0.0.1", "http://" + host + ".evil.example", "http://evil.example", "http://a b", "file://", host)) {
            origins.put(foreign, 403);
        }
        for (Map.Entry<String, Integer> it : origins.entrySet()) {
            Map<String, String> headers = headers("tools/list", null);
            headers.put("Origin", it.getKey());
            String body = body("tools/list", null, meta(McpProtocol.VERSION));
            assertEquals(it.getValue(), this.post(body, headers).status(), it.getKey());
            headers.put("Authorization", "Bearer wrong");
            assertEquals(it.getValue() == 200 ? 401 : 403, this.post(body, headers).status(), it.getKey());
        }
        eruptProp.setCsrfInspect(false);
        Map<String, String> headers = headers("tools/list", null);
        headers.put("Origin", "http://evil.example");
        assertEquals(200, this.post(body("tools/list", null, meta(McpProtocol.VERSION)), headers).status());
    }

    // what an HTTP client library will not send
    @Test
    void anOriginNeedsAHostToMatchWhateverItsCase() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        assertFalse(McpProtocol.isForeignOrigin(http));
        http.addHeader("Origin", "https://Erupt.XYZ");
        assertTrue(McpProtocol.isForeignOrigin(http));
        http.addHeader("Host", "erupt.xyz");
        assertFalse(McpProtocol.isForeignOrigin(http));
    }

    @Test
    void theTokenIsCheckedOnEveryRequest() throws Exception {
        assertEquals(200, this.modern("tools/list", null).status());
        transactionTemplate.executeWithoutResult(tx -> eruptDao.find(EruptOpenApi.class, openApi.getId()).setStatus(false));
        assertEquals(401, this.modern("tools/list", null).status());
    }

    private void setTools(Set<String> tools) {
        transactionTemplate.executeWithoutResult(tx -> eruptDao.find(LLMRole.class, aiRole.getId()).setTools(tools));
    }

    private void assertRejected(int code, String body, Map<String, String> headers) throws Exception {
        Reply reply = this.post(body, headers);
        assertEquals(400, reply.status(), body + headers);
        assertEquals(code, reply.error(), body + headers);
        assertEquals(1, reply.json().get("id").getAsInt());
    }

    private static void assertComplete(JsonObject result) {
        assertEquals("complete", result.get("resultType").getAsString());
        JsonObject server = result.getAsJsonObject("_meta").getAsJsonObject("io.modelcontextprotocol/serverInfo");
        assertEquals("erupt-mcp", server.get("name").getAsString());
        assertEquals(EruptInformation.getEruptVersion(), server.get("version").getAsString());
    }

    private static void assertNotCached(JsonObject result) {
        assertEquals(0, result.get("ttlMs").getAsInt());
        assertEquals("private", result.get("cacheScope").getAsString());
    }

    private static List<String> toolNames(JsonObject result) {
        return result.getAsJsonArray("tools").asList().stream().map(it -> it.getAsJsonObject().get("name").getAsString()).toList();
    }

    private static String text(Reply reply) {
        return reply.result().getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString();
    }

    private static String base64(String name) {
        return "=?base64?" + Base64.getEncoder().encodeToString(name.getBytes(StandardCharsets.UTF_8)) + "?=";
    }

    private static Map<String, Object> meta(String version) {
        return Map.of(VERSION_KEY, version, CAPABILITIES_KEY, Map.of());
    }

    private static Map<String, String> headers(String method, String name) {
        Map<String, String> headers = new HashMap<>(Map.of("MCP-Protocol-Version", McpProtocol.VERSION, "Mcp-Method", method));
        if (null != name) headers.put("Mcp-Name", name);
        return headers;
    }

    private static String body(String method, String name, Map<String, Object> meta) {
        Map<String, Object> params = new HashMap<>(Map.of("_meta", meta));
        if (null != name) params.put("name", name);
        return GsonFactory.getGson().toJson(Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params));
    }

    private Reply modern(String method, String name) throws Exception {
        return this.post(body(method, name, meta(McpProtocol.VERSION)), headers(method, name));
    }

    private Reply post(String body, Map<String, String> headers) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/mcp"))
                .header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (!headers.containsKey("Authorization")) request.header("Authorization", "Bearer " + mark);
        headers.forEach(request::header);
        HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), response.body());
    }

}
