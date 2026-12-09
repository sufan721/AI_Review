package com.aireview.index;

import java.util.List;

/**
 * 向量检索结果缓存契约。问答（出库）优先读缓存、未命中回源 Milvus 并回填；
 * 索引写入（入库）后主动失效，避免旧切片被命中。
 *
 * <p>key 由检索过滤条件（资源类型/ID/版本/topK）与问题向量哈希组成，
 * 因此内容版本变化后旧 key 自然不再命中，配合 TTL 兜底清理。
 */
public interface VectorSearchCache {

    /** 命中返回切片列表（可能为空列表，表示“确实无结果”）；未命中或异常返回 null。 */
    List<VectorHit> get(VectorSearchFilter filter, float[] queryVector);

    /** 回填缓存，ttlSeconds 由调用方计算（含抖动）。 */
    void put(VectorSearchFilter filter, float[] queryVector, List<VectorHit> hits, long ttlSeconds);

    /** 主动失效某资料的全部缓存（索引替换/删除时调用）。 */
    void invalidate(ResourceType resourceType, long resourceId);
}
