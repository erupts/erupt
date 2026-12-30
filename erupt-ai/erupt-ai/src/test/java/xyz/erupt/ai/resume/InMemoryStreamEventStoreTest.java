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

}
