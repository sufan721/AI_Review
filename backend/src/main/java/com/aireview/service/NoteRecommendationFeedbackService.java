package com.aireview.service;

import com.aireview.common.BusinessException;
import com.aireview.common.ResultCode;
import com.aireview.dto.RecommendationFeedbackRequest;
import com.aireview.dto.SectionPreference;
import com.aireview.entity.NoteRecommendationEvent;
import com.aireview.mapper.NoteRecommendationEventMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 推荐行为采集与特征计算：
 *
 * <ul>
 *   <li>采集：把用户对推荐的操作（曝光 / 查看 / 添加 / 换一批）落库；</li>
 *   <li>特征：按用户聚合近期「添加」行为，得到各小节的插入偏好，供下次生成参考。</li>
 * </ul>
 *
 * <p>属于旁路能力：写库失败只记日志，绝不影响推荐主链路。特征计算用最近 N 天的窗口，
 * 反馈不足时返回空列表，避免把零星点击误判为稳定偏好。
 */
@Service
public class NoteRecommendationFeedbackService {
    private static final Logger log = LoggerFactory.getLogger(NoteRecommendationFeedbackService.class);

    public static final String ACTION_SHOWN = "SHOWN";
    public static final String ACTION_VIEWED = "VIEWED";
    public static final String ACTION_INSERTED = "INSERTED";
    public static final String ACTION_REFRESH = "REFRESH";

    private static final Set<String> ALLOWED_ACTIONS =
        Set.of(ACTION_SHOWN, ACTION_VIEWED, ACTION_INSERTED, ACTION_REFRESH);
    private static final int MAX_TEXT_LENGTH = 500;
    private static final int MAX_SECTION_LENGTH = 255;
    /** 参与特征计算的窗口：最近 N 天内的「添加」。 */
    private static final int PREFERENCE_WINDOW_DAYS = 7;
    /** 同一个小节至少积累多少次「添加」才作为偏好喂回推荐，避免把零星点击误判为稳定偏好。 */
    private static final int MIN_INSERTED_PER_SECTION = 2;
    private static final int MAX_PREFERENCES = 5;

    private final NoteRecommendationEventMapper mapper;

    public NoteRecommendationFeedbackService(NoteRecommendationEventMapper mapper) {
        this.mapper = mapper;
    }

    /** 写入一条推荐行为；写库失败只记日志，不向上抛。 */
    public void record(long userId, RecommendationFeedbackRequest request) {
        String action = normalizeAction(request.action());
        try {
            NoteRecommendationEvent event = new NoteRecommendationEvent();
            event.setUserId(userId);
            event.setNoteId(request.noteId());
            event.setSection(truncate(request.section(), MAX_SECTION_LENGTH));
            event.setSuggestionText(truncate(request.suggestionText(), MAX_TEXT_LENGTH));
            event.setAction(action);
            event.setCreatedAt(LocalDateTime.now());
            mapper.insert(event);
        } catch (RuntimeException exception) {
            log.warn("推荐行为记录失败 userId={} action={}: {}", userId, action, exception.getMessage());
        }
    }

    /** 用户近期各小节的「添加」偏好，只保留达到单小节次数门槛的项，按次数降序，最多取前 {@link #MAX_PREFERENCES} 个。 */
    public List<SectionPreference> applicablePreferences(long userId) {
        return loadInsertPreferences(userId).stream()
            .filter(preference -> preference.insertCount() >= MIN_INSERTED_PER_SECTION)
            .limit(MAX_PREFERENCES)
            .toList();
    }

    /** 最近 {@link #PREFERENCE_WINDOW_DAYS} 天内的插入偏好完整汇总，按次数降序，最多取前 {@link #MAX_PREFERENCES} 个。 */
    public List<SectionPreference> preferenceSummary(long userId) {
        return loadInsertPreferences(userId).stream()
            .limit(MAX_PREFERENCES)
            .toList();
    }

    /** 按最近窗口内的「添加」事件聚合各小节次数；查询失败按“暂无偏好”降级。 */
    private List<SectionPreference> loadInsertPreferences(long userId) {
        LocalDateTime since = LocalDateTime.now().minusDays(PREFERENCE_WINDOW_DAYS);
        List<NoteRecommendationEvent> events;
        try {
            events = mapper.selectList(Wrappers.<NoteRecommendationEvent>lambdaQuery()
                .eq(NoteRecommendationEvent::getUserId, userId)
                .eq(NoteRecommendationEvent::getAction, ACTION_INSERTED)
                .ge(NoteRecommendationEvent::getCreatedAt, since));
        } catch (RuntimeException exception) {
            log.warn("推荐偏好聚合失败 userId={}: {}", userId, exception.getMessage());
            return List.of();
        }
        Map<String, Long> counts = events.stream()
            .collect(Collectors.groupingBy(event -> sectionKey(event.getSection()), Collectors.counting()));
        return counts.entrySet().stream()
            .sorted(Map.Entry.<String, Long>comparingByValue().reversed()
                .thenComparing(Map.Entry.<String, Long>comparingByKey()))
            .map(entry -> new SectionPreference(entry.getKey(), entry.getValue().intValue()))
            .toList();
    }

    private String normalizeAction(String action) {
        if (action == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "行为类型不能为空");
        }
        String normalized = action.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_ACTIONS.contains(normalized)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "不支持的行为类型: " + action);
        }
        return normalized;
    }

    private static String sectionKey(String section) {
        if (section == null || section.isBlank()) {
            return "笔记末尾";
        }
        return section.trim();
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() > max ? value.substring(0, max) : value;
    }
}
