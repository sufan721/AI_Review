package com.aireview.config;

import com.aireview.service.MessageStreamService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;

/** IM 实时消息：用 Redis Pub/Sub 替代进程内直接投递，使多实例部署也能收到消息。 */
@Configuration
public class RedisPubSubConfig {

    /** 订阅不可用时降级为后台重试，不能因为 Redis 暂时未启动而拖垮整个后端。 */
    @Bean
    public ResilientRedisPubSubLifecycle imMessageListenerContainer(
        RedisConnectionFactory connectionFactory, MessageStreamService messageStreamService) {
        return new ResilientRedisPubSubLifecycle(connectionFactory, messageStreamService);
    }
}
