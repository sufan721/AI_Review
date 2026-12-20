package com.aireview.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class RedisSessionCacheTest {
    @Container
    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4").withExposedPorts(6379);
    private static LettuceConnectionFactory connectionFactory;
    private static RedisSessionCache cache;
    private static RedisSessionCache otherCache;

    @BeforeAll
    static void setUp() {
        connectionFactory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        connectionFactory.afterPropertiesSet();
        StringRedisTemplate template = new StringRedisTemplate(connectionFactory);
        template.afterPropertiesSet();
        cache = new RedisSessionCache(template, new ObjectMapper());
        otherCache = new RedisSessionCache(template, new ObjectMapper());
    }

    @AfterAll
    static void tearDown() {
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
    }

    @Test
    void invalidationRejectsOlderFillsAcrossCacheInstances() {
        SessionState oldState = new SessionState(1L, 1, 1, Set.of("ROLE_ADMIN"), Set.of(), false);
        SessionState newState = new SessionState(1L, 2, 1, Set.of("ROLE_USER"), Set.of(), false);
        String oldGeneration = cache.generation(1L);
        assertThat(cache.putIfCurrent(1L, oldGeneration, oldState, 30)).isTrue();
        assertThat(cache.get(1L)).isEqualTo(oldState);

        otherCache.invalidate(1L);

        assertThat(cache.get(1L)).isNull();
        assertThat(cache.putIfCurrent(1L, oldGeneration, oldState, 30)).isFalse();
        assertThat(cache.get(1L)).isNull();
        String currentGeneration = cache.generation(1L);
        assertThat(currentGeneration).isNotEqualTo(oldGeneration);
        assertThat(cache.putIfCurrent(1L, currentGeneration, newState, 30)).isTrue();
        assertThat(cache.get(1L)).isEqualTo(newState);
    }
}
