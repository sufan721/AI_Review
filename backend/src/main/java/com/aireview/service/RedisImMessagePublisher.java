package com.aireview.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/** 用 Redis Pub/Sub 向指定用户的频道发布 IM 事件。 */
@Service
public class RedisImMessagePublisher implements ImMessagePublisher {
    private static final Logger log = LoggerFactory.getLogger(RedisImMessagePublisher.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    public RedisImMessagePublisher(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    @Override
    public void publish(Long userId, Object event) {
        try {
            redis.convertAndSend(ImRedisCache.CHANNEL_PREFIX + userId,
                objectMapper.writeValueAsString(event));
        } catch (Exception exception) {
            log.warn("Publish IM event to redis failed for user {}", userId, exception);
        }
    }
}
