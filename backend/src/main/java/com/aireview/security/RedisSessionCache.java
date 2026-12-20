package com.aireview.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/** 缓存--后端：Redis 会话缓存以 JSON 序列化 SessionState，带 TTL。异常时降级，不影响主链路。 */
public class RedisSessionCache implements SessionCache {
    private static final Logger log = LoggerFactory.getLogger(RedisSessionCache.class);
    private static final String PREFIX = "aireview:session:";
    private static final String LOCK = "aireview:session:lock:";
    private static final String GENERATION = "aireview:session:generation:";
    private static final DefaultRedisScript<Long> PUT_IF_CURRENT = new DefaultRedisScript<>(
        "if redis.call('GET', KEYS[2]) == ARGV[1] then "
            + "redis.call('SET', KEYS[1], ARGV[2], 'EX', ARGV[3]); return 1 end; return 0",
        Long.class);
    private static final DefaultRedisScript<Long> INVALIDATE = new DefaultRedisScript<>(
        "redis.call('SET', KEYS[2], ARGV[1]); return redis.call('DEL', KEYS[1])",
        Long.class);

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
    public String generation(Long userId) {
        try {
            String key = GENERATION + userId;
            redis.opsForValue().setIfAbsent(key, UUID.randomUUID().toString());
            return redis.opsForValue().get(key);
        } catch (Exception exception) {
            log.warn("获取会话缓存令牌失败，跳过回填 userId={}: {}", userId, exception.getMessage());
            return null;
        }
    }

    @Override
    public boolean putIfCurrent(Long userId, String generation, SessionState state, long ttlSeconds) {
        if (generation == null) {
            return false;
        }
        try {
            String json = objectMapper.writeValueAsString(state);
            Long result = redis.execute(PUT_IF_CURRENT, List.of(PREFIX + userId, GENERATION + userId),
                generation, json, String.valueOf(ttlSeconds));
            return Long.valueOf(1).equals(result);
        } catch (Exception exception) {
            log.warn("写入会话缓存失败，降级直连 userId={}: {}", userId, exception.getMessage());
            return false;
        }
    }

    @Override
    public void invalidate(Long userId) {
        try {
            redis.execute(INVALIDATE, List.of(PREFIX + userId, GENERATION + userId),
                UUID.randomUUID().toString());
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
