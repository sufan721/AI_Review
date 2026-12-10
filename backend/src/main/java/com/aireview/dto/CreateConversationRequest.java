package com.aireview.dto;

import jakarta.validation.constraints.NotNull;

/** 发起一对一聊天：指定对方用户。 */
public record CreateConversationRequest(
    @NotNull(message = "用户 ID 不能为空")
    Long userId
) {
}
