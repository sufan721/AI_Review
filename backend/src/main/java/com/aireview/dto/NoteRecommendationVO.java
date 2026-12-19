package com.aireview.dto;

/**
 * 编辑笔记时右侧“实时推荐”的一条相关笔记。
 */
public record NoteRecommendationVO(
    Long id,
    String title,
    String snippet,
    String updatedAt,
    double score
) {
}
