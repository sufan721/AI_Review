package com.aireview.service;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * IM 实时推送：本机只维护 SSE 连接，跨实例投递统一经 Kafka。
 *
 * <p>客户端用 fetch 带 Authorization 头订阅 {@code GET /api/messages/stream}，收到
 * 事件后自行解析 JSON。事件格式见 {@link com.aireview.dto.MessageEvent}。
 */
@Service
public class MessageStreamService {
    private static final Logger log = LoggerFactory.getLogger(MessageStreamService.class);
    private static final long TIMEOUT_MS = 6L * 60 * 60 * 1000;
    private static final long HEARTBEAT_SECONDS = 25;

    private final Map<Long, Set<SseEmitter>> emitters = new ConcurrentHashMap<>();
    private final ImMessagePublisher publisher;
    private ScheduledExecutorService heartbeatExecutor;

    public MessageStreamService(ImMessagePublisher publisher) {
        this.publisher = publisher;
    }

    @PostConstruct
    void startHeartbeats() {
        heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "im-sse-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
        heartbeatExecutor.scheduleWithFixedDelay(() -> {
            try {
                sendHeartbeats();
            } catch (RuntimeException exception) {
                log.error("发送实时消息心跳失败", exception);
            }
        }, HEARTBEAT_SECONDS, HEARTBEAT_SECONDS, TimeUnit.SECONDS);
    }

    @PreDestroy
    void stopHeartbeats() {
        if (heartbeatExecutor != null) {
            heartbeatExecutor.shutdownNow();
        }
    }

    public SseEmitter subscribe(Long userId) {
        SseEmitter emitter = new SseEmitter(TIMEOUT_MS);
        emitters.compute(userId, (key, set) -> {
            Set<SseEmitter> connections = set == null ? ConcurrentHashMap.newKeySet() : set;
            connections.add(emitter);
            return connections;
        });
        emitter.onCompletion(() -> unsubscribe(userId, emitter));
        emitter.onTimeout(() -> unsubscribe(userId, emitter));
        emitter.onError(error -> unsubscribe(userId, emitter));
        return emitter;
    }

    // 实时聊天与 WebSocket--2：SSE 定期发送心跳注释并移除断开的连接；这不是 WebSocket。
    void sendHeartbeats() {
        emitters.forEach((userId, set) -> {
            for (SseEmitter emitter : new ArrayList<>(set)) {
                try {
                    emitter.send(SseEmitter.event().comment("heartbeat"));
                } catch (IOException | IllegalStateException exception) {
                    log.debug("实时消息心跳连接已断开 userId={}", userId, exception);
                    unsubscribe(userId, emitter);
                    emitter.completeWithError(exception);
                }
            }
        });
    }

    /** 发布到 Kafka，由所有实例上的消费者投递给本机的 SSE 连接。 */
    public void publishToUser(Long userId, Object event) {
        publisher.publish(userId, event);
    }

    /** Kafka 消费回调：把消息投递给当前实例上该用户的所有 SSE 连接。 */
    public void deliverToLocal(Long userId, String json) {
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
        emitters.computeIfPresent(userId, (key, set) -> {
            set.remove(emitter);
            return set.isEmpty() ? null : set;
        });
    }
}
