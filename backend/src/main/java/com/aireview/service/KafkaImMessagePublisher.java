package com.aireview.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

/**
 * 用 Kafka 发布 IM 事件：以用户 ID 作为 key，保证同一用户的事件落在同一分区、保持顺序。
 *
 * <p>发送失败只记日志不影响主流程：消息本身已落库，聊天可用性优先于实时推送。
 */
@Service
public class KafkaImMessagePublisher implements ImMessagePublisher {

    private static final Logger log = LoggerFactory.getLogger(KafkaImMessagePublisher.class);

    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper objectMapper;
    private final String topic;

    public KafkaImMessagePublisher(KafkaTemplate<String, String> kafka,
                                   ObjectMapper objectMapper,
                                   @Value("${im.kafka.topic:im-dm-events}") String topic) {
        this.kafka = kafka;
        this.objectMapper = objectMapper;
        this.topic = topic;
    }

    @Override
    public void publish(Long userId, Object event) {
        try {
            // 消息队列--3：以用户 ID 为分区键；发送失败仅记录日志。
            kafka.send(topic, String.valueOf(userId), objectMapper.writeValueAsString(event))
                .whenComplete((result, error) -> {
                    if (error != null) {
                        log.warn("Send IM event to kafka failed for user {}", userId, error);
                    }
                });
        } catch (Exception exception) {
            log.warn("Publish IM event to kafka failed for user {}", userId, exception);
        }
    }
}
