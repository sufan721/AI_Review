package com.aireview.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;

/**
 * 消息--后端：每个实例使用独立消费者组，Kafka 将事件广播到各实例；
 * 消息正文已在数据库持久化，客户端重连后回源恢复。
 * 消息队列--后端：消费 Kafka 事件并投递给当前实例的 SSE 连接。
 */
@Service
public class KafkaImMessageListener {

    private static final Logger log = LoggerFactory.getLogger(KafkaImMessageListener.class);

    private final MessageStreamService messageStreamService;
    private final ObjectMapper objectMapper;

    public KafkaImMessageListener(MessageStreamService messageStreamService, ObjectMapper objectMapper) {
        this.messageStreamService = messageStreamService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = "${im.kafka.topic:im-dm-events}",
        groupId = "${im.kafka.group-id:im-dm-${random.uuid}}")
    public void onMessage(ConsumerRecord<String, String> record) {
        Long userId = parseUserId(record.key());
        if (userId == null) {
            return;
        }
        String json = record.value();
        if (json == null || json.isBlank()) {
            return;
        }
        try {
            objectMapper.readTree(json);
        } catch (Exception exception) {
            log.warn("Skip malformed IM event for user {}", userId, exception);
            return;
        }
        messageStreamService.deliverToLocal(userId, json);
    }

    private Long parseUserId(String key) {
        if (key == null || key.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(key);
        } catch (NumberFormatException exception) {
            log.warn("Skip IM event with non-numeric user key: {}", key);
            return null;
        }
    }
}
