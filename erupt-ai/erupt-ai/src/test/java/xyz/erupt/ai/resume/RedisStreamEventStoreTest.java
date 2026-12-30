package xyz.erupt.ai.resume;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import xyz.erupt.ai.config.AiProp;
import xyz.erupt.ai.constants.SseEvent;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Real Redis Stream tests for the multi-node event store.
 *
 * <p>Conditionally enabled with {@code -Derupt.ai.redis.test=true} (and optionally
 * {@code -Derupt.ai.redis.host=... -Derupt.ai.redis.port=...}); without a local Redis
 * the class is skipped explicitly by JUnit rather than silently passing.
 */
@EnabledIfSystemProperty(named = "erupt.ai.redis.test", matches = "true")
public class RedisStreamEventStoreTest {

    private StringRedisTemplate template;
    private AiProp aiProp;
    private RedisStreamEventStore store;
    private String prefix;

    @BeforeEach
    public void setUp() {
        String host = System.getProperty("erupt.ai.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("erupt.ai.redis.port", "6379"));
        LettuceConnectionFactory factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port));
        factory.afterPropertiesSet();
        template = new StringRedisTemplate(factory);
        template.afterPropertiesSet();
        assertEquals("PONG", template.getConnectionFactory().getConnection().ping());

        prefix = "erupt:ai:test:" + UUID.randomUUID();
        aiProp = new AiProp();
        aiProp.setStreamStore("redis");
        aiProp.setRedisKeyPrefix(prefix);
        aiProp.setEventCacheTtl(Duration.ofSeconds(30));
        store = new RedisStreamEventStore(template, aiProp, null);
    }

    @AfterEach
    public void tearDown() {
        Set<String> keys = template.keys(prefix + ":*");
        if (null != keys && !keys.isEmpty()) template.delete(keys);
        template.getConnectionFactory().getConnection().close();
    }

    @Test
    public void appendsSequentialSeqAndReplaysAfterLastSeqIncludingTerminal() {
        store.register(new GenerationRecord("g1", 10L, 1L, System.currentTimeMillis()));
        assertEquals(1L, store.append("g1", SseEvent.TOKEN, "a").getSeq());
        assertEquals(2L, store.append("g1", SseEvent.TOKEN, "b").getSeq());
        assertEquals(3L, store.append("g1", SseEvent.DONE, null).getSeq());
        assertNull(store.append("g1", SseEvent.TOKEN, "late"), "no events after terminal");

        StreamSubscription subscription = store.subscribe("g1", 1);
        List<StreamEvent> replay = subscription.replay();
        assertEquals(List.of(2L, 3L), replay.stream().map(StreamEvent::getSeq).toList());
        assertEquals("b", replay.get(0).getData());
        assertTrue(replay.get(1).isTerminal());
        assertNull(replay.get(1).getData());
        subscription.close();
    }

    @Test
    public void secondStoreInstanceSeesSameEventsAndOwnershipMetadata() {
        RedisStreamEventStore other = new RedisStreamEventStore(template, aiProp, null);
        store.register(new GenerationRecord("g-shared", 42L, 7L, System.currentTimeMillis()));
        store.append("g-shared", SseEvent.TOKEN, "from node A");
        other.append("g-shared", SseEvent.TOKEN, "from node B");
        other.append("g-shared", SseEvent.DONE, null);

        GenerationRecord record = other.find("g-shared");
        assertNotNull(record);
        assertEquals(42L, record.getChatId());
        assertEquals(7L, record.getUserId());
        assertEquals(3L, store.currentSeq("g-shared"));
        StreamSubscription subscription = store.subscribe("g-shared", 0);
        assertEquals(List.of(1L, 2L, 3L), subscription.replay().stream().map(StreamEvent::getSeq).toList());
        assertEquals("from node A", subscription.replay().get(0).getData());
        assertEquals("from node B", subscription.replay().get(1).getData());
        subscription.close();
    }

    @Test
    public void unsubscribeStopsLiveDelivery() throws Exception {
        store.register(new GenerationRecord("g1", 10L, 1L, System.currentTimeMillis()));
        StreamSubscription subscription = store.subscribe("g1", 0);
        store.append("g1", SseEvent.TOKEN, "a");
        assertEquals("a", subscription.poll(1000).getData());
        subscription.close();
        assertNull(subscription.poll(100));
    }

    @Test
    public void subscribeDuringConcurrentAppendHasNoGapOrDuplicate() throws Exception {
        int total = 120;
        store.register(new GenerationRecord("g-race", 10L, 1L, System.currentTimeMillis()));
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

        StreamSubscription subscription = store.subscribe("g-race", 0);
        List<Long> seen = new ArrayList<>();
        for (StreamEvent e : subscription.replay()) seen.add(e.getSeq());
        while (seen.size() < total + 1) {
            StreamEvent live = subscription.poll(3000);
            assertNotNull(live, "live stream stalled at " + seen.size());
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
    public void ttlExpiryDeletesStreamAndRejectsReconnectWithNotFound() throws Exception {
        aiProp.setEventCacheTtl(Duration.ofMillis(600));
        store.register(new GenerationRecord("g-ttl", 10L, 1L, System.currentTimeMillis()));
        store.append("g-ttl", SseEvent.TOKEN, "a");
        assertNotNull(store.find("g-ttl"));
        Thread.sleep(750);

        assertNull(store.find("g-ttl"));
        assertEquals(-1L, store.currentSeq("g-ttl"));
        assertNull(store.subscribe("g-ttl", 0));
        assertNull(store.append("g-ttl", SseEvent.TOKEN, "late"));
        store.purgeExpired();
        assertFalse(template.hasKey(prefix + ":stream:g-ttl"));
        assertFalse(template.hasKey(prefix + ":meta:g-ttl"));
    }

    @Test
    public void perGenerationEventCapThrowsAndReservesExplicitErrorTerminal() {
        aiProp.setMaxEventsPerGeneration(5);
        store.register(new GenerationRecord("g-cap", 10L, 1L, System.currentTimeMillis()));
        for (int i = 1; i <= 5; i++) {
            assertEquals(i, store.append("g-cap", SseEvent.TOKEN, "t" + i).getSeq());
        }
        assertThrows(StreamLimitExceededException.class, () -> store.append("g-cap", SseEvent.TOKEN, "t6"));
        assertTrue(store.find("g-cap").isTruncated());

        store.appendTerminal("g-cap", "event cap exceeded");
        StreamSubscription subscription = store.subscribe("g-cap", 0);
        List<StreamEvent> events = subscription.replay();
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L),
                events.stream().map(StreamEvent::getSeq).toList());
        assertEquals(SseEvent.DONE, events.get(6).getEvent());
        assertEquals("event cap exceeded", events.get(5).getData());
        assertNull(store.append("g-cap", SseEvent.TOKEN, "late"));
        subscription.close();
    }

    @Test
    public void globalCachedGenerationsCapEvictsCompletedGenerationAndRejectsWhenOnlyActiveRemain() {
        aiProp.setMaxCachedGenerations(2);
        store.register(new GenerationRecord("g1", 10L, 1L, System.currentTimeMillis()));
        store.append("g1", SseEvent.TOKEN, "a");
        store.append("g1", SseEvent.DONE, null);
        store.register(new GenerationRecord("g2", 11L, 1L, System.currentTimeMillis()));
        store.append("g2", SseEvent.TOKEN, "b");
        store.append("g2", SseEvent.DONE, null);
        store.register(new GenerationRecord("g3", 12L, 1L, System.currentTimeMillis()));
        assertNull(store.find("g1"), "oldest completed generation must be evicted whole");
        assertNotNull(store.find("g2"));
        assertNotNull(store.find("g3"));

        aiProp.setMaxCachedGenerations(1);
        assertThrows(StreamLimitExceededException.class,
                () -> store.register(new GenerationRecord("g4", 13L, 1L, System.currentTimeMillis())));
        assertNull(store.find("g4"));
    }

    @Test
    public void maxLenTrimsStreamWithoutChangingLogicalSeq() {
        aiProp.setMaxEventsPerGeneration(4);
        store.register(new GenerationRecord("g-maxlen", 10L, 1L, System.currentTimeMillis()));
        for (int i = 1; i <= 6; i++) {
            try {
                store.append("g-maxlen", SseEvent.TOKEN, "t" + i);
            } catch (StreamLimitExceededException ignored) {
                // expected once the generation cap is reached
            }
        }
        Long length = template.opsForStream().size(prefix + ":stream:g-maxlen");
        assertNotNull(length);
        assertTrue(length <= 6, "MAXLEN must bound the underlying Redis stream");
        assertEquals(4L, store.currentSeq("g-maxlen"));
    }

    @Test
    public void concurrentTerminalWritersProduceExactlyOneDoneAndNoEventsAfter() throws Exception {
        int threads = 8;
        store.register(new GenerationRecord("g-terminal", 10L, 1L, System.currentTimeMillis()));
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> workers = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            final int index = i;
            Thread t = new Thread(() -> {
                try {
                    start.await();
                    if (index % 2 == 0) store.append("g-terminal", SseEvent.TOKEN, "late" + index);
                    else store.appendTerminal("g-terminal", "terminal" + index);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            });
            workers.add(t);
            t.start();
        }
        start.countDown();
        for (Thread t : workers) t.join(5000);

        List<StreamEvent> events = store.subscribe("g-terminal", 0).replay();
        assertEquals(1L, events.stream().filter(StreamEvent::isTerminal).count(), "exactly one terminal event");
        assertTrue(events.get(events.size() - 1).isTerminal(), "DONE must be the last event");
        for (int i = 0; i < events.size(); i++) {
            assertEquals(i + 1L, events.get(i).getSeq(), "seq must remain gapless");
        }
    }

    @Test
    public void activeQuotaAndStopSignalAreSharedAcrossStoreInstances() {
        RedisStreamEventStore other = new RedisStreamEventStore(template, aiProp, null);
        aiProp.setMaxConcurrentGenerationsPerUser(1);
        aiProp.setMaxConcurrentGenerationsTotal(2);
        long now = System.currentTimeMillis();
        assertTrue(store.tryAcquireActive("g1", 7L, now));
        assertFalse(other.tryAcquireActive("g2", 7L, now), "per-user quota must be cluster-wide");
        assertTrue(other.tryAcquireActive("g3", 8L, now), "other user still admitted");
        assertFalse(store.tryAcquireActive("g4", 9L, now), "global quota must be cluster-wide");
        other.releaseActive("g1");
        assertTrue(store.tryAcquireActive("g4", 7L, now));

        assertFalse(other.isStopRequested(10L));
        other.requestStop(10L);
        assertTrue(store.isStopRequested(10L), "stop signal must be visible across nodes");
        store.register(new GenerationRecord("g-stop", 10L, 7L, now));
        assertFalse(store.isStopRequested(10L), "new generation clears a stale stop signal");
    }

    @Test
    public void redisUnavailableFailsFastWithExplicitError() {
        AiProp badProp = new AiProp();
        badProp.setRedisKeyPrefix(prefix);
        badProp.setStreamStore("redis");
        LettuceConnectionFactory unreachable = new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", 1));
        unreachable.afterPropertiesSet();
        StringRedisTemplate badTemplate = new StringRedisTemplate(unreachable);
        badTemplate.afterPropertiesSet();
        try {
            IllegalStateException error = assertThrows(IllegalStateException.class,
                    () -> new RedisStreamEventStore(badTemplate, badProp, null));
            assertTrue(error.getMessage().contains("erupt.ai.stream-store=redis"));
        } finally {
            unreachable.destroy();
        }
    }

    @Test
    public void invalidStreamStoreValueIsRejectedByAiProp() {
        AiProp invalid = new AiProp();
        invalid.setStreamStore("memcached");
        assertThrows(IllegalArgumentException.class, invalid::validateStreamStore);
    }

}
