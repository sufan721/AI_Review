package com.aireview.controller;

import com.aireview.service.MessageStreamService;
import com.aireview.util.UserContext;
import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** SSE 实时消息订阅。经 JwtInterceptor 鉴权（fetch 带 Authorization 头）。 */
@RestController
@RequestMapping("/api/messages")
public class MessageStreamController {
    private final MessageStreamService messageStreamService;

    public MessageStreamController(MessageStreamService messageStreamService) {
        this.messageStreamService = messageStreamService;
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> stream() throws IOException {
        Long userId = UserContext.require();
        SseEmitter emitter = messageStreamService.subscribe(userId);
        // 实时聊天与 WebSocket--1：SSE 初始数据和禁用代理缓冲，不是 WebSocket 升级。
        emitter.send(SseEmitter.event().comment("connected"));
        return ResponseEntity.ok()
            .contentType(MediaType.TEXT_EVENT_STREAM)
            .header("X-Accel-Buffering", "no")
            .header("Cache-Control", "no-cache")
            .body(emitter);
    }
}
