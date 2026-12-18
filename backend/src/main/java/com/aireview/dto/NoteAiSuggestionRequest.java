package com.aireview.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.List;

public record NoteAiSuggestionRequest(
    Long noteId,

    @Size(max = 255, message = "标题不能超过 255 个字符")
    String title,

    String content,

    @Min(value = 1, message = "AI 建议条数至少为 1")
    @Max(value = 5, message = "AI 建议条数最多为 5")
    Integer count,

    @Size(max = 80, message = "小节数量过多")
    List<String> headings
) {
    public int countOrDefault() {
        return count == null ? 5 : count;
    }
}
