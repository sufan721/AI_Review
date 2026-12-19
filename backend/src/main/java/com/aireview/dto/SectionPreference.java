package com.aireview.dto;

/**
 * 用户近期最常「添加」建议的目标小节统计，用于把行为偏好喂回下一次推荐。
 *
 * <p>{@code section} 为「笔记末尾」时表示无小节目标的建议。
 */
public record SectionPreference(String section, int insertCount) {
}
