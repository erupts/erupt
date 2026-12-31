package xyz.erupt.upms.service;

import com.google.gson.Gson;
import jakarta.annotation.Resource;
import org.springframework.data.redis.core.BoundHashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.prop.EruptProp;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * @author YuePeng
 * date 2019-08-13.
 */
@Component
public class EruptSessionService {

    @Resource
    private EruptProp eruptProp;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private EruptLocalSession eruptLocalSession;

    private final Gson gson = GsonFactory.getGson();

    public void put(String key, String str, long timeout, TimeUnit timeUnit) {
        if (eruptProp.isRedisSession()) {
            stringRedisTemplate.opsForValue().set(key, str, timeout, timeUnit);
        } else {
            eruptLocalSession.put(key, str, timeUnit.toMillis(timeout));
        }
    }

    // of several calls for a key only the first one writes, on whichever node it arrives
    public void putIfAbsent(String key, String str, long timeout, TimeUnit timeUnit) {
        if (eruptProp.isRedisSession()) {
            stringRedisTemplate.opsForValue().setIfAbsent(key, str, timeout, timeUnit);
        } else {
            synchronized (this) {
                if (!this.exist(key)) this.put(key, str, timeout, timeUnit);
            }
        }
    }

    public Long increment(String key, long timeout, TimeUnit timeUnit) {
        if (eruptProp.isRedisSession()) {
            try {
                return stringRedisTemplate.opsForValue().increment(key, 1);
            } finally {
                stringRedisTemplate.expire(key, timeout, timeUnit);
            }
        } else {
            synchronized (this) {
                Long num = (Long) eruptLocalSession.get(key);
                if (null == num) num = 0L;
                eruptLocalSession.put(key, ++num, timeUnit.toMillis(timeout));
                return num;
            }
        }
    }

    // Every key starting with prefix. A full scan on either store, so keep it for rare
    // administrative moments (listing online users, revoking a user's sessions)
    public Set<String> keys(String prefix) {
        if (eruptProp.isRedisSession()) {
            Set<String> keys = stringRedisTemplate.keys(prefix + "*");
            return null == keys ? Collections.emptySet() : keys;
        } else {
            return eruptLocalSession.keySet().stream().filter(it -> it.startsWith(prefix)).collect(Collectors.toSet());
        }
    }

    public boolean exist(String key) {
        if (eruptProp.isRedisSession()) {
            return stringRedisTemplate.hasKey(key);
        } else {
            return null != eruptLocalSession.get(key);
        }
    }

    public void remove(String key) {
        if (eruptProp.isRedisSession()) {
            stringRedisTemplate.delete(key);
        } else {
            eruptLocalSession.delete(key);
        }
    }

    public void expire(String key, long timeout, TimeUnit unit) {
        if (eruptProp.isRedisSession()) {
            stringRedisTemplate.expire(key, timeout, unit);
        } else {
            eruptLocalSession.expire(key, unit.toMillis(timeout));
        }
    }

    // Milliseconds left before the key expires; null when it is gone, negative when it never expires
    public Long getExpire(String key) {
        if (eruptProp.isRedisSession()) {
            Long left = stringRedisTemplate.getExpire(key, TimeUnit.MILLISECONDS);
            return null == left || left == -2 ? null : left;
        } else {
            return eruptLocalSession.getExpire(key);
        }
    }

    public Object get(String key) {
        if (eruptProp.isRedisSession()) {
            return stringRedisTemplate.opsForValue().get(key);
        } else {
            return eruptLocalSession.get(key);
        }
    }

    // null when the key is gone, from either store
    public <T> T get(String key, Type type) {
        Object value = this.get(key);
        return null == value ? null : gson.fromJson(value.toString(), type);
    }

    public void putMap(String key, Map<String, Object> map, long expire, TimeUnit timeUnit) {
        if (eruptProp.isRedisSession()) {
            BoundHashOperations<?, String, Object> boundHashOperations = stringRedisTemplate.boundHashOps(key);
            map.replaceAll((k, v) -> gson.toJson(v));
            boundHashOperations.putAll(map);
            boundHashOperations.expire(expire, timeUnit);
        } else {
            eruptLocalSession.put(key, map, timeUnit.toMillis(expire));
        }
    }

    //Get all keys of the map
    public List<String> getMapKeys(String key) {
        if (eruptProp.isRedisSession()) {
            Set<Object> set = stringRedisTemplate.opsForHash().keys(key);
            return set.stream().map(Object::toString).collect(Collectors.toList());
        } else {
            Map<String, Object> map = (Map<String, Object>) eruptLocalSession.get(key);
            if (null == map) {
                return null;
            }
            return new ArrayList<>(map.keySet());
        }
    }

    @SuppressWarnings("unchecked")
    public <T> T getMapValue(String key, String mapKey, Class<T> type) {
        if (eruptProp.isRedisSession()) {
            Object obj = stringRedisTemplate.boundHashOps(key).get(mapKey);
            if (null == obj) {
                return null;
            }
            return gson.fromJson(obj.toString(), type);
        } else {
            Map<String, T> map = (Map<String, T>) eruptLocalSession.get(key);
            if (null == map) {
                return null;
            }
            return map.get(mapKey);
        }
    }

}
