package com.aireview.service;

import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * IM 实时推送：本机只维护 SSE 连接，跨实例投递统一经 Redis Pub/Sub。
 *
 * <p>客户端用 fetch 带 Authorization 头订阅 {@code GET /api/messages/stream}，收到
 * 事件后自行解析 JSON。事件格式见 {@link com.aireview.dto.MessageEvent}。
 */
@Service
public class MessageStreamService {
    private static final long TIMEOUT_MS = 6L * 60 * 60 * 1000;

    private final Map<Long, Set<SseEmitter>> emitters = new ConcurrentHashMap<>();
    private final ImMessagePublisher publisher;

    public MessageStreamService(ImMessagePublisher publisher) {
        this.publisher = publisher;
    }

    public SseEmitter subscribe(Long userId) {
        SseEmitter emitter = new SseEmitter(TIMEOUT_MS);
        emitters.computeIfAbsent(userId, key -> ConcurrentHashMap.newKeySet()).add(emitter);
        emitter.onCompletion(() -> unsubscribe(userId, emitter));
        emitter.onTimeout(() -> unsubscribe(userId, emitter));
        emitter.onError(error -> unsubscribe(userId, emitter));
        return emitter;
    }

    /** 发布到 Redis，由所有实例上的订阅者投递给本机的 SSE 连接。 */
    public void publishToUser(Long userId, Object event) {
        publisher.publish(userId, event);
    }

    /** Redis 订阅回调：把消息投递给当前实例上该用户的所有 SSE 连接。 */
    public void deliverFromRedis(Long userId, String json) {
        Set<SseEmitter> set = emitters.get(userId);
        if (set == null || set.isEmpty() || json == null || json.isBlank()) {
            return;
        }
        for (SseEmitter emitter : new ArrayList<>(set)) {
            try {
                emitter.send(SseEmitter.event().name("message").data(json));
            } catch (Exception exception) {
                unsubscribe(userId, emitter);
            }
        }
    }

    private void unsubscribe(Long userId, SseEmitter emitter) {
        Set<SseEmitter> set = emitters.get(userId);
        if (set == null) {
            return;
        }
        set.remove(emitter);
        if (set.isEmpty()) {
            emitters.remove(userId);
        }
    }
}
