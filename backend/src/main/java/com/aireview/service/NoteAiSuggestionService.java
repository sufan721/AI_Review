// 本类所在的包：service 层
package com.aireview.service;

// 业务异常：上游模型不可用时抛出
import com.aireview.common.BusinessException;
// 统一错误码：此处用到 UPSTREAM_UNAVAILABLE
import com.aireview.common.ResultCode;
// AI 建议入参 DTO
import com.aireview.dto.NoteAiSuggestionRequest;
// AI 建议出参 DTO
import com.aireview.dto.NoteAiSuggestionVO;
// 相关笔记推荐入参 DTO（复用给 ES 推荐）
import com.aireview.dto.NoteRecommendationRequest;
// 相关笔记推荐出参 DTO
import com.aireview.dto.NoteRecommendationVO;
// 推荐行为上报入参 DTO（曝光采集用）
import com.aireview.dto.RecommendationFeedbackRequest;
// 小节偏好出参 DTO
import com.aireview.dto.SectionPreference;
// 索引异常：模型调用失败的类型
import com.aireview.index.IndexingException;
// 模型客户端提供者：统一的模型调用入口
import com.aireview.index.ModelClientProvider;
// ES 相关笔记推荐服务
import com.aireview.search.NoteRecommendationService;
// JSON 处理异常：模型输出解析失败时捕获
import com.fasterxml.jackson.core.JsonProcessingException;
// Jackson 树节点：解析模型返回的 JSON 数组
import com.fasterxml.jackson.databind.JsonNode;
// Jackson 对象映射器：解析 JSON
import com.fasterxml.jackson.databind.ObjectMapper;
// 可扩容列表
import java.util.ArrayList;
// HashSet：建议文本去重
import java.util.HashSet;
// 列表集合类型
import java.util.List;
// Locale：转小写时固定语言环境
import java.util.Locale;
// Set 集合类型：去重
import java.util.Set;
// 日志门面
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
// Spring 服务组件注解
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
    // 日志对象
    private static final Logger log = LoggerFactory.getLogger(NoteAiSuggestionService.class);

    // 文本最短长度：太短不生成
    private static final int MIN_TEXT_LENGTH = 4;
    // 参与生成的正文最大长度（超出截断）
    private static final int MAX_CONTENT_LENGTH = 1500;
    // 单条建议最大长度
    private static final int MAX_SUGGESTION_LENGTH = 160;
    // 小节数量上限
    private static final int MAX_HEADINGS = 60;
    // 相关旧笔记引用条数上限
    private static final int REFERENCE_LIMIT = 3;

    // 系统提示词：约束模型只输出 JSON 数组，section 只能从可用小节里选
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

    // 模型客户端提供者
    private final ModelClientProvider modelClientProvider;
    // ES 相关笔记推荐服务（提供参考旧笔记）
    private final NoteRecommendationService noteRecommendationService;
    // 推荐行为反馈服务（偏好特征 + 曝光采集）
    private final NoteRecommendationFeedbackService noteRecommendationFeedbackService;
    // JSON 解析器
    private final ObjectMapper objectMapper;

    // 构造器注入依赖
    public NoteAiSuggestionService(ModelClientProvider modelClientProvider,
        NoteRecommendationService noteRecommendationService,
        NoteRecommendationFeedbackService noteRecommendationFeedbackService, ObjectMapper objectMapper) {
        this.modelClientProvider = modelClientProvider;
        this.noteRecommendationService = noteRecommendationService;
        this.noteRecommendationFeedbackService = noteRecommendationFeedbackService;
        this.objectMapper = objectMapper;
    }

    // 对外入口：根据用户与请求生成 AI 建议列表
    public List<NoteAiSuggestionVO> suggest(long userId, NoteAiSuggestionRequest request) {
        // 请求为空直接返回空列表
        if (request == null) {
            return List.of();
        }
        // 标题与正文去首尾空格，空值按空串处理
        String title = request.title() == null ? "" : request.title().trim();
        String content = request.content() == null ? "" : request.content().trim();
        // 标题+正文太短不生成
        if ((title + content).length() < MIN_TEXT_LENGTH) {
            return List.of();
        }
        // 建议条数：夹在 1~5 之间（默认 5）
        int count = Math.max(1, Math.min(5, request.countOrDefault()));
        // 归一化前端传入的小节标题（去 #、去重、截断）
        List<String> headings = normalizeHeadings(request.headings());

        // 用 ES 找相关旧笔记作为生成参考（最多 3 条）
        List<NoteRecommendationVO> references = noteRecommendationService.recommend(userId,
            new NoteRecommendationRequest(request.noteId(), title, content, REFERENCE_LIMIT));

        // 特征实时计算：把用户近期最常「添加」的小节偏好带入本次生成，反馈不足时为空、不干预。
        List<SectionPreference> preferences = noteRecommendationFeedbackService.applicablePreferences(userId);

        // 组装用户提示词（含标题、正文、可用小节、偏好、参考旧笔记）
        String userPrompt = buildUserPrompt(title, content, references, headings, preferences);
        String raw;
        try {
            // 调用文本模型生成（SYSTEM_PROMPT 中 %d 替换为条数）
            raw = modelClientProvider.chatWithSystem(SYSTEM_PROMPT.formatted(count), userPrompt,
                ModelClientProvider.SCENE_CHAT);
        } catch (IndexingException exception) {
            // 上游模型失败：转成“推荐暂时不可用”的业务异常
            log.warn("AI 笔记建议生成失败: {}", exception.getMessage());
            throw new BusinessException(ResultCode.UPSTREAM_UNAVAILABLE, "推荐暂时不可用，请稍后重试");
        }
        // 解析模型输出为建议列表
        List<NoteAiSuggestionVO> suggestions = parseSuggestions(raw, count, headings);
        // 生成成功后逐条记录曝光行为（旁路，失败不阻断）
        recordShown(userId, request.noteId(), suggestions);
        return suggestions;
    }

    /** 曝光是行为采集的一环：生成成功后逐条落库，失败只记日志，不阻断返回。 */
    private void recordShown(long userId, Long noteId, List<NoteAiSuggestionVO> suggestions) {
        // 逐条建议记录 SHOWN 曝光
        for (NoteAiSuggestionVO suggestion : suggestions) {
            noteRecommendationFeedbackService.record(userId, new RecommendationFeedbackRequest(
                noteId, suggestion.section(), suggestion.text(), NoteRecommendationFeedbackService.ACTION_SHOWN));
        }
    }

    // 组装用户提示词
    private String buildUserPrompt(String title, String content, List<NoteRecommendationVO> references,
        List<String> headings, List<SectionPreference> preferences) {
        StringBuilder prompt = new StringBuilder();
        // 写入当前笔记标题
        prompt.append("当前笔记标题：").append(title).append("\n\n");
        // 写入截断后的正文
        prompt.append("当前笔记正文：\n").append(truncate(content)).append("\n");
        if (headings.isEmpty()) {
            // 没有小节时告知模型 section 一律填空
            prompt.append("\n当前笔记没有 Markdown 小节标题；所有 section 都填空字符串。\n");
        } else {
            // 有小节时逐条列出可用标题
            prompt.append("\n可用小节（section 只能从这里选）：\n");
            for (String heading : headings) {
                prompt.append("- ").append(heading).append("\n");
            }
        }
        if (!preferences.isEmpty()) {
            // 有偏好时把近期常插入的小节写进提示词，引导优先为它们生成
            prompt.append("\n用户近期更常把建议插入到这些小节（按次数）：\n");
            for (SectionPreference preference : preferences) {
                prompt.append("- ").append(preference.section())
                    .append("（").append(preference.insertCount()).append(" 次）\n");
            }
            prompt.append("若这些小节出现在“可用小节”中，请优先为它们生成建议；否则忽略。\n");
        }
        if (!references.isEmpty()) {
            // 有相关旧笔记时作为参考列出（标题 + 摘要）
            prompt.append("\n相关旧笔记（仅供参考）：\n");
            for (NoteRecommendationVO reference : references) {
                prompt.append("- ").append(reference.title()).append("：")
                    .append(reference.snippet()).append("\n");
            }
        }
        return prompt.toString();
    }

    // 解析模型输出：优先按 JSON 数组解析，失败再按行兜底，随后清洗去重并截断
    private List<NoteAiSuggestionVO> parseSuggestions(String raw, int count, List<String> headings) {
        List<SuggestionDraft> drafts = parseJsonItems(raw);
        if (drafts.isEmpty()) {
            // JSON 解析不出内容时按行兜底
            drafts = parseLines(raw);
        }
        List<NoteAiSuggestionVO> suggestions = new ArrayList<>();
        // 已见文本集合：用于去重
        Set<String> seen = new HashSet<>();
        for (SuggestionDraft draft : drafts) {
            // 清洗建议文本（去列表符号、去引号、压缩空白、截断）
            String text = cleanSuggestion(draft.text());
            if (text.isEmpty() || !seen.add(text)) {
                // 空文本或重复文本跳过
                continue;
            }
            // 校验并解析小节（找不到匹配时返回 null）
            String section = resolveSection(draft.section(), headings);
            suggestions.add(new NoteAiSuggestionVO(text, section));
            if (suggestions.size() >= count) {
                // 达到条数上限即停止
                break;
            }
        }
        return suggestions;
    }

    // 从模型输出里解析 JSON 数组，抽取 text/section 草稿
    private List<SuggestionDraft> parseJsonItems(String raw) {
        if (raw == null || raw.isBlank()) {
            // 空输入返回空
            return List.of();
        }
        // 去掉可能的 ```json 围栏，截取首个 [ 到最后一个 ]
        String text = raw.trim().replaceAll("^```(?:json)?\\s*", "").replaceAll("\\s*```$", "");
        int start = text.indexOf('[');
        int end = text.lastIndexOf(']');
        if (start >= 0 && end > start) {
            text = text.substring(start, end + 1);
        }
        try {
            JsonNode node = objectMapper.readTree(text);
            // 顶层是数组直接用；否则尝试取 suggestions 字段
            JsonNode array = node.isArray() ? node : node.path("suggestions");
            if (!array.isArray()) {
                return List.of();
            }
            List<SuggestionDraft> drafts = new ArrayList<>();
            for (JsonNode item : array) {
                // 数组元素是纯字符串时作为 text、section 为空
                if (item.isTextual() && !item.asText().isBlank()) {
                    drafts.add(new SuggestionDraft(item.asText(), ""));
                    continue;
                }
                // 非对象元素跳过
                if (!item.isObject()) {
                    continue;
                }
                // 取 text（兼容 content 字段）
                String content = textOf(item, "text", "content");
                if (content.isBlank()) {
                    continue;
                }
                // 取 section（兼容 heading 字段）
                drafts.add(new SuggestionDraft(content, textOf(item, "section", "heading")));
            }
            return drafts;
        } catch (JsonProcessingException exception) {
            // JSON 非法：交给调用方走按行兜底
            log.debug("AI 灵感不是合法 JSON，尝试按行解析");
            return List.of();
        }
    }

    // 从对象节点里取字段值：优先 first，缺失再取 second
    private static String textOf(JsonNode item, String first, String second) {
        JsonNode value = item.get(first);
        if (value == null || value.isNull()) {
            value = item.get(second);
        }
        return value == null || value.isNull() ? "" : value.asText();
    }

    // 按行兜底解析：每一非空行作为一条建议（section 为空）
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

    // 解析模型给出的小节：必须在可用小节里精确匹配或唯一模糊匹配，否则返回 null
    private String resolveSection(String section, List<String> headings) {
        if (section == null || section.isBlank() || headings.isEmpty()) {
            // 空小节或没有可用小节时无归属
            return null;
        }
        String normalized = normalizeHeading(section);
        // 先做精确匹配（忽略 #、空白、大小写）
        for (String heading : headings) {
            if (normalizeHeading(heading).equals(normalized)) {
                return heading;
            }
        }
        // 精确不中再做包含匹配，只有唯一命中才采纳，避免歧义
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

    // 归一化前端传入的小节列表：去 #、压缩空白、去重、截断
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
            // 去掉标题前的 # 号，压缩连续空白
            String display = heading.trim().replaceFirst("^#+\\s*", "").replaceAll("\\s+", " ");
            if (display.isEmpty()) {
                continue;
            }
            // 归一化后去重
            if (seen.add(normalizeHeading(display))) {
                headings.add(display);
            }
            if (headings.size() >= MAX_HEADINGS) {
                break;
            }
        }
        return headings;
    }

    // 小节标题归一化：去 #、压缩空白、转小写（用于比较）
    private static String normalizeHeading(String value) {
        if (value == null) {
            return "";
        }
        return value.trim().replaceFirst("^#+\\s*", "").replaceAll("\\s+", " ")
            .toLowerCase(Locale.ROOT);
    }

    // 清洗单条建议文本：去列表符号/引号、压缩空白、截断
    private static String cleanSuggestion(String value) {
        String text = value == null ? "" : value.trim();
        // 只移除列表符号；不要误伤 Markdown 加粗开头的 ** 标记。
        text = text.replaceFirst("^[-•]\\s*", "");
        text = text.replaceFirst("^\\*\\s+", "");
        text = text.replaceFirst("^\\d+[.、)]\\s*", "");
        text = text.replaceFirst("^\"|\"$", "");
        text = text.replaceAll("\\s+", " ").trim();
        // 超出上限截断并加省略号
        return text.length() > MAX_SUGGESTION_LENGTH ? text.substring(0, MAX_SUGGESTION_LENGTH) + "…" : text;
    }

    // 正文截断：超出 MAX_CONTENT_LENGTH 只取前部分
    private static String truncate(String value) {
        return value.length() > MAX_CONTENT_LENGTH ? value.substring(0, MAX_CONTENT_LENGTH) : value;
    }

    // 解析中间产物：一条建议草稿（文本 + 原始小节）
    private record SuggestionDraft(String text, String section) {
    }
}
