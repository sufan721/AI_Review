package com.aireview.controller;

import com.aireview.service.MessageStreamService;
import com.aireview.util.UserContext;
import org.springframework.http.MediaType;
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
    public SseEmitter stream() {
        Long userId = UserContext.require();
        return messageStreamService.subscribe(userId);
    }
}
