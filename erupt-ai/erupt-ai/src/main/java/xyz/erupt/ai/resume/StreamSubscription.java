package xyz.erupt.ai.resume;

import java.util.List;

/**
 * A reconnect subscription: the cached history with {@code seq > lastSeq} taken atomically
 * together with a live queue of events appended afterwards. Both are ordered by seq and
 * may overlap by one or more events, which the consumer deduplicates by seq.
 */
public interface StreamSubscription extends AutoCloseable {

    List<StreamEvent> replay();

    /** Next live event, or {@code null} if none arrived within the timeout. */
    StreamEvent poll(long timeoutMillis) throws InterruptedException;

    boolean isClosed();

    @Override
    void close();

}
