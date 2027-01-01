package xyz.erupt.ai.resume;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.lang.Nullable;
import org.springframework.scheduling.annotation.Scheduled;
import xyz.erupt.ai.config.AiProp;
import xyz.erupt.ai.constants.SseEvent;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Redis Streams backed event cache for multi-node resumable SSE streams.
 *
 * <p>Each generation owns a metadata hash and a Redis Stream whose entry IDs are
 * {@code seq-0} (1-0, 2-0, ...). All writes go through Lua scripts so seq assignment,
 * terminal uniqueness, hard caps and active-generation quotas are atomic across nodes:
 * replay ({@code XRANGE}) and live consumption ({@code XREAD}) therefore never gap or
 * overlap. Expired generations are deleted with their TTL-aligned keys so {@code /resume}
 * returns 404 after {@code eventCacheTtl} on any node.
 *
 * <p>Only buffered error/DONE terminals bypass caps, preserving the explicit terminal
 * semantics of PR1. Applications must opt in with {@code erupt.ai.stream-store=redis}
 * and provide a reachable Redis; startup fails fast if Redis is unavailable.
 *
 * <p><b>Redis Cluster</b>: every key carries the same {@code {resume}} hash tag so all
 * Lua scripts (including eviction candidate pairs and global index/stats/active keys)
 * stay within one hash slot. Global keys therefore form a single-slot hotspot; this
 * backend is intended for a single Redis shard / bounded multi-instance deployments,
 * not for horizontal scaling of the cache across many Cluster shards.
 */
public class RedisStreamEventStore implements StreamEventStore {

    private static final Logger log = LoggerFactory.getLogger(RedisStreamEventStore.class);

    /** Shared hash tag for every key so multi-key Lua scripts are Cluster-safe (single slot). */
    static final String HASH_TAG = "resume";

    // Fixed per-event overhead for seq, event name, timestamp and JSON framing
    private static final long EVENT_OVERHEAD_BYTES = 128L;

    private static final int MAX_PURGE_BATCH = 64;

    private static final int EVICT_CANDIDATES = 16;

    private static final String REGISTER_LUA = """
            -- KEYS[1]=index, KEYS[2]=stats, KEYS[3]=meta, KEYS[4]=stream, KEYS[5]=stopKey,
            -- KEYS[6..]=eviction candidate (meta, stream) pairs
            -- ARGV[1]=generationId, ARGV[2]=chatId, ARGV[3]=userId, ARGV[4]=createdAtMillis,
            -- ARGV[5]=ttlMillis, ARGV[6]=maxCachedGenerations, ARGV[7]=maxCachedEvents,
            -- ARGV[8]=maxCachedBytes, ARGV[9..]=eviction candidate generationIds
            local maxGens = tonumber(ARGV[6])
            local maxEvents = tonumber(ARGV[7])
            local maxBytes = tonumber(ARGV[8])
            local totalEvents = tonumber(redis.call('HGET', KEYS[2], 'events') or '0')
            local totalBytes = tonumber(redis.call('HGET', KEYS[2], 'bytes') or '0')
            local count = redis.call('ZCARD', KEYS[1])
            local function overLimits()
              return (maxGens > 0 and count >= maxGens)
                or (maxEvents > 0 and totalEvents + 1 > maxEvents)
                or (maxBytes > 0 and totalBytes >= maxBytes)
            end
            if overLimits() then
              for i = 1, #ARGV - 8 do
                if not overLimits() then break end
                local candId = ARGV[8 + i]
                local cm = KEYS[5 + (i - 1) * 2 + 1]
                local cs = KEYS[5 + (i - 1) * 2 + 2]
                if redis.call('HGET', cm, 'terminal') == '1' then
                  local cSeq = tonumber(redis.call('HGET', cm, 'seq') or '0')
                  local cBytes = tonumber(redis.call('HGET', cm, 'bytes') or '0')
                  redis.call('DEL', cm, cs)
                  redis.call('ZREM', KEYS[1], candId)
                  totalEvents = totalEvents - cSeq
                  totalBytes = totalBytes - cBytes
                  count = count - 1
                  redis.call('HSET', KEYS[2], 'events', totalEvents, 'bytes', totalBytes)
                end
              end
            end
            if overLimits() then
              return {'LIMIT', 'Redis event cache is full'}
            end
            if redis.call('HSETNX', KEYS[3], 'generationId', ARGV[1]) == 0 then
              return {'EXISTS'}
            end
            redis.call('HMSET', KEYS[3],
              'chatId', ARGV[2], 'userId', ARGV[3], 'createdAtMillis', ARGV[4],
              'seq', '0', 'bytes', '0', 'terminal', '0', 'truncated', '0')
            redis.call('ZADD', KEYS[1], ARGV[4], ARGV[1])
            redis.call('DEL', KEYS[5])
            redis.call('PEXPIRE', KEYS[3], ARGV[5])
            redis.call('PEXPIRE', KEYS[4], ARGV[5])
            return {'OK'}
            """;

    private static final String APPEND_LUA = """
            -- KEYS[1]=meta, KEYS[2]=stream, KEYS[3]=index, KEYS[4]=stats
            -- ARGV[1]=ttlMillis, ARGV[2]=event, ARGV[3]=data, ARGV[4]=hasData,
            -- ARGV[5]=timestampMillis, ARGV[6]=estimatedBytes, ARGV[7]=maxEventsPerGeneration,
            -- ARGV[8]=maxEventBytesPerGeneration, ARGV[9]=maxCachedEvents, ARGV[10]=maxCachedBytes,
            -- ARGV[11]=maxLen, ARGV[12]=generationId, ARGV[13]=bypassCaps
            local seqStr = redis.call('HGET', KEYS[1], 'seq')
            if not seqStr then
              redis.call('ZREM', KEYS[3], ARGV[12])
              return {'EXPIRED'}
            end
            if redis.call('HGET', KEYS[1], 'terminal') == '1' then
              return {'TERMINAL'}
            end
            local seq = tonumber(seqStr) + 1
            local bytes = tonumber(ARGV[6])
            local bypass = ARGV[13] == '1'
            if not bypass and ARGV[2] ~= 'DONE' then
              local maxPerGen = tonumber(ARGV[7])
              local maxBytesPerGen = tonumber(ARGV[8])
              if maxPerGen > 0 and seq > maxPerGen then
                redis.call('HSET', KEYS[1], 'truncated', '1')
                return {'LIMIT', 'maxEventsPerGeneration exceeded (' .. maxPerGen .. ')'}
              end
              local usedBytes = tonumber(redis.call('HGET', KEYS[1], 'bytes') or '0')
              if maxBytesPerGen > 0 and usedBytes + bytes > maxBytesPerGen then
                redis.call('HSET', KEYS[1], 'truncated', '1')
                return {'LIMIT', 'maxEventBytesPerGeneration exceeded (' .. maxBytesPerGen .. ')'}
              end
              local maxCachedEvents = tonumber(ARGV[9])
              local maxCachedBytes = tonumber(ARGV[10])
              if maxCachedEvents > 0 and tonumber(redis.call('HGET', KEYS[4], 'events') or '0') + 1 > maxCachedEvents then
                redis.call('HSET', KEYS[1], 'truncated', '1')
                return {'LIMIT', 'global Redis event cache limit exceeded'}
              end
              if maxCachedBytes > 0 and tonumber(redis.call('HGET', KEYS[4], 'bytes') or '0') + bytes > maxCachedBytes then
                redis.call('HSET', KEYS[1], 'truncated', '1')
                return {'LIMIT', 'global Redis event cache limit exceeded'}
              end
            end
            local id = seq .. '-0'
            if tonumber(ARGV[11]) > 0 then
              redis.call('XADD', KEYS[2], 'MAXLEN', '~', ARGV[11], id,
                'seq', seq, 'event', ARGV[2], 'hasData', ARGV[4], 'data', ARGV[3], 'ts', ARGV[5])
            else
              redis.call('XADD', KEYS[2], id,
                'seq', seq, 'event', ARGV[2], 'hasData', ARGV[4], 'data', ARGV[3], 'ts', ARGV[5])
            end
            redis.call('HINCRBY', KEYS[1], 'seq', 1)
            redis.call('HINCRBY', KEYS[1], 'bytes', bytes)
            redis.call('HINCRBY', KEYS[4], 'events', 1)
            redis.call('HINCRBY', KEYS[4], 'bytes', bytes)
            if ARGV[2] == 'DONE' then
              redis.call('HSET', KEYS[1], 'terminal', '1')
            end
            redis.call('PEXPIRE', KEYS[1], ARGV[1])
            redis.call('PEXPIRE', KEYS[2], ARGV[1])
            return {'OK', seq}
            """;

    private static final String SNAPSHOT_LUA = """
            -- KEYS[1]=meta, KEYS[2]=stream; ARGV[1]=lastSeq
            -- Returns {'EXPIRED'} when meta is gone, {'GAP'} when MAXLEN/XTRIM trimmed
            -- events that the client has not consumed, or {'OK', seq, items}.
            -- Both EXPIRED and GAP map to subscribe()==null -> /resume 404 so the client
            -- resets its cursor instead of silently skipping a trimmed range.
            if redis.call('EXISTS', KEYS[1]) == 0 then
              return {'EXPIRED'}
            end
            local seq = tonumber(redis.call('HGET', KEYS[1], 'seq') or '0')
            local lastSeq = tonumber(ARGV[1])
            local items = redis.call('XRANGE', KEYS[2], '(' .. ARGV[1] .. '-0', '+', 'COUNT', '100000')
            if #items > 0 then
              local firstFields = items[1][2]
              local firstSeq = nil
              for i = 1, #firstFields, 2 do
                if firstFields[i] == 'seq' then
                  firstSeq = tonumber(firstFields[i + 1])
                  break
                end
              end
              if firstSeq == nil or firstSeq > lastSeq + 1 then
                return {'GAP'}
              end
            elseif seq > lastSeq then
              -- All remaining entries (possibly including DONE) were trimmed; live XREAD
              -- can only deliver seq > seq, so waiting for live would silently skip them.
              return {'GAP'}
            end
            return {'OK', tostring(seq), items}
            """;

    private static final String DELETE_LUA = """
            -- KEYS[1]=meta, KEYS[2]=stream, KEYS[3]=index, KEYS[4]=stats, KEYS[5]=activeZset
            local seq = tonumber(redis.call('HGET', KEYS[1], 'seq') or '0')
            local bytes = tonumber(redis.call('HGET', KEYS[1], 'bytes') or '0')
            if seq > 0 then
              redis.call('HINCRBY', KEYS[4], 'events', -seq)
              redis.call('HINCRBY', KEYS[4], 'bytes', -bytes)
            end
            redis.call('DEL', KEYS[1], KEYS[2])
            redis.call('ZREM', KEYS[3], ARGV[1])
            redis.call('ZREM', KEYS[5], ARGV[1])
            return 1
            """;

    private static final String PURGE_ONE_LUA = """
            -- KEYS[1]=meta, KEYS[2]=stream, KEYS[3]=index, KEYS[4]=stats
            local seq = tonumber(redis.call('HGET', KEYS[1], 'seq') or '0')
            local bytes = tonumber(redis.call('HGET', KEYS[1], 'bytes') or '0')
            if seq > 0 then
              redis.call('HINCRBY', KEYS[4], 'events', -seq)
              redis.call('HINCRBY', KEYS[4], 'bytes', -bytes)
            end
            redis.call('DEL', KEYS[1], KEYS[2])
            redis.call('ZREM', KEYS[3], ARGV[1])
            return 1
            """;

    private static final String ACQUIRE_ACTIVE_LUA = """
            -- KEYS[1]=activeZset, KEYS[2]=activeOwnerHash
            -- ARGV[1]=generationId, ARGV[2]=userId, ARGV[3]=expireAtMillis,
            -- ARGV[4]=maxTotal, ARGV[5]=maxPerUser, ARGV[6]=nowMillis, ARGV[7]=leaseTtlMillis
            local now = tonumber(ARGV[6])
            redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now)
            local owners = redis.call('HGETALL', KEYS[2])
            for i = 1, #owners, 2 do
              if not redis.call('ZSCORE', KEYS[1], owners[i]) then
                redis.call('HDEL', KEYS[2], owners[i])
              end
            end
            local maxTotal = tonumber(ARGV[4])
            local maxPerUser = tonumber(ARGV[5])
            if maxTotal > 0 and redis.call('ZCARD', KEYS[1]) >= maxTotal then
              return 0
            end
            if maxPerUser > 0 then
              local userCount = 0
              local currentOwners = redis.call('HGETALL', KEYS[2])
              for i = 1, #currentOwners, 2 do
                if currentOwners[i + 1] == ARGV[2] then userCount = userCount + 1 end
              end
              if userCount >= maxPerUser then return 0 end
            end
            redis.call('ZADD', KEYS[1], ARGV[3], ARGV[1])
            redis.call('HSET', KEYS[2], ARGV[1], ARGV[2])
            local ttl = tonumber(ARGV[7]) + 60000
            redis.call('PEXPIRE', KEYS[1], ttl)
            redis.call('PEXPIRE', KEYS[2], ttl)
            return 1
            """;

    private static final String RELEASE_ACTIVE_LUA = """
            -- KEYS[1]=activeZset, KEYS[2]=activeOwnerHash; ARGV[1]=generationId
            redis.call('ZREM', KEYS[1], ARGV[1])
            redis.call('HDEL', KEYS[2], ARGV[1])
            return 1
            """;

    private static final RedisScript<List> REGISTER_SCRIPT = script(REGISTER_LUA, List.class);
    private static final RedisScript<List> APPEND_SCRIPT = script(APPEND_LUA, List.class);
    private static final RedisScript<List> SNAPSHOT_SCRIPT = script(SNAPSHOT_LUA, List.class);
    private static final RedisScript<Long> DELETE_SCRIPT = script(DELETE_LUA, Long.class);
    private static final RedisScript<Long> PURGE_ONE_SCRIPT = script(PURGE_ONE_LUA, Long.class);
    private static final RedisScript<Long> ACQUIRE_ACTIVE_SCRIPT = script(ACQUIRE_ACTIVE_LUA, Long.class);
    private static final RedisScript<Long> RELEASE_ACTIVE_SCRIPT = script(RELEASE_ACTIVE_LUA, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final AiProp aiProp;
    private final Clock clock;
    private final String prefix;

    public RedisStreamEventStore(StringRedisTemplate redisTemplate, AiProp aiProp, @Nullable Clock clock) {
        this.redisTemplate = redisTemplate;
        this.aiProp = aiProp;
        this.clock = null == clock ? Clock.systemUTC() : clock;
        String configuredPrefix = aiProp.getRedisKeyPrefix();
        String base = (null == configuredPrefix || configuredPrefix.isBlank())
                ? "erupt:ai:resume" : configuredPrefix.trim();
        // Redis Cluster hashes the first {...} in a key. Strip any braces from the user
        // prefix so the shared {resume} tag is the only hash tag across all keys.
        this.prefix = sanitizeKeyPrefix(base) + ":{" + HASH_TAG + "}:";
        verifyRedisAvailable();
    }

    private static String sanitizeKeyPrefix(String prefix) {
        String cleaned = prefix.replace("{", "").replace("}", "").trim();
        return cleaned.isEmpty() ? "erupt:ai:resume" : cleaned;
    }

    /** Package-private for tests: the prefix shared by every key in this store. */
    String keyPrefix() {
        return prefix;
    }

    /** Redis Cluster hash-tag rule: substring between the first '{' and the next '}'. */
    static String hashTag(String key) {
        int start = key.indexOf('{');
        if (start < 0) return null;
        int end = key.indexOf('}', start + 1);
        if (end < 0 || end == start + 1) return null;
        return key.substring(start + 1, end);
    }

    /** Fail fast instead of silently falling back to a single-node cache. */
    private void verifyRedisAvailable() {
        try (RedisConnection connection = redisTemplate.getConnectionFactory().getConnection()) {
            String pong = connection.ping();
            if (!"PONG".equalsIgnoreCase(pong)) {
                throw new IllegalStateException("Redis PING returned " + pong
                        + "; erupt.ai.stream-store=redis requires a reachable Redis");
            }
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(
                    "erupt.ai.stream-store=redis requires a reachable Redis (spring.data.redis.*): "
                            + e.getMessage(), e);
        }
    }

    @Override
    public void register(GenerationRecord record) {
        String generationId = record.getGenerationId();
        long now = clock.millis();
        long ttl = cacheTtlMillis();
        List<String> candidates = oldestCandidateIds();
        List<String> keys = new ArrayList<>(Arrays.asList(indexKey(), statsKey(),
                metaKey(generationId), streamKey(generationId), stopKey(record.getChatId())));
        List<Object> args = new ArrayList<>(Arrays.asList(generationId,
                String.valueOf(record.getChatId()), String.valueOf(record.getUserId()),
                String.valueOf(now), String.valueOf(ttl),
                String.valueOf(aiProp.getMaxCachedGenerations()),
                String.valueOf(aiProp.getMaxCachedEvents()),
                String.valueOf(aiProp.getMaxCachedBytes())));
        for (String id : candidates) {
            keys.add(metaKey(id));
            keys.add(streamKey(id));
            args.add(id);
        }
        List<?> response = redisTemplate.execute(REGISTER_SCRIPT, keys, args.toArray());
        String status = response == null || response.isEmpty() ? "UNKNOWN" : String.valueOf(response.get(0));
        if ("LIMIT".equals(status)) {
            throw new StreamLimitExceededException(String.valueOf(response.get(1)));
        }
        if (!"OK".equals(status)) {
            throw new IllegalStateException("Failed to register generation " + generationId + ": " + status);
        }
    }

    @Override
    public GenerationRecord find(String generationId) {
        Map<String, String> meta = redisTemplate.opsForHash().entries(metaKey(generationId))
                .entrySet().stream()
                .collect(java.util.stream.Collectors.toMap(e -> String.valueOf(e.getKey()),
                        e -> String.valueOf(e.getValue())));
        if (meta.isEmpty()) return null;
        GenerationRecord record = new GenerationRecord(generationId,
                Long.parseLong(meta.get("chatId")),
                Long.parseLong(meta.get("userId")),
                Long.parseLong(meta.getOrDefault("createdAtMillis", "0")));
        record.setTruncated("1".equals(meta.get("truncated")));
        return record;
    }

    @Override
    public long currentSeq(String generationId) {
        Object seq = redisTemplate.opsForHash().get(metaKey(generationId), "seq");
        return null == seq ? -1L : Long.parseLong(String.valueOf(seq));
    }

    @Override
    public StreamEvent append(String generationId, SseEvent event, String data) {
        return appendInternal(generationId, event, data, false);
    }

    @Override
    public void appendTerminal(String generationId, String errorText) {
        if (null != errorText && !errorText.isEmpty()) {
            appendInternal(generationId, SseEvent.TOKEN, errorText, true);
        }
        appendInternal(generationId, SseEvent.DONE, null, true);
    }

    private StreamEvent appendInternal(String generationId, SseEvent event, String data, boolean bypassCaps) {
        long bytes = estimatedBytes(data);
        List<?> response = redisTemplate.execute(APPEND_SCRIPT,
                List.of(metaKey(generationId), streamKey(generationId), indexKey(), statsKey()),
                String.valueOf(cacheTtlMillis()), event.name(), null == data ? "" : data,
                null == data ? "0" : "1", String.valueOf(clock.millis()), String.valueOf(bytes),
                String.valueOf(aiProp.getMaxEventsPerGeneration()),
                String.valueOf(aiProp.getMaxEventBytesPerGeneration()),
                String.valueOf(aiProp.getMaxCachedEvents()),
                String.valueOf(aiProp.getMaxCachedBytes()),
                String.valueOf(streamMaxLen()), generationId, bypassCaps ? "1" : "0");
        if (null == response || response.isEmpty()) return null;
        String status = String.valueOf(response.get(0));
        if ("LIMIT".equals(status)) throw new StreamLimitExceededException(String.valueOf(response.get(1)));
        if (!"OK".equals(status)) return null;
        return new StreamEvent(generationId, Long.parseLong(String.valueOf(response.get(1))),
                event, data, clock.millis());
    }

    /**
     * Returns {@code null} both when the generation expired and when MAXLEN/XTRIM trimmed
     * events that {@code lastSeq} has not consumed (GAP). {@link ResumableChatService}
     * maps {@code null} to HTTP 404, so clients reset their cursor rather than silently
     * skipping a trimmed middle/all range.
     */
    @Override
    public StreamSubscription subscribe(String generationId, long lastSeq) {
        List<?> response = redisTemplate.execute(SNAPSHOT_SCRIPT,
                List.of(metaKey(generationId), streamKey(generationId)), String.valueOf(lastSeq));
        if (null == response || response.isEmpty()
                || "EXPIRED".equals(String.valueOf(response.get(0)))
                || "GAP".equals(String.valueOf(response.get(0)))) {
            return null;
        }
        long snapshotSeq = Long.parseLong(String.valueOf(response.get(1)));
        List<StreamEvent> replay = parseEntries(generationId, response.size() > 2 ? response.get(2) : null);
        long cursor = replay.isEmpty() ? lastSeq : replay.get(replay.size() - 1).getSeq();
        int capacity = aiProp.getMaxBufferedEventsPerSubscriber();
        return new RedisSubscription(generationId,
                capacity > 0 ? new LinkedBlockingQueue<>(capacity) : new LinkedBlockingQueue<>(),
                replay, cursor);
    }

    @Override
    public void delete(String generationId) {
        redisTemplate.execute(DELETE_SCRIPT, List.of(metaKey(generationId), streamKey(generationId),
                indexKey(), statsKey(), activeKey()), generationId);
        releaseActive(generationId);
    }

    @Override
    @Scheduled(fixedDelay = 60_000)
    public void purgeExpired() {
        long now = System.currentTimeMillis();
        long ttl = cacheTtlMillis();
        double cutoff = now - ttl;
        // ZSET score is createdAtMillis, so expired generations are exactly those below the cutoff.
        java.util.Set<String> expired = redisTemplate.opsForZSet().rangeByScore(indexKey(),
                Double.NEGATIVE_INFINITY, cutoff, 0, MAX_PURGE_BATCH);
        if (null != expired) {
            for (String id : expired) {
                redisTemplate.execute(PURGE_ONE_SCRIPT, List.of(metaKey(id), streamKey(id),
                        indexKey(), statsKey()), id);
            }
        }
        redisTemplate.opsForZSet().removeRangeByScore(activeKey(), Double.NEGATIVE_INFINITY, now);
    }

    @Override
    public boolean tryAcquireActive(String generationId, Long userId, long startedAtMillis) {
        int maxTotal = aiProp.getMaxConcurrentGenerationsTotal();
        int maxPerUser = aiProp.getMaxConcurrentGenerationsPerUser();
        if (maxTotal <= 0 && maxPerUser <= 0) return true;
        long lease = Math.max(aiProp.getMaxGenerationDuration().toMillis(), 60_000L) + 60_000L;
        long now = System.currentTimeMillis();
        Long admitted = redisTemplate.execute(ACQUIRE_ACTIVE_SCRIPT,
                List.of(activeKey(), activeOwnerKey()),
                generationId, String.valueOf(userId), String.valueOf(now + lease),
                String.valueOf(maxTotal), String.valueOf(maxPerUser),
                String.valueOf(now), String.valueOf(lease));
        return Long.valueOf(1L).equals(admitted);
    }

    @Override
    public void releaseActive(String generationId) {
        redisTemplate.execute(RELEASE_ACTIVE_SCRIPT, List.of(activeKey(), activeOwnerKey()), generationId);
    }

    @Override
    public void requestStop(Long chatId) {
        long ttl = Math.max(aiProp.getMaxGenerationDuration().toMillis(), 60_000L);
        redisTemplate.opsForValue().set(stopKey(chatId), "1", Duration.ofMillis(ttl));
    }

    @Override
    public boolean isStopRequested(Long chatId) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(stopKey(chatId)));
    }

    private List<String> oldestCandidateIds() {
        java.util.Set<String> ids = redisTemplate.opsForZSet().range(indexKey(), 0, EVICT_CANDIDATES - 1);
        return null == ids ? List.of() : new ArrayList<>(ids);
    }

    private long cacheTtlMillis() {
        return Math.max(1L, aiProp.getEventCacheTtl().toMillis());
    }

    /** Approximate MAXLEN cap: retains the normal per-generation cap plus two terminal slots. */
    private long streamMaxLen() {
        int maxEvents = aiProp.getMaxEventsPerGeneration();
        return maxEvents > 0 ? (long) maxEvents + 2L : 0L;
    }

    private static long estimatedBytes(String data) {
        return EVENT_OVERHEAD_BYTES + (null == data ? 0L : data.getBytes(StandardCharsets.UTF_8).length);
    }

    // prefix ends with ":{resume}:" so every key below hashes to the same Cluster slot.
    private String metaKey(String id) {
        return prefix + "meta:" + id;
    }

    private String streamKey(String id) {
        return prefix + "stream:" + id;
    }

    private String stopKey(Long chatId) {
        return prefix + "stop:" + chatId;
    }

    private String indexKey() {
        return prefix + "index";
    }

    private String statsKey() {
        return prefix + "stats";
    }

    private String activeKey() {
        return prefix + "active";
    }

    private String activeOwnerKey() {
        return prefix + "active:owners";
    }

    @SuppressWarnings("unchecked")
    private static List<StreamEvent> parseEntries(String generationId, Object raw) {
        List<StreamEvent> result = new ArrayList<>();
        if (!(raw instanceof List<?> entries)) return result;
        for (Object entry : entries) {
            if (!(entry instanceof List<?> tuple) || tuple.size() < 2 || !(tuple.get(1) instanceof List<?> fields)) {
                continue;
            }
            String seq = null;
            String event = null;
            String data = null;
            String hasData = "0";
            String ts = "0";
            for (int i = 0; i + 1 < fields.size(); i += 2) {
                String key = String.valueOf(fields.get(i));
                String value = String.valueOf(fields.get(i + 1));
                switch (key) {
                    case "seq" -> seq = value;
                    case "event" -> event = value;
                    case "data" -> data = value;
                    case "hasData" -> hasData = value;
                    case "ts" -> ts = value;
                    default -> {
                    }
                }
            }
            if (null != seq && null != event) {
                result.add(new StreamEvent(generationId, Long.parseLong(seq), SseEvent.valueOf(event),
                        "1".equals(hasData) ? data : null, Long.parseLong(ts)));
            }
        }
        return result;
    }

    private static <T> RedisScript<T> script(String source, Class<T> resultType) {
        DefaultRedisScript<T> script = new DefaultRedisScript<>();
        script.setScriptText(source);
        script.setResultType(resultType);
        return script;
    }

    /** Bridges Redis XREAD live events to the same polling contract as the in-memory store. */
    private final class RedisSubscription implements StreamSubscription {
        private final String generationId;
        private final LinkedBlockingQueue<StreamEvent> queue;
        private final List<StreamEvent> replay;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private volatile long cursor;
        private volatile Thread reader;

        RedisSubscription(String generationId, LinkedBlockingQueue<StreamEvent> queue,
                          List<StreamEvent> replay, long cursor) {
            this.generationId = generationId;
            this.queue = queue;
            this.replay = replay;
            this.cursor = cursor;
            startReader();
        }

        private void startReader() {
            Thread thread = new Thread(this::readLoop, "erupt-ai-redis-stream-reader");
            thread.setDaemon(true);
            this.reader = thread;
            thread.start();
        }

        private void readLoop() {
            StreamOperations<String, String, String> streamOps = redisTemplate.opsForStream();
            try {
                while (!closed.get()) {
                    if (Boolean.FALSE.equals(redisTemplate.hasKey(metaKey(generationId)))) {
                        close();
                        return;
                    }
                    List<MapRecord<String, String, String>> records = streamOps.read(
                            StreamReadOptions.empty().count(Math.min(64L, Math.max(1L, queue.remainingCapacity())))
                                    .block(Duration.ofMillis(300)),
                            // XREAD is exclusive by definition: '(' is only valid for XRANGE.
                            StreamOffset.create(streamKey(generationId), ReadOffset.from(cursor + "-0")));
                    if (null == records || records.isEmpty()) continue;
                    for (MapRecord<String, String, String> record : records) {
                        Map<String, String> value = record.getValue();
                        String seq = value.get("seq");
                        String event = value.get("event");
                        if (null == seq || null == event) continue;
                        long parsedSeq = Long.parseLong(seq);
                        if (parsedSeq > cursor + 1) {
                            log.warn("Redis SSE reader detected a seq gap for generation {} ({} -> {}); forcing reconnect",
                                    generationId, cursor, parsedSeq);
                            close();
                            return;
                        }
                        cursor = Math.max(cursor, parsedSeq);
                        StreamEvent streamEvent = new StreamEvent(generationId, parsedSeq,
                                SseEvent.valueOf(event), "1".equals(value.get("hasData")) ? value.get("data") : null,
                                Long.parseLong(value.getOrDefault("ts", "0")));
                        if (!queue.offer(streamEvent)) {
                            log.warn("Redis SSE subscriber queue overflow for generation {}; forcing reconnect",
                                    generationId);
                            close();
                            return;
                        }
                        if (streamEvent.isTerminal()) {
                            return;
                        }
                    }
                }
            } catch (Exception e) {
                if (!closed.get()) {
                    log.debug("Redis SSE reader ended for generation {}: {}", generationId, e.getMessage());
                    close();
                }
            }
        }

        @Override
        public List<StreamEvent> replay() {
            return replay;
        }

        @Override
        public StreamEvent poll(long timeoutMillis) throws InterruptedException {
            if (closed.get() && queue.isEmpty()) return null;
            return queue.poll(timeoutMillis, TimeUnit.MILLISECONDS);
        }

        @Override
        public boolean isClosed() {
            return closed.get();
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                Thread r = reader;
                if (null != r && r != Thread.currentThread()) r.interrupt();
            }
        }
    }

}
