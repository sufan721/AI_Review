// 本类所在的包：DTO 层
package com.aireview.dto;

// 校验注解：上限
import jakarta.validation.constraints.Max;
// 校验注解：下限
import jakarta.validation.constraints.Min;
// 校验注解：字符串长度
import jakarta.validation.constraints.Size;

/**
 * 相关笔记推荐的入参：由标题 + 正文拼成相似度查询文本。
 * 推荐条数 limit 前端可传，服务端夹在 1~10。
 */
public record NoteRecommendationRequest(
    // 正在编辑的笔记 id（用于排除自身；新建未保存时为 null）
    Long noteId,

    // 标题，最长 255 字符
    @Size(max = 255, message = "标题不能超过 255 个字符")
    String title,

    // 正文（不限制长度，服务端参与相似度计算前会截断）
    String content,

    // 推荐条数，1~10
    @Min(value = 1, message = "推荐条数至少为 1")
    @Max(value = 10, message = "推荐条数最多为 10")
    Integer limit
) {
    // limit 为空时取默认 5
    public int limitOrDefault() {
        return limit == null ? 5 : limit;
    }
}
