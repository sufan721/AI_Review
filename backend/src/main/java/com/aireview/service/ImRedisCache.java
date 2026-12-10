package com.aireview.service;

import com.aireview.dto.ConversationVO;
import com.aireview.dto.MessageVO;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * IM 读缓存：会话列表和消息列表优先从 Redis 读取，未命中时才回源 MySQL。
 *
 * <p>缓存异常一律降级为回源，不影响聊天可用性。写入时由业务侧主动失效或增量更新缓存。
 */
@Service
public class ImRedisCache {
    public static final String CHANNEL_PREFIX = "im:dm:user:";

    private static final String CONVERSATIONS_PREFIX = "im:dm:conversations:";
    private static final String MESSAGES_PREFIX = "im:dm:messages:";
    private static final Duration TTL = Duration.ofMinutes(10);
    private static final Logger log = LoggerFactory.getLogger(ImRedisCache.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    public ImRedisCache(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    public List<ConversationVO> getConversations(Long userId) {
        return read(CONVERSATIONS_PREFIX + userId, new TypeReference<List<ConversationVO>>() {});
    }

    public void putConversations(Long userId, List<ConversationVO> conversations) {
        write(CONVERSATIONS_PREFIX + userId, conversations);
    }

    public List<MessageVO> getMessages(Long conversationId) {
        return read(MESSAGES_PREFIX + conversationId, new TypeReference<List<MessageVO>>() {});
    }

    public void putMessages(Long conversationId, List<MessageVO> messages) {
        write(MESSAGES_PREFIX + conversationId, messages);
    }

    public void evictConversations(Long... userIds) {
        if (userIds == null || userIds.length == 0) {
            return;
        }
        try {
            List<String> keys = java.util.Arrays.stream(userIds)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .map(id -> CONVERSATIONS_PREFIX + id)
                .toList();
            if (!keys.isEmpty()) {
                redis.delete(keys);
            }
        } catch (RuntimeException exception) {
            log.warn("Evict IM conversation cache failed", exception);
        }
    }

    public void evictMessages(Long conversationId) {
        try {
            redis.delete(MESSAGES_PREFIX + conversationId);
        } catch (RuntimeException exception) {
            log.warn("Evict IM message cache failed", exception);
        }
    }

    /** 缓存已存在时追加一条新消息；未缓存时不主动回填，避免写放大。 */
    public void appendMessage(Long conversationId, MessageVO message) {
        List<MessageVO> cached = getMessages(conversationId);
        if (cached == null) {
            return;
        }
        if (cached.stream().anyMatch(item -> message.id() != null && message.id().equals(item.id()))) {
            return;
        }
        List<MessageVO> updated = new java.util.ArrayList<>(cached);
        updated.add(message);
        updated.sort(java.util.Comparator.comparing(MessageVO::id,
            java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())));
        putMessages(conversationId, updated);
    }

    private <T> T read(String key, TypeReference<T> type) {
        try {
            String json = redis.opsForValue().get(key);
            if (json == null || json.isBlank()) {
                return null;
            }
            return objectMapper.readValue(json, type);
        } catch (RuntimeException exception) {
            log.warn("Read IM cache failed: {}", key, exception);
            return null;
        } catch (Exception exception) {
            log.warn("Decode IM cache failed: {}", key, exception);
            return null;
        }
    }

    private void write(String key, Object value) {
        try {
            redis.opsForValue().set(key, objectMapper.writeValueAsString(value), TTL);
        } catch (RuntimeException exception) {
            log.warn("Write IM cache failed: {}", key, exception);
        } catch (Exception exception) {
            log.warn("Encode IM cache failed: {}", key, exception);
        }
    }
}
