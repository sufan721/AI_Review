package com.aireview.dto;

import java.time.LocalDateTime;

/** 聊天消息。 */
public record MessageVO(Long id, Long conversationId, Long senderId, String content,
                        LocalDateTime createdAt) {
}
