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

    /** Appends one event and assigns a strictly increasing seq; {@code null} if expired. */
    StreamEvent append(String generationId, SseEvent event, String data);

    /**
     * Atomically snapshots cached events with {@code seq > lastSeq} and registers a live
     * listener. Returns {@code null} when the generation is unknown or expired.
     */
    StreamSubscription subscribe(String generationId, long lastSeq);

    void delete(String generationId);

    void purgeExpired();

}
