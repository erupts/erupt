package xyz.erupt.ai.resume;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.lang.Nullable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import xyz.erupt.ai.config.AiProp;
import xyz.erupt.ai.constants.SseEvent;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Single-node, TTL-bounded and hard-cap-bounded event cache for resumable SSE streams.
 *
 * <p>One lock covers the generation map, the seq counter, the byte counters and every
 * subscriber queue. Because {@link #append} and {@link #subscribe} share that lock, a live
 * event is either included in the subscription's replay snapshot or delivered to its live
 * queue, never lost in the gap between the two. Consumers still deduplicate by seq to
 * handle overlap.
 *
 * <p>Hard caps never silently discard an event: a generation that hits its own cap is
 * marked truncated and {@link #append} throws {@link StreamLimitExceededException} so the
 * caller terminates it with an explicit error terminal event. Global caps evict whole
 * completed generations (never partial history), then reject a new registration.
 */
@Component
public class InMemoryStreamEventStore implements StreamEventStore {

    private static final Logger log = LoggerFactory.getLogger(InMemoryStreamEventStore.class);

    // Fixed per-event overhead for seq, event name, timestamp and JSON framing
    private static final long EVENT_OVERHEAD_BYTES = 128L;

    private final AiProp aiProp;

    private final Clock clock;

    private final Object lock = new Object();

    private final Map<String, GenerationState> generations = new LinkedHashMap<>();

    private long totalEvents;

    private long totalBytes;

    public InMemoryStreamEventStore(AiProp aiProp, @Nullable Clock clock) {
        this.aiProp = aiProp;
        this.clock = null == clock ? Clock.systemUTC() : clock;
    }

    @Override
    public void register(GenerationRecord record) {
        synchronized (lock) {
            purgeExpiredLocked(clock.millis());
            evictToFitLocked();
            generations.put(record.getGenerationId(), new GenerationState(record));
        }
    }

    @Override
    public GenerationRecord find(String generationId) {
        synchronized (lock) {
            GenerationState state = generations.get(generationId);
            if (null == state) return null;
            if (isExpired(state, clock.millis())) {
                drop(generationId, state);
                return null;
            }
            return state.record;
        }
    }

    @Override
    public long currentSeq(String generationId) {
        synchronized (lock) {
            GenerationState state = generations.get(generationId);
            if (null == state) return -1L;
            if (isExpired(state, clock.millis())) {
                drop(generationId, state);
                return -1L;
            }
            return state.events.isEmpty() ? 0L : state.events.get(state.events.size() - 1).getSeq();
        }
    }

    @Override
    public StreamEvent append(String generationId, SseEvent event, String data) {
        synchronized (lock) {
            GenerationState state = generations.get(generationId);
            if (null == state) return null;
            long now = clock.millis();
            if (isExpired(state, now)) {
                drop(generationId, state);
                return null;
            }
            if (state.terminal) return null;
            long seq = state.events.size() + 1L;
            long bytes = estimatedBytes(data);
            // Terminal events are reserved a slot so an over-limit generation can still
            // publish an explicit error/DONE terminal instead of hanging subscribers.
            if (event != SseEvent.DONE) {
                String exceeded = capExceeded(state, bytes);
                if (null != exceeded) {
                    state.truncated = true;
                    state.record.setTruncated(true);
                    throw new StreamLimitExceededException(exceeded);
                }
            }
            return pushLocked(state, generationId, seq, event, data, now, bytes);
        }
    }

    @Override
    public void appendTerminal(String generationId, String errorText) {
        synchronized (lock) {
            GenerationState state = generations.get(generationId);
            if (null == state || state.terminal) return;
            long now = clock.millis();
            if (isExpired(state, now)) {
                drop(generationId, state);
                return;
            }
            if (null != errorText && !errorText.isEmpty()) {
                pushLocked(state, generationId, state.events.size() + 1L, SseEvent.TOKEN,
                        errorText, now, estimatedBytes(errorText));
            }
            pushLocked(state, generationId, state.events.size() + 1L, SseEvent.DONE,
                    null, now, estimatedBytes(null));
        }
    }

    private StreamEvent pushLocked(GenerationState state, String generationId, long seq,
                                   SseEvent event, String data, long now, long bytes) {
        StreamEvent streamEvent = new StreamEvent(generationId, seq, event, data, now);
        state.events.add(streamEvent);
        state.eventBytes += bytes;
        totalEvents++;
        totalBytes += bytes;
        if (streamEvent.isTerminal()) state.terminal = true;
        for (Subscription subscription : state.subscribers) {
            if (!subscription.queue.offer(streamEvent)) {
                subscription.closeLocked();
                log.warn("SSE subscriber queue overflow for generation {}; forcing reconnect", generationId);
            }
        }
        return streamEvent;
    }

    @Override
    public StreamSubscription subscribe(String generationId, long lastSeq) {
        synchronized (lock) {
            GenerationState state = generations.get(generationId);
            if (null == state) return null;
            long now = clock.millis();
            if (isExpired(state, now)) {
                drop(generationId, state);
                return null;
            }
            List<StreamEvent> replay = new ArrayList<>();
            for (StreamEvent e : state.events) {
                if (e.getSeq() > lastSeq) replay.add(e);
            }
            int capacity = aiProp.getMaxBufferedEventsPerSubscriber();
            Subscription subscription = new Subscription(generationId,
                    capacity > 0 ? new LinkedBlockingQueue<>(capacity) : new LinkedBlockingQueue<>(), replay);
            state.subscribers.add(subscription);
            return subscription;
        }
    }

    @Override
    public void delete(String generationId) {
        synchronized (lock) {
            GenerationState state = generations.remove(generationId);
            if (null != state) {
                subtract(state);
                closeSubscribers(state);
            }
        }
    }

    @Override
    @Scheduled(fixedDelay = 60_000)
    public void purgeExpired() {
        synchronized (lock) {
            purgeExpiredLocked(clock.millis());
        }
    }

    private void purgeExpiredLocked(long now) {
        List<String> expired = new ArrayList<>();
        for (Map.Entry<String, GenerationState> entry : generations.entrySet()) {
            if (isExpired(entry.getValue(), now)) expired.add(entry.getKey());
        }
        for (String id : expired) {
            drop(id, generations.get(id));
        }
    }

    private boolean isExpired(GenerationState state, long now) {
        long ttl = aiProp.getEventCacheTtl().toMillis();
        return ttl <= 0 || now - state.record.getCreatedAtMillis() >= ttl;
    }

    private void evictToFitLocked() {
        while (overGlobalLimits(0L)) {
            String victim = null;
            for (Map.Entry<String, GenerationState> entry : generations.entrySet()) {
                if (entry.getValue().terminal) {
                    victim = entry.getKey();
                    break;
                }
            }
            if (null == victim) {
                throw new StreamLimitExceededException("In-memory event cache is full");
            }
            drop(victim, generations.get(victim));
        }
    }

    private boolean overGlobalLimits(long extraBytes) {
        int maxGenerations = aiProp.getMaxCachedGenerations();
        return (maxGenerations > 0 && generations.size() >= maxGenerations)
                || overAppendGlobalLimits(extraBytes);
    }

    private boolean overAppendGlobalLimits(long extraBytes) {
        long maxEvents = aiProp.getMaxCachedEvents();
        long maxBytes = aiProp.getMaxCachedBytes();
        return (maxEvents > 0 && totalEvents + 1 > maxEvents)
                || (maxBytes > 0 && totalBytes + extraBytes > maxBytes);
    }

    private String capExceeded(GenerationState state, long bytes) {
        int maxPerGeneration = aiProp.getMaxEventsPerGeneration();
        long maxBytesPerGeneration = aiProp.getMaxEventBytesPerGeneration();
        if (maxPerGeneration > 0 && state.events.size() >= maxPerGeneration) {
            return "maxEventsPerGeneration exceeded (" + maxPerGeneration + ")";
        }
        if (maxBytesPerGeneration > 0 && state.eventBytes + bytes > maxBytesPerGeneration) {
            return "maxEventBytesPerGeneration exceeded (" + maxBytesPerGeneration + ")";
        }
        if (overAppendGlobalLimits(bytes)) {
            return "global in-memory event cache limit exceeded";
        }
        return null;
    }

    private static long estimatedBytes(String data) {
        return EVENT_OVERHEAD_BYTES + (null == data ? 0L : data.getBytes(StandardCharsets.UTF_8).length);
    }

    private void drop(String generationId, GenerationState state) {
        generations.remove(generationId);
        subtract(state);
        closeSubscribers(state);
    }

    private void subtract(GenerationState state) {
        totalEvents -= state.events.size();
        totalBytes -= state.eventBytes;
    }

    private void closeSubscribers(GenerationState state) {
        for (Subscription subscription : state.subscribers) {
            subscription.closeLocked();
        }
        state.subscribers.clear();
    }

    private static final class GenerationState {
        final GenerationRecord record;
        final List<StreamEvent> events = new ArrayList<>();
        final Set<Subscription> subscribers = new LinkedHashSet<>();
        long eventBytes;
        boolean terminal;
        boolean truncated;

        GenerationState(GenerationRecord record) {
            this.record = record;
        }
    }

    private final class Subscription implements StreamSubscription {
        private final String generationId;
        private final LinkedBlockingQueue<StreamEvent> queue;
        private final List<StreamEvent> replay;
        private volatile boolean closed;

        Subscription(String generationId, LinkedBlockingQueue<StreamEvent> queue, List<StreamEvent> replay) {
            this.generationId = generationId;
            this.queue = queue;
            this.replay = replay;
        }

        @Override
        public List<StreamEvent> replay() {
            return replay;
        }

        @Override
        public StreamEvent poll(long timeoutMillis) throws InterruptedException {
            if (closed && queue.isEmpty()) return null;
            return queue.poll(timeoutMillis, TimeUnit.MILLISECONDS);
        }

        @Override
        public boolean isClosed() {
            return closed;
        }

        @Override
        public void close() {
            synchronized (lock) {
                closeLocked();
                GenerationState state = generations.get(generationId);
                if (null != state) state.subscribers.remove(this);
            }
        }

        void closeLocked() {
            closed = true;
        }
    }

}
