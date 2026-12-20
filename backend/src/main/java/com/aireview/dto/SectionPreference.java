// 本类所在的包：DTO 层
package com.aireview.dto;

/**
 * 用户近期最常「添加」建议的目标小节统计，用于把行为偏好喂回下一次推荐。
 *
 * <p>{@code section} 为「笔记末尾」时表示无小节目标的建议。
 */
public record SectionPreference(
    String section,   // 目标小节标题（或「笔记末尾」）
    int insertCount   // 该小节被「添加」的次数
) {
}
