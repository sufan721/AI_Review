package com.aireview.index;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 向量检索缓存装配：与会话缓存共用存储开关，测试环境走内存实现。 */
@Configuration
public class VectorSearchCacheConfig {

    @Bean
    @ConditionalOnProperty(name = "ai-review.auth.store", havingValue = "redis", matchIfMissing = true)
    public VectorSearchCache redisVectorSearchCache(StringRedisTemplate redis, ObjectMapper objectMapper) {
        return new RedisVectorSearchCache(redis, objectMapper);
    }

    @Bean
    @ConditionalOnProperty(name = "ai-review.auth.store", havingValue = "memory")
    public VectorSearchCache inMemoryVectorSearchCache() {
        return new InMemoryVectorSearchCache();
    }
}
