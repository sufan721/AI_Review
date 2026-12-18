package com.aireview.dto;

/**
 * 一条可直接添加到笔记的灵感；section 是编辑器中已有小节标题，找不到时为 null。
 */
public record NoteAiSuggestionVO(String text, String section) {
}
