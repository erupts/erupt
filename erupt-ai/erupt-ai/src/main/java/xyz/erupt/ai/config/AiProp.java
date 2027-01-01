package xyz.erupt.ai.config;

import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * @author YuePeng
 * date 2025/2/25 22:19
 */
@Getter
@Setter
@Component
@ConfigurationProperties("erupt.ai")
public class AiProp {

    // No language is named here on purpose: the reply language follows the console the
    // request came from, and a hint in this prompt would only pull the model away from it
    private String systemPrompt = """
            You are Erupt AI. You will provide users with safe, helpful, and accurate responses.
            At the same time, you will refuse any answers related to terrorism, racial
            discrimination, or pornographic violence and other such issues.
            """;

    private int messageChunkSize = 20;

    private int messageDelay = 30;

    // Name a new chat after its first message with a short extra call to the model answering it
    private boolean autoTitle = true;

    // Browser-facing SSE emitter timeout (milliseconds)
    private Long sseTimeout = 15L * 60 * 1000;

    // Read timeout for a single HTTP request to the LLM provider. langchain4j defaults
    // to 60s, far too short for long non-streaming generations such as canvas pages
    private Duration requestTimeout = Duration.ofMinutes(15);

    // Max sequential tool invocations per chat turn; the ReAct loop aborts beyond this,
    // guarding against runaway tool-call loops
    private int maxSequentialToolsInvocations = 30;

    // Decouple generation from the browser SSE connection so a dropped connection can resume
    // from the last received event. Off by default: existing deployments keep the exact
    // previous SSE behavior and interrupted semantics.
    private boolean resumableStream = false;

    // Limits applied only when resumableStream is enabled
    // Max simultaneous background generations per logged-in user
    private int maxConcurrentGenerationsPerUser = 3;

    // Max wall-clock duration of a single background generation; exceeded generations are
    // terminated and persisted as interrupted
    private Duration maxGenerationDuration = Duration.ofMinutes(10);

    // How long a generation's cached SSE events stay replayable for reconnects
    private Duration eventCacheTtl = Duration.ofMinutes(30);

    // Max simultaneous background generations across all users (0 = unlimited)
    private int maxConcurrentGenerationsTotal = 64;

    // Hard memory caps for the in-memory event cache; exceeding a generation's cap
    // terminates that generation with an explicit error terminal event. Global caps
    // evict the oldest completed generations first, then reject new ones.
    private int maxEventsPerGeneration = 4096;

    private long maxEventBytesPerGeneration = 4L * 1024 * 1024;

    private int maxCachedGenerations = 256;

    private long maxCachedEvents = 100_000;

    private long maxCachedBytes = 64L * 1024 * 1024;

    // Max live events buffered for one slow SSE subscriber before forcing a reconnect
    private int maxBufferedEventsPerSubscriber = 1024;

    // Event cache backend when resumableStream is enabled: memory (default) | redis.
    // The redis backend requires spring-boot-starter-data-redis and a reachable Redis;
    // it fails fast on startup rather than silently falling back to the single-node cache.
    private String streamStore = "memory";

    // Redis key prefix for the resumable stream event cache
    private String redisKeyPrefix = "erupt:ai:resume";

    @PostConstruct
    public void validateStreamStore() {
        String store = null == streamStore ? "memory" : streamStore.trim().toLowerCase(java.util.Locale.ROOT);
        if (!"memory".equals(store) && !"redis".equals(store)) {
            throw new IllegalArgumentException(
                    "Invalid erupt.ai.stream-store=" + streamStore + "; expected memory or redis");
        }
    }

}
