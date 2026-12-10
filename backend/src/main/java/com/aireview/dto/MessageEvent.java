package com.aireview.dto;

/** SSE 推送事件。 */
public record MessageEvent(String type, Long conversationId, MessageVO message) {
}
