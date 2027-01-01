package xyz.erupt.core.cache;

import lombok.Getter;
import lombok.Setter;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * LRU Cache
 *
 * @author mxd
 */
public class EruptCacheLRU<V> extends LinkedHashMap<String, EruptCacheLRU.ExpireNode<V>> implements EruptCache<V> {

    private final int capacity;

    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    public EruptCacheLRU(int capacity) {
        super((int) Math.ceil(capacity / 0.75) + 1, 0.75f, true);
        this.capacity = capacity;
    }

    /**
     * @param ttl Unit: Millisecond
     */
    @Override
    public V put(String key, V v, long ttl) {
        long expireTime = ttl > 0 ? (System.currentTimeMillis() + ttl) : Long.MAX_VALUE;
        lock.writeLock().lock();
        try {
            this.put(key, new ExpireNode<>(expireTime, v));
            return v;
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override
    public V get(String key) {
        ExpireNode<V> expireNode = this.node(key);
        if (expireNode == null) return null;
        if (expireNode.expire < System.currentTimeMillis()) {
            try {
                lock.writeLock().lock();
                super.remove(key);
            } finally {
                lock.writeLock().unlock();
            }
            return null;
        } else {
            expireNode.setExpire(expireNode.getExpire() + 100);
        }
        return expireNode.value;
    }

    @Override
    public void expire(String key, long ttl) {
        ExpireNode<V> node = this.node(key);
        if (null != node) node.setExpire(System.currentTimeMillis() + ttl);
    }

    @Override
    public Long getExpire(String key) {
        ExpireNode<V> node = this.node(key);
        return null == node ? null : node.expire - System.currentTimeMillis();
    }

    // accessOrder=true makes LinkedHashMap.get reorder the list, so it needs the write lock
    private ExpireNode<V> node(String key) {
        lock.writeLock().lock();
        try {
            return super.get(key);
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override
    public void delete(String key) {
        try {
            lock.writeLock().lock();
            super.remove(key);
        } finally {
            lock.writeLock().unlock();
        }
    }

    // A copy: the keys themselves cannot be walked while another thread reads or writes
    @Override
    public Set<String> keySet() {
        lock.readLock().lock();
        try {
            return new LinkedHashSet<>(super.keySet());
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    protected boolean removeEldestEntry(Map.Entry<String, ExpireNode<V>> eldest) {
        if (this.size() > capacity) this.clean();
        return this.size() > this.capacity;
    }

    @Override
    public ExpireNode<V> remove(Object key) {
        throw new UnsupportedOperationException();
    }

    /**
     * Remove the expired data
     */
    protected void clean() {
        try {
            lock.writeLock().lock();
            Iterator<Map.Entry<String, ExpireNode<V>>> iterator = super.entrySet().iterator();
            long now = System.currentTimeMillis();
            while (iterator.hasNext()) {
                Map.Entry<String, ExpireNode<V>> next = iterator.next();
                if (next.getValue().expire < now) iterator.remove();
            }
        } finally {
            lock.writeLock().unlock();
        }
    }


    /**
     * Expiry time point
     */
    @Getter
    @Setter
    public static class ExpireNode<V> {
        private long expire;

        private V value;

        ExpireNode(long expire, V value) {
            this.expire = expire;
            this.value = value;
        }
    }

}
