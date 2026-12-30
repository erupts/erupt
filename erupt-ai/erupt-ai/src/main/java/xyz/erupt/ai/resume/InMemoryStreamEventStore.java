package xyz.erupt.ai.resume;

import org.springframework.lang.Nullable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import xyz.erupt.ai.config.AiProp;
import xyz.erupt.ai.constants.SseEvent;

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
 * Single-node, TTL-bounded event cache for resumable SSE streams.
 *
 * <p>One lock covers the generation map, the seq counter and every subscriber queue.
 * Because {@link #append} and {@link #subscribe} share that lock, a live event is either
 * included in the subscription's replay snapshot or delivered to its live queue, never
 * lost in the gap between the two. Consumers still deduplicate by seq to handle overlap.
 */
@Component
public class InMemoryStreamEventStore implements StreamEventStore {

    private final AiProp aiProp;

    private final Clock clock;

    private final Object lock = new Object();

    private final Map<String, GenerationState> generations = new LinkedHashMap<>();

    public InMemoryStreamEventStore(AiProp aiProp, @Nullable Clock clock) {
        this.aiProp = aiProp;
        this.clock = null == clock ? Clock.systemUTC() : clock;
    }

    @Override
    public void register(GenerationRecord record) {
        synchronized (lock) {
            purgeExpiredLocked(clock.millis());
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
            StreamEvent streamEvent = new StreamEvent(generationId, seq, event, data, now);
            state.events.add(streamEvent);
            if (streamEvent.isTerminal()) state.terminal = true;
            for (Subscription subscription : state.subscribers) {
                subscription.queue.offer(streamEvent);
            }
            return streamEvent;
        }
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
            Subscription subscription = new Subscription(generationId, replay);
            state.subscribers.add(subscription);
            return subscription;
        }
    }

    @Override
    public void delete(String generationId) {
        synchronized (lock) {
            GenerationState state = generations.remove(generationId);
            if (null != state) closeSubscribers(state);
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

    private void drop(String generationId, GenerationState state) {
        generations.remove(generationId);
        closeSubscribers(state);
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
        boolean terminal;

        GenerationState(GenerationRecord record) {
            this.record = record;
        }
    }

    private final class Subscription implements StreamSubscription {
        private final String generationId;
        private final LinkedBlockingQueue<StreamEvent> queue = new LinkedBlockingQueue<>();
        private final List<StreamEvent> replay;
        private volatile boolean closed;

        Subscription(String generationId, List<StreamEvent> replay) {
            this.generationId = generationId;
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
