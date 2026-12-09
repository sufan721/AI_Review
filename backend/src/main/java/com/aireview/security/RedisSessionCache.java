package com.aireview.security;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Redis 会话缓存：JSON 序列化 SessionState，带 TTL。异常时降级，不影响主链路。 */
public class RedisSessionCache implements SessionCache {
    private static final Logger log = LoggerFactory.getLogger(RedisSessionCache.class);
    private static final String PREFIX = "aireview:session:";
    private static final String LOCK = "aireview:session:lock:";

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    public RedisSessionCache(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    @Override
    public SessionState get(Long userId) {
        try {
            String json = redis.opsForValue().get(PREFIX + userId);
            if (json == null) {
                return null;
            }
            return objectMapper.readValue(json, SessionState.class);
        } catch (Exception exception) {
            log.warn("读取会话缓存失败，降级查库 userId={}: {}", userId, exception.getMessage());
            return null;
        }
    }

    @Override
    public void put(Long userId, SessionState state, long ttlSeconds) {
        try {
            String json = objectMapper.writeValueAsString(state);
            redis.opsForValue().set(PREFIX + userId, json, Duration.ofSeconds(ttlSeconds));
        } catch (Exception exception) {
            log.warn("写入会话缓存失败，降级直连 userId={}: {}", userId, exception.getMessage());
        }
    }

    @Override
    public void invalidate(Long userId) {
        try {
            redis.delete(PREFIX + userId);
        } catch (Exception exception) {
            log.warn("清除会话缓存失败 userId={}: {}", userId, exception.getMessage());
        }
    }

    @Override
    public boolean tryLock(Long userId, long ttlSeconds) {
        try {
            return Boolean.TRUE.equals(redis.opsForValue()
                .setIfAbsent(LOCK + userId, "1", Duration.ofSeconds(ttlSeconds)));
        } catch (Exception exception) {
            // Redis 不可用 → 放行查库（宁可多查，不可拒绝合法请求）
            log.warn("获取会话单飞锁失败，放行查库 userId={}: {}", userId, exception.getMessage());
            return true;
        }
    }

    @Override
    public void releaseLock(Long userId) {
        try {
            redis.delete(LOCK + userId);
        } catch (Exception exception) {
            // 锁有 TTL，释放失败会自动过期，无需处理
        }
    }
}
