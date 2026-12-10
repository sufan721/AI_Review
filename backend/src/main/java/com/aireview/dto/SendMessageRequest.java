package com.aireview.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 发送消息请求。 */
public record SendMessageRequest(
    @NotBlank(message = "消息内容不能为空")
    @Size(max = 4000, message = "消息不能超过 4000 个字符")
    String content
) {
}
