package com.aireview.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;

/**
 * IM 事件消费者：每个实例使用独立消费者组，Kafka 会把事件广播到所有实例；
 * 实例只把事件投递给本机持有的 SSE 连接，因此用户连到哪个实例都能收到消息。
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

    // 实时聊天与 WebSocket--3：当前为 Kafka 跨实例广播加 SSE，并非 WebSocket 群聊。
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
