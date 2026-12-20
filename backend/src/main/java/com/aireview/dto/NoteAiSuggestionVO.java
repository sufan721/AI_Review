// 本类所在的包：DTO 层
package com.aireview.dto;

/**
 * 一条可直接添加到笔记的灵感；section 是编辑器中已有小节标题，找不到时为 null。
 */
public record NoteAiSuggestionVO(
    String text,    // 建议文本（可直接写进正文）
    String section  // 建议归属的小节标题；null 表示「笔记末尾」/无归属
) {
}
