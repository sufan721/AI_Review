package com.aireview.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 前端上报的一条推荐行为事件。
 *
 * <p>action 只允许 SHOWN / VIEWED / INSERTED / REFRESH，由服务端白名单校验，
 * 不信任前端传入的任意值。noteId 在新建未保存的笔记场景下为 null。
 */
public record RecommendationFeedbackRequest(
    Long noteId,

    @Size(max = 255, message = "小节标题过长")
    String section,

    @Size(max = 500, message = "建议内容过长")
    String suggestionText,

    @NotNull(message = "行为类型不能为空")
    String action
) {
}
