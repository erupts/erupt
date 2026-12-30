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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.PropertyValues;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.boot.web.servlet.server.ServletWebServerFactory;
import org.springframework.context.annotation.AnnotationConfigUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.CommonAnnotationBeanPostProcessor;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Real two-instance HTTP SSE verification over a single local Redis.
 *
 * <p>Starts two independent Spring Boot / Tomcat contexts, each with its own
 * {@link ResumableChatService}, fake DAO/session and executor, backed by the same Redis
 * Streams store. A generation created on instance A is disconnected, then resumed on
 * instance B with a {@code Last-Event-ID}; cross-node quota and stop signals are verified
 * over real HTTP as well. No external LLM or API key is used.
 *
 * <p>Enabled with {@code -Derupt.ai.redis.test=true}.
 */
@EnabledIfSystemProperty(named = "erupt.ai.redis.test", matches = "true")
public class RedisMultiInstanceIntegrationTest {

    private static final String FAKE_CODE = "fake-redis-multi-instance";

    private static final long OWNER_UID = 1L;

    private static final String PREFIX = "erupt:ai:test:multi:" + UUID.randomUUID();

    private static ConfigurableApplicationContext nodeA;
    private static ConfigurableApplicationContext nodeB;
    private static int portA;
    private static int portB;
    private static StringRedisTemplate sharedTemplate;
    private static FakeLlmCore fakeModel;

    private static final AtomicLong CHAT_SEQ = new AtomicLong(10_000L);

    @BeforeAll
    public static void startInstances() {
        fakeModel = FakeLlmCore.create(FAKE_CODE, 12, 25);
        String host = System.getProperty("erupt.ai.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("erupt.ai.redis.port", "6379"));
        LettuceConnectionFactory factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port));
        factory.afterPropertiesSet();
        sharedTemplate = new StringRedisTemplate(factory);
        sharedTemplate.afterPropertiesSet();
        assertEquals("PONG", sharedTemplate.getConnectionFactory().getConnection().ping());

        nodeA = startNode("A", host, port);
        nodeB = startNode("B", host, port);
        portA = ((ServletWebServerApplicationContext) nodeA).getWebServer().getPort();
        portB = ((ServletWebServerApplicationContext) nodeB).getWebServer().getPort();
        assertNotEquals(portA, portB, "two distinct HTTP listener ports are required");
    }

    @AfterAll
    public static void stopInstances() {
        if (null != nodeA) nodeA.close();
        if (null != nodeB) nodeB.close();
        if (null != sharedTemplate) {
            Set<String> keys = sharedTemplate.keys(PREFIX + ":*");
            if (null != keys && !keys.isEmpty()) sharedTemplate.delete(keys);
            sharedTemplate.getConnectionFactory().getConnection().close();
        }
    }

    private static ConfigurableApplicationContext startNode(String name, String host, int redisPort) {
        return new SpringApplicationBuilder(TestApp.class)
                .properties(
                        "server.port=0",
                        "spring.main.web-application-type=servlet",
                        "erupt.ai.stream-store=redis",
                        "erupt.ai.redis-key-prefix=" + PREFIX,
                        "erupt.ai.redis-host=" + host,
                        "erupt.ai.redis-port=" + redisPort,
                        "test.node.name=" + name
                )
                .run();
    }

    private long newChat() {
        long chatId = CHAT_SEQ.incrementAndGet();
        AiChat chat = new AiChat();
        chat.setId(chatId);
        chat.setTitle("Multi-instance chat " + chatId);
        chat.setEruptUser(new EruptUserVo(OWNER_UID));
        daoA().chats.put(chatId, chat);
        daoB().chats.put(chatId, chat);
        return chatId;
    }

    private FakeEruptDao daoA() {
        return nodeA.getBean(FakeEruptDao.class);
    }

    private FakeEruptDao daoB() {
        return nodeB.getBean(FakeEruptDao.class);
    }

    @BeforeEach
    public void setUp() {
        fakeModel.totalTokens = 12;
        fakeModel.delayMs = 25;
        fakeModel.error = null;
        fakeModel.tokensProduced = new CountDownLatch(1);
        fakeModel.produced.set(0);
        daoA().clear();
        daoB().clear();
        for (ConfigurableApplicationContext node : List.of(nodeA, nodeB)) {
            AiProp prop = node.getBean(AiProp.class);
            prop.setResumableStream(true);
            prop.setAutoTitle(false);
            prop.setStreamStore("redis");
            prop.setRedisKeyPrefix(PREFIX);
            prop.setMessageChunkSize(100);
            prop.setMessageDelay(0);
            prop.setMaxConcurrentGenerationsPerUser(3);
            prop.setMaxConcurrentGenerationsTotal(64);
            prop.setMaxGenerationDuration(Duration.ofMinutes(10));
            prop.setEventCacheTtl(Duration.ofMinutes(30));
            prop.setMaxEventsPerGeneration(4096);
            prop.setMaxEventBytesPerGeneration(4L * 1024 * 1024);
            prop.setMaxCachedGenerations(256);
            prop.setMaxCachedEvents(100_000);
            prop.setMaxCachedBytes(64L * 1024 * 1024);
            prop.setMaxBufferedEventsPerSubscriber(1024);
            prop.setSseTimeout(60_000L);
            node.getBean(FakeEruptSessionService.class).clear();
        }
        nodeA.getBean(AtomicLong.class).set(OWNER_UID);
        nodeB.getBean(AtomicLong.class).set(OWNER_UID);
        Set<String> keys = sharedTemplate.keys(PREFIX + ":*");
        if (null != keys && !keys.isEmpty()) sharedTemplate.delete(keys);
    }

    // --- 1. Instance A generates, disconnects; instance B resumes with no gaps or duplicates ---

    @Test
    public void instanceAStreamResumesOnInstanceBWithoutGapsOrDuplicates() throws Exception {
        long chatId = newChat();
        String generationId;
        try (SseConnection first = send(portA, chatId, "hello")) {
            List<SseRecord> initial = first.readUntil(3, 5000);
            assertEquals(3, initial.size());
            assertEquals(List.of(1L, 2L, 3L), initial.stream().map(SseRecord::seq).toList());
            generationId = initial.get(0).generationId();
            assertNotNull(generationId);
        }
        // Client disconnected from A; generation keeps running on A's executor writing to Redis
        try (SseConnection resumed = resume(portB, chatId, generationId, "3")) {
            List<SseRecord> replayed = resumed.readUntilDone(10_000);
            assertEquals(22, replayed.size(), "all remaining events must be replayed from B");
            assertEquals(List.of(4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L, 12L, 13L,
                            14L, 15L, 16L, 17L, 18L, 19L, 20L, 21L, 22L, 23L, 24L, 25L),
                    replayed.stream().map(SseRecord::seq).toList(), "seq must be strictly continuous");
            assertEquals(10, replayed.stream().filter(r -> r.event() == SseEvent.TOKEN).count());
            assertEquals(SseEvent.DONE, replayed.get(replayed.size() - 1).event());
        }
        AiChatMessage modelMessage = daoA().lastModelMessage(chatId);
        assertNotNull(modelMessage);
        assertNotEquals(Boolean.TRUE, modelMessage.getInterrupted());
    }

    // --- 2. Replay/live race while instance A is still appending, consumed on instance B ---

    @Test
    public void instanceBReconnectDuringActiveAppendHasNoGapOrDuplicate() throws Exception {
        fakeModel.totalTokens = 40;
        fakeModel.delayMs = 5;
        long chatId = newChat();
        String generationId;
        try (SseConnection first = send(portA, chatId, "race")) {
            List<SseRecord> initial = first.readUntil(5, 5000);
            assertEquals(5, initial.size());
            generationId = initial.get(0).generationId();
        }
        try (SseConnection resumed = resume(portB, chatId, generationId, null)) {
            List<SseRecord> all = resumed.readUntilDone(10_000);
            List<Long> seqs = all.stream().map(SseRecord::seq).toList();
            assertEquals(seqs.size(), seqs.stream().distinct().count(), "duplicate seq");
            for (int i = 1; i <= seqs.size(); i++) assertEquals((long) i, seqs.get(i - 1), "missing seq " + i);
            assertEquals(40, all.stream().filter(r -> r.event() == SseEvent.TOKEN).count());
        }
    }

    // --- 3. Cross-node stop: /stop on B terminates A's worker and DONE is visible on B ---

    @Test
    public void stopOnInstanceBIsVisibleToInstanceAWorkerAndSubscribers() throws Exception {
        fakeModel.totalTokens = 200;
        fakeModel.delayMs = 30;
        long chatId = newChat();
        String generationId;
        try (SseConnection first = send(portA, chatId, "stop across nodes")) {
            generationId = first.readUntil(3, 5000).get(0).generationId();
        }
        assertTrue(fakeModel.tokensProduced.await(3, TimeUnit.SECONDS));
        long producedBefore = fakeModel.produced.get();

        HttpURLConnection stop = open(portB, "/ai/chat/stop?chatId=" + chatId, "GET");
        assertEquals(200, stop.getResponseCode());
        stop.disconnect();

        long deadline = System.currentTimeMillis() + 4000;
        while (fakeModel.produced.get() == producedBefore && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        Thread.sleep(100);
        assertTrue(fakeModel.produced.get() - producedBefore < 10,
                "worker on A did not stop promptly: " + (fakeModel.produced.get() - producedBefore));

        try (SseConnection resumed = resume(portB, chatId, generationId, "0")) {
            List<SseRecord> all = resumed.readUntilDone(5000);
            assertEquals(SseEvent.DONE, all.get(all.size() - 1).event(), "DONE must be cached cross-node");
            assertEquals(1L, all.stream().filter(r -> r.event() == SseEvent.DONE).count());
        }
        assertEquals(Boolean.TRUE, daoA().lastModelMessage(chatId).getInterrupted());
    }

    // --- 4. Cross-node per-user quota (Redis Lua active lease) ---

    @Test
    public void perUserConcurrencyQuotaIsEnforcedAcrossInstances() throws Exception {
        fakeModel.totalTokens = 200;
        fakeModel.delayMs = 30;
        nodeA.getBean(AiProp.class).setMaxConcurrentGenerationsPerUser(1);
        nodeB.getBean(AiProp.class).setMaxConcurrentGenerationsPerUser(1);
        long chatId = newChat();
        long secondChatId = newChat();
        try (SseConnection first = send(portA, chatId, "first")) {
            assertEquals(3, first.readUntil(3, 5000).size());
            // Second generation for the same user on another node must be rejected with 429
            HttpURLConnection second = open(portB, "/ai/chat/send?chatId=" + secondChatId + "&message=blocked", "GET");
            assertEquals(429, second.getResponseCode());
            second.disconnect();
        }
        // Stop on B releases the Redis lease so the user can start again on A
        HttpURLConnection stop = open(portB, "/ai/chat/stop?chatId=" + chatId, "GET");
        assertEquals(200, stop.getResponseCode());
        stop.disconnect();
        fakeModel.totalTokens = 4;
        fakeModel.delayMs = 5;
        long deadline = System.currentTimeMillis() + 4000;
        int status = 429;
        while (System.currentTimeMillis() < deadline) {
            HttpURLConnection retry = open(portA, "/ai/chat/send?chatId=" + secondChatId + "&message=after-release", "GET");
            status = retry.getResponseCode();
            if (status == 200) {
                try (SseConnection ok = new SseConnection(retry)) {
                    assertTrue(ok.readUntilDone(5000).stream().anyMatch(r -> r.event() == SseEvent.DONE));
                }
                break;
            }
            retry.disconnect();
            Thread.sleep(100);
        }
        assertEquals(200, status, "quota lease must be released across nodes after stop");
    }

    // --- 5. MAXLEN/XTRIM gap on /resume returns 404 rather than silently skipping seqs ---

    @Test
    public void trimmedStreamRejectsOutdatedCursorWith404InsteadOfSkipping() throws Exception {
        fakeModel.totalTokens = 6;
        fakeModel.delayMs = 5;
        long chatId = newChat();
        String generationId;
        List<SseRecord> original;
        try (SseConnection first = send(portA, chatId, "trim")) {
            original = first.readUntilDone(5000);
            assertEquals(SseEvent.DONE, original.get(original.size() - 1).event());
            generationId = original.get(0).generationId();
            assertNotNull(generationId);
        }
        assertTrue(original.size() > 4);
        long retainedFirst = original.get(original.size() - 3).seq();
        String streamKey = ((RedisStreamEventStore) nodeA.getBean(StreamEventStore.class)).keyPrefix()
                + "stream:" + generationId;
        assertEquals(original.size() - 3, sharedTemplate.opsForStream().trim(streamKey, 3));

        // Cursor behind the trimmed tail must get 404 (same as expired generation),
        // so the client resets instead of silently skipping the trimmed range.
        HttpURLConnection stale = open(portB, "/ai/chat/resume?chatId=" + chatId
                + "&generationId=" + generationId + "&lastSeq=" + (retainedFirst - 2), "GET");
        assertEquals(404, stale.getResponseCode());
        stale.disconnect();

        // Cursor immediately before the retained head still replays every remaining event.
        try (SseConnection ok = resume(portB, chatId, generationId, String.valueOf(retainedFirst - 1))) {
            List<SseRecord> records = ok.readUntilDone(5000);
            assertFalse(records.isEmpty());
            long expected = retainedFirst;
            for (SseRecord r : records) {
                assertEquals(expected++, r.seq(), "replayed seq must be gapless");
            }
            assertEquals(SseEvent.DONE, records.get(records.size() - 1).event());
        }
    }

    // --- HTTP helpers ---

    private static String base(int port) {
        return "http://127.0.0.1:" + port + EruptRestPath.ERUPT_API;
    }

    private static HttpURLConnection open(int port, String path, String method) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(base(port) + path).openConnection();
        conn.setRequestMethod(method);
        conn.setRequestProperty("Accept", "text/event-stream, application/json, */*");
        conn.setConnectTimeout(3000);
        conn.setReadTimeout(10_000);
        return conn;
    }

    private static SseConnection send(int port, long chatId, String message) throws Exception {
        return new SseConnection(open(port, "/ai/chat/send?chatId=" + chatId
                + "&message=" + java.net.URLEncoder.encode(message, StandardCharsets.UTF_8), "GET"));
    }

    private static SseConnection resume(int port, long chatId, String generationId, String lastEventId) throws Exception {
        String url = "/ai/chat/resume?chatId=" + chatId + "&generationId=" + generationId;
        HttpURLConnection conn = open(port, url, "GET");
        if (lastEventId != null) conn.setRequestProperty("Last-Event-ID", lastEventId);
        return new SseConnection(conn);
    }

    private record SseRecord(long seq, String generationId, SseEvent event, String data) {
    }

    private static final class SseConnection implements AutoCloseable {
        final HttpURLConnection conn;
        private final BufferedReader reader;
        private final int httpStatus;

        SseConnection(HttpURLConnection conn) throws Exception {
            this.conn = conn;
            conn.connect();
            this.httpStatus = conn.getResponseCode();
            if (httpStatus >= 400) {
                String body = null == conn.getErrorStream() ? ""
                        : new String(conn.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
                System.out.println("SSE HTTP " + httpStatus + " " + conn.getURL() + " body=" + body);
                this.reader = null;
                return;
            }
            this.reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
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

    // --- Fake model (no external calls) ---

    private static final class FakeLlmCore extends LlmCore {
        private final String code;
        volatile int totalTokens;
        volatile long delayMs;
        volatile Throwable error;
        volatile CountDownLatch tokensProduced = new CountDownLatch(1);
        final AtomicLong produced = new AtomicLong();
        private static final ThreadLocal<String> INIT_CODE = new ThreadLocal<>();

        static FakeLlmCore create(String code, int totalTokens, long delayMs) {
            INIT_CODE.set(code);
            try {
                return new FakeLlmCore(code, totalTokens, delayMs);
            } finally {
                INIT_CODE.remove();
            }
        }

        private FakeLlmCore(String code, int totalTokens, long delayMs) {
            this.code = code;
            this.totalTokens = totalTokens;
            this.delayMs = delayMs;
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
            emitTokens(listener);
        }

        private void emitTokens(Consumer<SseListener> listener) {
            try {
                for (int i = 0; i < totalTokens; i++) {
                    if (Thread.currentThread().isInterrupted()) return;
                    produced.incrementAndGet();
                    if (i == 0) tokensProduced.countDown();
                    listener.accept(SseListener.builder().currMessage("T" + i + " ").build());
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

    // --- Per-node minimal Spring context ---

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
        StringRedisTemplate stringRedisTemplate(
                @org.springframework.beans.factory.annotation.Value("${erupt.ai.redis-host:127.0.0.1}") String host,
                @org.springframework.beans.factory.annotation.Value("${erupt.ai.redis-port:6379}") int port) {
            LettuceConnectionFactory factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port));
            factory.afterPropertiesSet();
            StringRedisTemplate template = new StringRedisTemplate(factory);
            template.afterPropertiesSet();
            return template;
        }

        @Bean
        StreamEventStore streamEventStore(StringRedisTemplate template, AiProp aiProp) {
            return new RedisStreamEventStore(template, aiProp, null);
        }

        @Bean(name = "aiStreamGenerationExecutor")
        Executor aiStreamGenerationExecutor(
                @org.springframework.beans.factory.annotation.Value("${test.node.name:node}") String node) {
            ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
            executor.setCorePoolSize(8);
            executor.setMaxPoolSize(32);
            executor.setQueueCapacity(128);
            executor.setThreadNamePrefix("test-redis-" + node + "-");
            executor.initialize();
            return executor;
        }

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
        ResumableChatService resumableChatService(AiProp aiProp, FakeEruptDao dao, FakeEruptSessionService session,
                                                  LLMService llmService, StreamEventStore store,
                                                  @org.springframework.beans.factory.annotation.Qualifier("aiStreamGenerationExecutor")
                                                  Executor executor) {
            ResumableChatService service = new ResumableChatService(null);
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
                Long id = eqValues.stream().filter(Long.class::isInstance)
                        .map(Long.class::cast).findFirst().orElse(null);
                AiChat chat = chats.get(id);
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
