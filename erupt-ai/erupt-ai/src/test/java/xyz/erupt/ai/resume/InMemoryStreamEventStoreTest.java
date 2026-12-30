package xyz.erupt.ai.resume;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import xyz.erupt.ai.config.AiProp;
import xyz.erupt.ai.constants.SseEvent;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies seq continuity, TTL expiry and the replay/live handoff race that a reconnect
 * must handle without losing or duplicating events.
 */
public class InMemoryStreamEventStoreTest {

    private AiProp aiProp;

    private MutableClock clock;

    private InMemoryStreamEventStore store;

    @BeforeEach
    public void setUp() {
        aiProp = new AiProp();
        aiProp.setEventCacheTtl(Duration.ofMinutes(30));
        clock = new MutableClock();
        store = new InMemoryStreamEventStore(aiProp, clock);
    }

    @Test
    public void appendsSequentialSeqAndReplaysAfterLastSeqIncludingTerminal() {
        store.register(new GenerationRecord("g1", 10L, 1L, clock.millis()));
        assertEquals(1L, store.append("g1", SseEvent.TOKEN, "a").getSeq());
        assertEquals(2L, store.append("g1", SseEvent.TOKEN, "b").getSeq());
        assertEquals(3L, store.append("g1", SseEvent.DONE, null).getSeq());
        assertNull(store.append("g1", SseEvent.TOKEN, "late"), "no events after terminal");

        StreamSubscription subscription = store.subscribe("g1", 1);
        List<StreamEvent> replay = subscription.replay();
        assertEquals(List.of(2L, 3L), replay.stream().map(StreamEvent::getSeq).toList());
        assertTrue(replay.get(1).isTerminal());
        subscription.close();
    }

    @Test
    public void unsubscribeStopsLiveDelivery() throws Exception {
        store.register(new GenerationRecord("g1", 10L, 1L, clock.millis()));
        StreamSubscription subscription = store.subscribe("g1", 0);
        store.append("g1", SseEvent.TOKEN, "a");
        assertEquals("a", subscription.poll(100).getData());
        subscription.close();
        assertNull(subscription.poll(100));
    }

    @Test
    public void ttlExpiryRemovesGenerationAndRejectsSubscribe() {
        store.register(new GenerationRecord("g1", 10L, 1L, clock.millis()));
        store.append("g1", SseEvent.TOKEN, "a");
        assertNotNull(store.find("g1"));

        clock.advanceMillis(Duration.ofMinutes(30).toMillis());
        assertNull(store.find("g1"));
        assertNull(store.subscribe("g1", 0));
        assertNull(store.append("g1", SseEvent.TOKEN, "late"));
        store.purgeExpired();
        assertTrue(store.find("g1") == null);
    }

    @Test
    public void subscribeDuringConcurrentAppendHasNoGapOrDuplicate() throws Exception {
        int total = 200;
        store.register(new GenerationRecord("g-race", 10L, 1L, clock.millis()));
        CountDownLatch firstAppended = new CountDownLatch(1);
        AtomicBoolean writerFailed = new AtomicBoolean(false);
        Thread writer = new Thread(() -> {
            try {
                for (int i = 1; i <= total; i++) {
                    store.append("g-race", SseEvent.TOKEN, "t" + i);
                    if (i == 1) firstAppended.countDown();
                    if (i % 10 == 0) Thread.yield();
                }
                store.append("g-race", SseEvent.DONE, null);
            } catch (Exception e) {
                writerFailed.set(true);
            }
        });
        writer.start();
        assertTrue(firstAppended.await(5, TimeUnit.SECONDS));

        // Subscribe while the writer is still appending: replay + live must cover 1..total+1 exactly once
        StreamSubscription subscription = store.subscribe("g-race", 0);
        List<Long> seen = new ArrayList<>();
        boolean terminal = false;
        for (StreamEvent e : subscription.replay()) {
            seen.add(e.getSeq());
            if (e.isTerminal()) terminal = true;
        }
        while (!terminal) {
            StreamEvent live = subscription.poll(2000);
            assertNotNull(live, "live stream stalled");
            seen.add(live.getSeq());
            if (live.isTerminal()) break;
        }
        writer.join(5000);
        subscription.close();
        assertFalse(writerFailed.get());
        assertEquals(total + 1, seen.size(), "missing or duplicated events across replay/live handoff");
        for (int i = 1; i <= total + 1; i++) {
            assertTrue(seen.contains((long) i), "missing seq " + i);
        }
        assertEquals(total + 1, seen.stream().distinct().count(), "duplicate seq detected");
    }

    @Test
    public void recordsCarryOwnerAndChatForReconnectValidation() {
        store.register(new GenerationRecord("g-owner", 42L, 7L, clock.millis()));
        GenerationRecord record = store.find("g-owner");
        assertNotNull(record);
        assertEquals(42L, record.getChatId());
        assertEquals(7L, record.getUserId());
    }

    @Test
    public void perGenerationEventCapThrowsAndReservesExplicitErrorTerminal() {
        aiProp.setMaxEventsPerGeneration(5);
        store.register(new GenerationRecord("g-cap", 10L, 1L, clock.millis()));
        for (int i = 1; i <= 5; i++) {
            assertEquals(i, store.append("g-cap", SseEvent.TOKEN, "t" + i).getSeq());
        }
        assertThrows(StreamLimitExceededException.class, () -> store.append("g-cap", SseEvent.TOKEN, "t6"));
        GenerationRecord record = store.find("g-cap");
        assertNotNull(record);
        assertTrue(record.isTruncated(), "truncation must be visible to resume validation");

        store.appendTerminal("g-cap", "event cap exceeded");
        StreamSubscription subscription = store.subscribe("g-cap", 0);
        List<StreamEvent> events = subscription.replay();
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L),
                events.stream().map(StreamEvent::getSeq).toList(), "seq must stay continuous");
        assertEquals(SseEvent.DONE, events.get(6).getEvent());
        assertEquals("event cap exceeded", events.get(5).getData());
        assertNull(store.append("g-cap", SseEvent.TOKEN, "late"), "no events after terminal");
        subscription.close();
    }

    @Test
    public void perGenerationByteCapThrowsInsteadOfDroppingEvents() {
        aiProp.setMaxEventBytesPerGeneration(400);
        store.register(new GenerationRecord("g-bytes", 10L, 1L, clock.millis()));
        String payload = "x".repeat(50);
        assertNotNull(store.append("g-bytes", SseEvent.TOKEN, payload));
        assertNotNull(store.append("g-bytes", SseEvent.TOKEN, payload));
        assertThrows(StreamLimitExceededException.class,
                () -> store.append("g-bytes", SseEvent.TOKEN, payload + payload + payload));
        assertTrue(store.find("g-bytes").isTruncated());
    }

    @Test
    public void globalCapsEvictCompletedGenerationsAndRejectWhenOnlyActiveRemain() {
        aiProp.setMaxCachedGenerations(2);
        store.register(new GenerationRecord("g1", 10L, 1L, clock.millis()));
        store.append("g1", SseEvent.TOKEN, "a");
        store.append("g1", SseEvent.DONE, null);
        store.register(new GenerationRecord("g2", 11L, 1L, clock.millis()));
        store.append("g2", SseEvent.TOKEN, "b");
        store.append("g2", SseEvent.DONE, null);
        store.register(new GenerationRecord("g3", 12L, 1L, clock.millis()));
        assertNull(store.find("g1"), "oldest completed generation must be evicted whole");
        assertNotNull(store.find("g2"));
        assertNotNull(store.find("g3"));

        // g3 is still active; g2 cannot be evicted by the active-only rule below
        aiProp.setMaxCachedGenerations(1);
        assertThrows(StreamLimitExceededException.class,
                () -> store.register(new GenerationRecord("g4", 13L, 1L, clock.millis())));
        assertNull(store.find("g4"));
    }

    @Test
    public void globalEventCapEvictsCompletedGenerationBeforeOverflow() {
        aiProp.setMaxCachedEvents(2);
        store.register(new GenerationRecord("g1", 10L, 1L, clock.millis()));
        store.append("g1", SseEvent.TOKEN, "a");
        store.append("g1", SseEvent.DONE, null);
        store.register(new GenerationRecord("g2", 11L, 1L, clock.millis()));
        assertNull(store.find("g1"), "completed generation evicted as whole to keep replay intact");
        assertNotNull(store.append("g2", SseEvent.TOKEN, "b"));
        assertNotNull(store.append("g2", SseEvent.TOKEN, "c"));
        assertThrows(StreamLimitExceededException.class,
                () -> store.append("g2", SseEvent.TOKEN, "d"), "no event may be dropped silently");
        store.appendTerminal("g2", "global cap exceeded");
        StreamSubscription subscription = store.subscribe("g2", 0);
        List<StreamEvent> events = subscription.replay();
        assertEquals(4, events.size());
        assertEquals("global cap exceeded", events.get(2).getData());
        assertEquals(SseEvent.DONE, events.get(3).getEvent());
        subscription.close();
    }

    @Test
    public void subscriberQueueOverflowClosesSubscriptionToForceReconnect() throws Exception {
        aiProp.setMaxBufferedEventsPerSubscriber(2);
        store.register(new GenerationRecord("g-slow", 10L, 1L, clock.millis()));
        StreamSubscription slow = store.subscribe("g-slow", 0);
        int appended = 0;
        for (; appended < 10 && !slow.isClosed(); appended++) {
            store.append("g-slow", SseEvent.TOKEN, "t" + appended);
        }
        assertTrue(slow.isClosed(), "slow consumer must not accumulate an unbounded queue");
        assertTrue(appended <= 3);
        StreamSubscription fresh = store.subscribe("g-slow", 0);
        assertEquals(appended, fresh.replay().size(), "cached history remains intact for reconnect");
        fresh.close();
        slow.close();
    }

    @Test
    public void currentSeqTracksHighestSeqAndRejectsExpiredGeneration() {
        store.register(new GenerationRecord("g-seq", 10L, 1L, clock.millis()));
        assertEquals(0L, store.currentSeq("g-seq"));
        store.append("g-seq", SseEvent.TOKEN, "a");
        store.append("g-seq", SseEvent.TOKEN, "b");
        assertEquals(2L, store.currentSeq("g-seq"));
        store.append("g-seq", SseEvent.DONE, null);
        assertEquals(3L, store.currentSeq("g-seq"));
        assertEquals(-1L, store.currentSeq("unknown"));
        clock.advanceMillis(Duration.ofMinutes(31).toMillis());
        assertEquals(-1L, store.currentSeq("g-seq"));
    }

    @Test
    public void concurrentTerminalWritersProduceExactlyOneDoneAndNoEventsAfter() throws Exception {
        int threads = 8;
        store.register(new GenerationRecord("g-race-terminal", 10L, 1L, clock.millis()));
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> workers = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            final int index = i;
            Thread t = new Thread(() -> {
                try {
                    start.await();
                    if (index % 2 == 0) store.append("g-race-terminal", SseEvent.TOKEN, "late" + index);
                    else store.appendTerminal("g-race-terminal", "terminal" + index);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            });
            workers.add(t);
            t.start();
        }
        start.countDown();
        for (Thread t : workers) t.join(5000);

        StreamSubscription subscription = store.subscribe("g-race-terminal", 0);
        List<StreamEvent> events = subscription.replay();
        long doneCount = events.stream().filter(StreamEvent::isTerminal).count();
        assertEquals(1L, doneCount, "exactly one terminal event");
        assertTrue(events.get(events.size() - 1).isTerminal(), "DONE must be the last event");
        for (int i = 0; i < events.size(); i++) {
            assertEquals(i + 1L, events.get(i).getSeq(), "seq must remain gapless");
        }
        subscription.close();
    }

}
