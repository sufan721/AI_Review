package com.aireview.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 会话缓存装配：与 auth.store 共用开关，测试环境走内存实现。 */
@Configuration
public class SessionCacheConfig {

    @Bean
    @ConditionalOnProperty(name = "ai-review.auth.store", havingValue = "redis", matchIfMissing = true)
    public SessionCache redisSessionCache(StringRedisTemplate redis, ObjectMapper objectMapper) {
        return new RedisSessionCache(redis, objectMapper);
    }

    @Bean
    @ConditionalOnProperty(name = "ai-review.auth.store", havingValue = "memory")
    public SessionCache inMemorySessionCache() {
        return new InMemorySessionCache();
    }
}
