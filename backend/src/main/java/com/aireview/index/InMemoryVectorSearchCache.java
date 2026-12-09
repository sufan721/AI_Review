package com.aireview.index;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/** 内存向量检索缓存：单机/测试用，惰性过期，语义与 Redis 实现一致。 */
public class InMemoryVectorSearchCache implements VectorSearchCache {
    private record Entry(List<VectorHit> hits, long expireAtMillis) {
        boolean expired(long now) {
            return now >= expireAtMillis;
        }
    }

    private final ConcurrentHashMap<String, Entry> cache = new ConcurrentHashMap<>();

    @Override
    public List<VectorHit> get(VectorSearchFilter filter, float[] queryVector) {
        String key = VectorCacheKeys.key(filter, queryVector);
        Entry entry = cache.get(key);
        if (entry == null) {
            return null;
        }
        if (entry.expired(System.currentTimeMillis())) {
            cache.remove(key, entry);
            return null;
        }
        return entry.hits();
    }

    @Override
    public void put(VectorSearchFilter filter, float[] queryVector, List<VectorHit> hits, long ttlSeconds) {
        String key = VectorCacheKeys.key(filter, queryVector);
        cache.put(key, new Entry(List.copyOf(hits),
            System.currentTimeMillis() + Duration.ofSeconds(ttlSeconds).toMillis()));
    }

    @Override
    public void invalidate(ResourceType resourceType, long resourceId) {
        String prefix = VectorCacheKeys.resourcePrefix(resourceType, resourceId);
        cache.keySet().removeIf(key -> key.startsWith(prefix));
    }
}
