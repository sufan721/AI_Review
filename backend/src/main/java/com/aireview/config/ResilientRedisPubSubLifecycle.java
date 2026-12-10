package com.aireview.config;

import com.aireview.service.ImRedisCache;
import com.aireview.service.MessageStreamService;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.PatternTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * IM Pub/Sub 订阅生命周期：Redis 不可用时不影响应用启动，后台定时重试直到订阅成功。
 *
 * <p>{@link RedisMessageListenerContainer#start()} 在首次连接失败时会直接抛异常（不是走内置退避），
 * 放在 Spring 生命周期里会中止整个 ApplicationContext。这里把订阅启动移到守护线程，失败后销毁
 * 当前容器并重新创建，避免残留的 started 状态阻塞重试。
 */
public class ResilientRedisPubSubLifecycle implements SmartLifecycle, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(ResilientRedisPubSubLifecycle.class);
    static final Duration DEFAULT_RETRY_INTERVAL = Duration.ofSeconds(5);

    private final RedisConnectionFactory connectionFactory;
    private final MessageStreamService messageStreamService;
    private final Duration retryInterval;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile ScheduledExecutorService executor;
    private volatile RedisMessageListenerContainer container;
    private volatile boolean warned;

    public ResilientRedisPubSubLifecycle(RedisConnectionFactory connectionFactory,
        MessageStreamService messageStreamService) {
        this(connectionFactory, messageStreamService, DEFAULT_RETRY_INTERVAL);
    }

    ResilientRedisPubSubLifecycle(RedisConnectionFactory connectionFactory,
        MessageStreamService messageStreamService, Duration retryInterval) {
        this.connectionFactory = connectionFactory;
        this.messageStreamService = messageStreamService;
        this.retryInterval = retryInterval;
    }

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "im-redis-subscribe");
            thread.setDaemon(true);
            return thread;
        });
        executor.execute(this::attemptStart);
    }

    private void attemptStart() {
        if (!running.get()) {
            return;
        }
        RedisMessageListenerContainer candidate = createContainer();
        try {
            candidate.afterPropertiesSet();
            candidate.start();
            container = candidate;
            warned = false;
            log.info("IM Redis Pub/Sub 订阅已启动");
        } catch (RuntimeException exception) {
            if (!warned) {
                log.warn("IM Redis Pub/Sub 订阅失败，应用继续启动，{} 后重试：{}",
                    retryInterval, exception.toString());
                warned = true;
            } else {
                log.debug("IM Redis Pub/Sub 订阅仍不可用", exception);
            }
            destroyQuietly(candidate);
            reschedule();
        }
    }

    private RedisMessageListenerContainer createContainer() {
        RedisMessageListenerContainer candidate = new RedisMessageListenerContainer();
        candidate.setConnectionFactory(connectionFactory);
        candidate.addMessageListener((message, pattern) -> {
            String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
            if (!channel.startsWith(ImRedisCache.CHANNEL_PREFIX)) {
                return;
            }
            try {
                Long userId = Long.valueOf(channel.substring(ImRedisCache.CHANNEL_PREFIX.length()));
                messageStreamService.deliverFromRedis(userId,
                    new String(message.getBody(), StandardCharsets.UTF_8));
            } catch (NumberFormatException ignored) {
                // 忽略非法频道，避免影响其他订阅者
            }
        }, new PatternTopic(ImRedisCache.CHANNEL_PREFIX + "*"));
        return candidate;
    }

    private void reschedule() {
        if (!running.get()) {
            return;
        }
        try {
            executor.schedule(this::attemptStart, retryInterval.toMillis(), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
            // 正在关闭，忽略
        }
    }

    @Override
    public void stop(Runnable callback) {
        running.set(false);
        ScheduledExecutorService currentExecutor = executor;
        if (currentExecutor != null) {
            currentExecutor.shutdownNow();
        }
        RedisMessageListenerContainer currentContainer = container;
        container = null;
        if (currentContainer != null) {
            try {
                currentContainer.stop();
            } catch (RuntimeException exception) {
                log.debug("停止 IM Redis Pub/Sub 订阅失败", exception);
            }
        }
        callback.run();
    }

    @Override
    public void stop() {
        stop(() -> {});
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public void destroy() {
        stop();
    }

    private static void destroyQuietly(RedisMessageListenerContainer candidate) {
        try {
            candidate.destroy();
        } catch (Exception exception) {
            log.debug("清理失败的 IM Redis Pub/Sub 容器失败", exception);
        }
    }
}
