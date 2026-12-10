package com.aireview.dto;

import java.time.LocalDateTime;

/** 会话列表项：对方信息、最新消息预览、未读数与更新时间。 */
public record ConversationVO(Long id, UserBriefVO peer, String latestMessage, long unreadCount,
                             LocalDateTime updatedAt) {
}
