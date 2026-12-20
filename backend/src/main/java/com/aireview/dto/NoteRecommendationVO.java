// 本类所在的包：DTO 层
package com.aireview.dto;

/**
 * 编辑笔记时右侧“实时推荐”的一条相关笔记。
 */
public record NoteRecommendationVO(
    Long id,        // 笔记 id
    String title,   // 笔记标题
    String snippet, // 正文摘要（截断展示）
    String updatedAt, // 更新时间（字符串）
    double score    // ES 相似度打分（越大越相关，为空补 0）
) {
}
