package com.aireview.index;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 向量检索缓存装饰器：检索（出库）优先读 Redis 缓存，未命中回源底层 Milvus 并回填；
 * 索引写入/删除（入库）仍直写 Milvus，并顺带按资料失效缓存。
 *
 * <p>以此把「写走 Milvus、读走 Redis」收口在同一层，业务 Service 无需感知缓存。
 * 缓存层异常已在实现内降级，本类只负责 TTL 抖动与回源编排。
 */
public class CachedVectorStore implements VectorStore {
    private static final Logger log = LoggerFactory.getLogger(CachedVectorStore.class);

    private final VectorStore delegate;
    private final VectorSearchCache cache;
    private final long cacheTtlSeconds;
    private final int jitterSeconds;

    public CachedVectorStore(VectorStore delegate, VectorSearchCache cache,
        long cacheTtlSeconds, int jitterSeconds) {
        this.delegate = delegate;
        this.cache = cache;
        this.cacheTtlSeconds = cacheTtlSeconds;
        this.jitterSeconds = jitterSeconds;
    }

    @Override
    public List<VectorHit> search(VectorSearchFilter filter, float[] queryVector) {
        List<VectorHit> cached = cache.get(filter, queryVector);
        if (cached != null) {
            log.debug("向量检索缓存命中 type={} id={} version={} hits={}",
                filter.resourceType(), filter.resourceId(), filter.contentVersion(), cached.size());
            return cached;
        }
        List<VectorHit> fresh = delegate.search(filter, queryVector);
        cache.put(filter, queryVector, fresh, ttlWithJitter());
        return fresh;
    }

    @Override
    public void replace(ResourceType resourceType, long resourceId, List<VectorRecord> records) {
        delegate.replace(resourceType, resourceId, records);
        cache.invalidate(resourceType, resourceId);
    }

    @Override
    public void delete(ResourceType resourceType, long resourceId) {
        delegate.delete(resourceType, resourceId);
        cache.invalidate(resourceType, resourceId);
    }

    /** TTL 叠加随机抖动，避免同一批资料缓存同时过期造成回源脉冲。 */
    private long ttlWithJitter() {
        int jitter = jitterSeconds > 0 ? ThreadLocalRandom.current().nextInt(jitterSeconds) : 0;
        return cacheTtlSeconds + jitter;
    }
}
