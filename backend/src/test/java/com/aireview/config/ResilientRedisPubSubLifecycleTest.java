package com.aireview.config;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aireview.service.MessageStreamService;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisConnectionFactory;

@ExtendWith(MockitoExtension.class)
class ResilientRedisPubSubLifecycleTest {

    @Mock private RedisConnectionFactory connectionFactory;
    @Mock private MessageStreamService messageStreamService;

    @Test
    void redisDownDoesNotFailStartupAndSubscriptionIsRetried() {
        when(connectionFactory.getConnection())
            .thenThrow(new RedisConnectionFailureException("connection refused"));

        ResilientRedisPubSubLifecycle lifecycle = new ResilientRedisPubSubLifecycle(
            connectionFactory, messageStreamService, Duration.ofMillis(30));

        lifecycle.start();

        assertTrue(lifecycle.isRunning());
        verify(connectionFactory, timeout(2000).atLeast(2)).getConnection();

        lifecycle.stop();
        assertFalse(lifecycle.isRunning());
    }

    @Test
    void stopIsIdempotent() {
        ResilientRedisPubSubLifecycle lifecycle = new ResilientRedisPubSubLifecycle(
            connectionFactory, messageStreamService, Duration.ofMillis(30));

        lifecycle.start();
        lifecycle.stop();
        lifecycle.stop();

        assertFalse(lifecycle.isRunning());
    }
}
