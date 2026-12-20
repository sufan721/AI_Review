// 本类所在的包：DTO 层
package com.aireview.dto;

// 校验注解：上限
import jakarta.validation.constraints.Max;
// 校验注解：下限
import jakarta.validation.constraints.Min;
// 校验注解：字符串长度
import jakarta.validation.constraints.Size;
// 列表集合类型
import java.util.List;

/**
 * “笔记灵感”AI 建议的入参：标题、正文、条数、当前笔记的小节列表。
 */
public record NoteAiSuggestionRequest(
    // 正在编辑的笔记 id（用于相关笔记推荐排除自身；新建未保存时为 null）
    Long noteId,

    // 标题，最长 255 字符
    @Size(max = 255, message = "标题不能超过 255 个字符")
    String title,

    // 正文（服务端参与生成前会截断）
    String content,

    // AI 建议条数，1~5
    @Min(value = 1, message = "AI 建议条数至少为 1")
    @Max(value = 5, message = "AI 建议条数最多为 5")
    Integer count,

    // 当前笔记已有的 Markdown 小节标题列表，最多 80 个
    @Size(max = 80, message = "小节数量过多")
    List<String> headings
) {
    // count 为空时取默认 5
    public int countOrDefault() {
        return count == null ? 5 : count;
    }
}
