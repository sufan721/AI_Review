package com.aireview.index;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 缓存--后端：向量检索结果的 Redis 缓存，JSON 序列化命中切片列表，带 TTL。
 * 资料变更后按前缀 SCAN 删除该资料的全部缓存。异常一律降级，不影响问答主链路。
 */
public class RedisVectorSearchCache implements VectorSearchCache {
    private static final Logger log = LoggerFactory.getLogger(RedisVectorSearchCache.class);
    private static final TypeReference<List<VectorHit>> HITS_TYPE = new TypeReference<>() {
    };

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    public RedisVectorSearchCache(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    @Override
    public List<VectorHit> get(VectorSearchFilter filter, float[] queryVector) {
        try {
            String json = redis.opsForValue().get(VectorCacheKeys.key(filter, queryVector));
            if (json == null) {
                return null;
            }
            return objectMapper.readValue(json, HITS_TYPE);
        } catch (Exception exception) {
            log.warn("读取向量检索缓存失败，降级回源 Milvus: {}", exception.getMessage());
            return null;
        }
    }

    @Override
    public void put(VectorSearchFilter filter, float[] queryVector, List<VectorHit> hits, long ttlSeconds) {
        try {
            String json = objectMapper.writeValueAsString(hits);
            redis.opsForValue().set(VectorCacheKeys.key(filter, queryVector), json, Duration.ofSeconds(ttlSeconds));
        } catch (Exception exception) {
            log.warn("写入向量检索缓存失败，降级直接返回: {}", exception.getMessage());
        }
    }

    @Override
    public void invalidate(ResourceType resourceType, long resourceId) {
        String prefix = VectorCacheKeys.resourcePrefix(resourceType, resourceId);
        ScanOptions options = ScanOptions.scanOptions().match(prefix + "*").count(100).build();
        try (Cursor<byte[]> cursor = redis.getConnectionFactory().getConnection().scan(options)) {
            List<String> keys = new ArrayList<>();
            while (cursor.hasNext()) {
                keys.add(new String(cursor.next(), StandardCharsets.UTF_8));
            }
            if (!keys.isEmpty()) {
                redis.delete(keys);
            }
        } catch (Exception exception) {
            log.warn("清除向量检索缓存失败 type={} id={}: {}", resourceType, resourceId, exception.getMessage());
        }
    }
}
