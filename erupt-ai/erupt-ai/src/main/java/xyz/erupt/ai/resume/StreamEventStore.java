package xyz.erupt.ai.resume;

import xyz.erupt.ai.constants.SseEvent;

/**
 * Storage abstraction for resumable SSE events. Two backends implement this contract:
 * {@link InMemoryStreamEventStore} (single node, default) and {@code RedisStreamEventStore}
 * (multi-node, Redis Streams: register -> metadata key, append -> XADD,
 * subscribe -> XRANGE + XREAD, delete -> DEL).
 *
 * <p>The default methods for cross-node active quotas and stop signals are no-ops for
 * the in-memory backend; the Redis backend overrides them with atomic Lua scripts so
 * that quota admission and terminal visibility are shared across instances.
 */
public interface StreamEventStore {

    void register(GenerationRecord record);

    /** Returns {@code null} when the generation is unknown or expired. */
    GenerationRecord find(String generationId);

    /** Appends one event and assigns a strictly increasing seq; {@code null} if expired.
     * Throws {@link StreamLimitExceededException} instead of dropping an event when a hard cap is hit. */
    StreamEvent append(String generationId, SseEvent event, String data);

    /**
     * Publishes a bounded error text followed by a single DONE terminal, bypassing caps
     * so a generation terminated by a limit still has an explicit cached terminal.
     */
    void appendTerminal(String generationId, String errorText);

    /** Highest cached seq for a generation, or {@code -1} when unknown/expired. */
    long currentSeq(String generationId);

    /**
     * Atomically snapshots cached events with {@code seq > lastSeq} and registers a live
     * listener. Returns {@code null} when the generation is unknown or expired.
     */
    StreamSubscription subscribe(String generationId, long lastSeq);

    void delete(String generationId);

    void purgeExpired();

    /**
     * Atomically admits a new active generation under the cluster-wide per-user and total
     * concurrency limits. Returns {@code true} when admitted; the in-memory backend leaves
     * quota enforcement to the local service map and always returns {@code true}.
     */
    default boolean tryAcquireActive(String generationId, Long userId, long startedAtMillis) {
        return true;
    }

    /** Releases an active generation slot (idempotent on the in-memory backend). */
    default void releaseActive(String generationId) {
    }

    /** Raises a cluster-wide stop signal for the given chat. */
    default void requestStop(Long chatId) {
    }

    /** Whether a cluster-wide stop signal is currently raised for the given chat. */
    default boolean isStopRequested(Long chatId) {
        return false;
    }

}
