package com.aireview.service;

import com.aireview.common.BusinessException;
import com.aireview.common.ResultCode;
import com.aireview.dto.NoteAiSuggestionRequest;
import com.aireview.dto.NoteAiSuggestionVO;
import com.aireview.dto.NoteRecommendationRequest;
import com.aireview.dto.NoteRecommendationVO;
import com.aireview.dto.RecommendationFeedbackRequest;
import com.aireview.dto.SectionPreference;
import com.aireview.index.IndexingException;
import com.aireview.index.ModelClientProvider;
import com.aireview.search.NoteRecommendationService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 编辑页的“笔记灵感”：根据当前打开/正在写的笔记，让文本模型生成可插入正文的片段，
 * 并让模型把片段归到笔记已有的 Markdown 小节中。
 *
 * <p>前端会在内容稳定后自动调用；模型输出解析失败时逐行兜底。section 必须由后端
 * 对照本次请求的小节列表校验，不能相信模型直接给出的不存在标题。
 */
@Service
public class NoteAiSuggestionService {
    private static final Logger log = LoggerFactory.getLogger(NoteAiSuggestionService.class);

    private static final int MIN_TEXT_LENGTH = 4;
    private static final int MAX_CONTENT_LENGTH = 1500;
    private static final int MAX_SUGGESTION_LENGTH = 160;
    private static final int MAX_HEADINGS = 60;
    private static final int REFERENCE_LIMIT = 3;

    private static final String SYSTEM_PROMPT = """
        你是中文笔记修改助手。请阅读“当前笔记”，给出 %d 条具体的修改或补充内容。
        要求：
        1. 只输出 JSON 数组，每个元素为 {"text":"可直接写进正文的中文内容","section":"对应的小节标题"}；
           不要 Markdown 代码块，不要解释。
        2. text 每一条都必须是可直接写进正文的中文内容片段（40~150 字），不要写“建议补充”“可以考虑”“应该增加”这类指导语。
        3. section 只能从“可用小节”中选一个标题原文；当前笔记没有合适的小节时填空字符串，绝不能编造标题。
        4. 优先补全关键概念、对比、例子、结构或更准确的表达，保持原笔记语气；不得编造事实、数字或引用。
        5. 可以参考“相关旧笔记”，但不要重复用户已经写过的句子。
        """;

    private final ModelClientProvider modelClientProvider;
    private final NoteRecommendationService noteRecommendationService;
    private final NoteRecommendationFeedbackService noteRecommendationFeedbackService;
    private final ObjectMapper objectMapper;

    public NoteAiSuggestionService(ModelClientProvider modelClientProvider,
        NoteRecommendationService noteRecommendationService,
        NoteRecommendationFeedbackService noteRecommendationFeedbackService, ObjectMapper objectMapper) {
        this.modelClientProvider = modelClientProvider;
        this.noteRecommendationService = noteRecommendationService;
        this.noteRecommendationFeedbackService = noteRecommendationFeedbackService;
        this.objectMapper = objectMapper;
    }

    public List<NoteAiSuggestionVO> suggest(long userId, NoteAiSuggestionRequest request) {
        if (request == null) {
            return List.of();
        }
        String title = request.title() == null ? "" : request.title().trim();
        String content = request.content() == null ? "" : request.content().trim();
        if ((title + content).length() < MIN_TEXT_LENGTH) {
            return List.of();
        }
        int count = Math.max(1, Math.min(5, request.countOrDefault()));
        List<String> headings = normalizeHeadings(request.headings());

        List<NoteRecommendationVO> references = noteRecommendationService.recommend(userId,
            new NoteRecommendationRequest(request.noteId(), title, content, REFERENCE_LIMIT));

        // 特征实时计算：把用户近期最常「添加」的小节偏好带入本次生成，反馈不足时为空、不干预。
        List<SectionPreference> preferences = noteRecommendationFeedbackService.applicablePreferences(userId);

        String userPrompt = buildUserPrompt(title, content, references, headings, preferences);
        String raw;
        try {
            raw = modelClientProvider.chatWithSystem(SYSTEM_PROMPT.formatted(count), userPrompt,
                ModelClientProvider.SCENE_CHAT);
        } catch (IndexingException exception) {
            log.warn("AI 笔记建议生成失败: {}", exception.getMessage());
            throw new BusinessException(ResultCode.UPSTREAM_UNAVAILABLE, "推荐暂时不可用，请稍后重试");
        }
        List<NoteAiSuggestionVO> suggestions = parseSuggestions(raw, count, headings);
        recordShown(userId, request.noteId(), suggestions);
        return suggestions;
    }

    /** 曝光是行为采集的一环：生成成功后逐条落库，失败只记日志，不阻断返回。 */
    private void recordShown(long userId, Long noteId, List<NoteAiSuggestionVO> suggestions) {
        for (NoteAiSuggestionVO suggestion : suggestions) {
            noteRecommendationFeedbackService.record(userId, new RecommendationFeedbackRequest(
                noteId, suggestion.section(), suggestion.text(), NoteRecommendationFeedbackService.ACTION_SHOWN));
        }
    }

    private String buildUserPrompt(String title, String content, List<NoteRecommendationVO> references,
        List<String> headings, List<SectionPreference> preferences) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("当前笔记标题：").append(title).append("\n\n");
        prompt.append("当前笔记正文：\n").append(truncate(content)).append("\n");
        if (headings.isEmpty()) {
            prompt.append("\n当前笔记没有 Markdown 小节标题；所有 section 都填空字符串。\n");
        } else {
            prompt.append("\n可用小节（section 只能从这里选）：\n");
            for (String heading : headings) {
                prompt.append("- ").append(heading).append("\n");
            }
        }
        if (!preferences.isEmpty()) {
            prompt.append("\n用户近期更常把建议插入到这些小节（按次数）：\n");
            for (SectionPreference preference : preferences) {
                prompt.append("- ").append(preference.section())
                    .append("（").append(preference.insertCount()).append(" 次）\n");
            }
            prompt.append("若这些小节出现在“可用小节”中，请优先为它们生成建议；否则忽略。\n");
        }
        if (!references.isEmpty()) {
            prompt.append("\n相关旧笔记（仅供参考）：\n");
            for (NoteRecommendationVO reference : references) {
                prompt.append("- ").append(reference.title()).append("：")
                    .append(reference.snippet()).append("\n");
            }
        }
        return prompt.toString();
    }

    private List<NoteAiSuggestionVO> parseSuggestions(String raw, int count, List<String> headings) {
        List<SuggestionDraft> drafts = parseJsonItems(raw);
        if (drafts.isEmpty()) {
            drafts = parseLines(raw);
        }
        List<NoteAiSuggestionVO> suggestions = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (SuggestionDraft draft : drafts) {
            String text = cleanSuggestion(draft.text());
            if (text.isEmpty() || !seen.add(text)) {
                continue;
            }
            String section = resolveSection(draft.section(), headings);
            suggestions.add(new NoteAiSuggestionVO(text, section));
            if (suggestions.size() >= count) {
                break;
            }
        }
        return suggestions;
    }

    private List<SuggestionDraft> parseJsonItems(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String text = raw.trim().replaceAll("^```(?:json)?\\s*", "").replaceAll("\\s*```$", "");
        int start = text.indexOf('[');
        int end = text.lastIndexOf(']');
        if (start >= 0 && end > start) {
            text = text.substring(start, end + 1);
        }
        try {
            JsonNode node = objectMapper.readTree(text);
            JsonNode array = node.isArray() ? node : node.path("suggestions");
            if (!array.isArray()) {
                return List.of();
            }
            List<SuggestionDraft> drafts = new ArrayList<>();
            for (JsonNode item : array) {
                if (item.isTextual() && !item.asText().isBlank()) {
                    drafts.add(new SuggestionDraft(item.asText(), ""));
                    continue;
                }
                if (!item.isObject()) {
                    continue;
                }
                String content = textOf(item, "text", "content");
                if (content.isBlank()) {
                    continue;
                }
                drafts.add(new SuggestionDraft(content, textOf(item, "section", "heading")));
            }
            return drafts;
        } catch (JsonProcessingException exception) {
            log.debug("AI 灵感不是合法 JSON，尝试按行解析");
            return List.of();
        }
    }

    private static String textOf(JsonNode item, String first, String second) {
        JsonNode value = item.get(first);
        if (value == null || value.isNull()) {
            value = item.get(second);
        }
        return value == null || value.isNull() ? "" : value.asText();
    }

    private List<SuggestionDraft> parseLines(String raw) {
        if (raw == null) {
            return List.of();
        }
        List<SuggestionDraft> drafts = new ArrayList<>();
        for (String line : raw.split("\\r?\\n")) {
            if (!line.isBlank()) {
                drafts.add(new SuggestionDraft(line, ""));
            }
        }
        return drafts;
    }

    private String resolveSection(String section, List<String> headings) {
        if (section == null || section.isBlank() || headings.isEmpty()) {
            return null;
        }
        String normalized = normalizeHeading(section);
        for (String heading : headings) {
            if (normalizeHeading(heading).equals(normalized)) {
                return heading;
            }
        }
        String candidate = null;
        int matches = 0;
        for (String heading : headings) {
            String normalizedHeading = normalizeHeading(heading);
            if (normalizedHeading.contains(normalized) || normalized.contains(normalizedHeading)) {
                candidate = heading;
                matches++;
            }
        }
        return matches == 1 ? candidate : null;
    }

    private List<String> normalizeHeadings(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<String> headings = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String heading : raw) {
            if (heading == null) {
                continue;
            }
            String display = heading.trim().replaceFirst("^#+\\s*", "").replaceAll("\\s+", " ");
            if (display.isEmpty()) {
                continue;
            }
            if (seen.add(normalizeHeading(display))) {
                headings.add(display);
            }
            if (headings.size() >= MAX_HEADINGS) {
                break;
            }
        }
        return headings;
    }

    private static String normalizeHeading(String value) {
        if (value == null) {
            return "";
        }
        return value.trim().replaceFirst("^#+\\s*", "").replaceAll("\\s+", " ")
            .toLowerCase(Locale.ROOT);
    }

    private static String cleanSuggestion(String value) {
        String text = value == null ? "" : value.trim();
        // 只移除列表符号；不要误伤 Markdown 加粗开头的 ** 标记。
        text = text.replaceFirst("^[-•]\\s*", "");
        text = text.replaceFirst("^\\*\\s+", "");
        text = text.replaceFirst("^\\d+[.、)]\\s*", "");
        text = text.replaceFirst("^\"|\"$", "");
        text = text.replaceAll("\\s+", " ").trim();
        return text.length() > MAX_SUGGESTION_LENGTH ? text.substring(0, MAX_SUGGESTION_LENGTH) + "…" : text;
    }

    private static String truncate(String value) {
        return value.length() > MAX_CONTENT_LENGTH ? value.substring(0, MAX_CONTENT_LENGTH) : value;
    }

    private record SuggestionDraft(String text, String section) {
    }
}
