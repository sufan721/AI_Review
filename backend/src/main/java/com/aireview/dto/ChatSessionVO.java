package com.aireview.dto;

import java.time.LocalDateTime;

/** 会话摘要，对齐前端 ChatSession。 */
public record ChatSessionVO(
    Long id,
    String mode,
    String title,
    LocalDateTime createdAt,
    LocalDateTime updatedAt,
    LocalDateTime firstMessageAt,
    Integer contextTurns,
    String contextSummary
) {
}
