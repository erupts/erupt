package xyz.erupt.ai.resume;

import xyz.erupt.ai.constants.SseEvent;

/**
 * Storage abstraction for resumable SSE events. This PR ships only the single-node
 * in-memory implementation; the second step can back the same contract with Redis Streams
 * (register -> metadata key, append -> XADD, subscribe -> XRANGE + XREAD, delete -> DEL).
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

}
