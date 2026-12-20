// 本类所在的包：DTO 层
package com.aireview.dto;

// 校验注解：非空
import jakarta.validation.constraints.NotNull;
// 校验注解：字符串长度
import jakarta.validation.constraints.Size;

/**
 * 前端上报的一条推荐行为事件。
 *
 * <p>action 只允许 SHOWN / VIEWED / INSERTED / REFRESH，由服务端白名单校验，
 * 不信任前端传入的任意值。noteId 在新建未保存的笔记场景下为 null。
 */
public record RecommendationFeedbackRequest(
    // 触发行为时正在编辑的笔记 id（新建未保存时为 null）
    Long noteId,

    // 建议目标小节标题，最长 255
    @Size(max = 255, message = "小节标题过长")
    String section,

    // 建议片段，最长 500
    @Size(max = 500, message = "建议内容过长")
    String suggestionText,

    // 行为类型，非空（白名单校验在服务层做）
    @NotNull(message = "行为类型不能为空")
    String action
) {
}
