package com.aireview.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

public record NoteRecommendationRequest(
    Long noteId,

    @Size(max = 255, message = "标题不能超过 255 个字符")
    String title,

    String content,

    @Min(value = 1, message = "推荐条数至少为 1")
    @Max(value = 10, message = "推荐条数最多为 10")
    Integer limit
) {
    public int limitOrDefault() {
        return limit == null ? 5 : limit;
    }
}
