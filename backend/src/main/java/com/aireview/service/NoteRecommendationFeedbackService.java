// 本类所在的包：service 层
package com.aireview.service;

// 业务异常：非法行为类型时抛出
import com.aireview.common.BusinessException;
// 统一错误码：此处用到 BAD_REQUEST
import com.aireview.common.ResultCode;
// 推荐行为上报入参 DTO
import com.aireview.dto.RecommendationFeedbackRequest;
// 小节偏好出参 DTO
import com.aireview.dto.SectionPreference;
// 推荐行为事件实体
import com.aireview.entity.NoteRecommendationEvent;
// 推荐行为事件 Mapper
import com.aireview.mapper.NoteRecommendationEventMapper;
// MyBatis-Plus 条件构造器：聚合查询条件
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
// 本地日期时间：计算偏好窗口与事件时间
import java.time.LocalDateTime;
// 列表集合类型
import java.util.List;
// Locale：转大写时固定语言环境
import java.util.Locale;
// Map 集合类型
import java.util.Map;
// Set 集合类型：行为白名单
import java.util.Set;
// 流式收集器：按小节分组计数
import java.util.stream.Collectors;
// 日志门面
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
// Spring 服务组件注解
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
    // 日志对象
    private static final Logger log = LoggerFactory.getLogger(NoteRecommendationFeedbackService.class);

    // 行为类型常量：曝光
    public static final String ACTION_SHOWN = "SHOWN";
    // 行为类型常量：查看详情
    public static final String ACTION_VIEWED = "VIEWED";
    // 行为类型常量：添加
    public static final String ACTION_INSERTED = "INSERTED";
    // 行为类型常量：换一批
    public static final String ACTION_REFRESH = "REFRESH";

    // 允许的行为类型白名单（不信任前端任意值）
    private static final Set<String> ALLOWED_ACTIONS =
        Set.of(ACTION_SHOWN, ACTION_VIEWED, ACTION_INSERTED, ACTION_REFRESH);
    // 建议片段最大长度（超出截断）
    private static final int MAX_TEXT_LENGTH = 500;
    // 小节标题最大长度（超出截断）
    private static final int MAX_SECTION_LENGTH = 255;
    /** 参与特征计算的窗口：最近 N 天内的「添加」。 */
    private static final int PREFERENCE_WINDOW_DAYS = 7;
    /** 同一个小节至少积累多少次「添加」才作为偏好喂回推荐，避免把零星点击误判为稳定偏好。 */
    private static final int MIN_INSERTED_PER_SECTION = 2;
    // 偏好返回条数上限
    private static final int MAX_PREFERENCES = 5;

    // 推荐行为事件 Mapper
    private final NoteRecommendationEventMapper mapper;

    // 构造器注入 Mapper
    public NoteRecommendationFeedbackService(NoteRecommendationEventMapper mapper) {
        this.mapper = mapper;
    }

    /** 写入一条推荐行为；写库失败只记日志，不向上抛。 */
    // 数据大屏与实时推荐--2：采集并保存推荐行为。
    public void record(long userId, RecommendationFeedbackRequest request) {
        // 先归一化并校验行为类型（非法直接抛 400，不落库）
        String action = normalizeAction(request.action());
        try {
            // 组装事件实体
            NoteRecommendationEvent event = new NoteRecommendationEvent();
            event.setUserId(userId);
            event.setNoteId(request.noteId());
            // 小节标题截断到上限
            event.setSection(truncate(request.section(), MAX_SECTION_LENGTH));
            // 建议片段截断到上限
            event.setSuggestionText(truncate(request.suggestionText(), MAX_TEXT_LENGTH));
            event.setAction(action);
            // 事件时间取当前时刻
            event.setCreatedAt(LocalDateTime.now());
            // 落库
            mapper.insert(event);
        } catch (RuntimeException exception) {
            // 写库失败只记日志，旁路能力不阻断主流程
            log.warn("推荐行为记录失败 userId={} action={}: {}", userId, action, exception.getMessage());
        }
    }

    /** 用户近期各小节的「添加」偏好，只保留达到单小节次数门槛的项，按次数降序，最多取前 {@link #MAX_PREFERENCES} 个。 */
    public List<SectionPreference> applicablePreferences(long userId) {
        // 加载近期偏好汇总后，过滤掉次数不足的项并截断
        return loadInsertPreferences(userId).stream()
            .filter(preference -> preference.insertCount() >= MIN_INSERTED_PER_SECTION)
            .limit(MAX_PREFERENCES)
            .toList();
    }

    /** 最近 {@link #PREFERENCE_WINDOW_DAYS} 天内的插入偏好完整汇总，按次数降序，最多取前 {@link #MAX_PREFERENCES} 个。 */
    public List<SectionPreference> preferenceSummary(long userId) {
        // 汇总查询（不过滤次数门槛），截断到上限
        return loadInsertPreferences(userId).stream()
            .limit(MAX_PREFERENCES)
            .toList();
    }

    /** 按最近窗口内的「添加」事件聚合各小节次数；查询失败按“暂无偏好”降级。 */
    // 数据大屏与实时推荐--3：按用户聚合近期插入行为生成偏好特征。
    private List<SectionPreference> loadInsertPreferences(long userId) {
        // 窗口起点：当前时间往前 PREFERENCE_WINDOW_DAYS 天
        LocalDateTime since = LocalDateTime.now().minusDays(PREFERENCE_WINDOW_DAYS);
        List<NoteRecommendationEvent> events;
        try {
            // 查该用户在窗口内、行为为 INSERTED 的事件
            events = mapper.selectList(Wrappers.<NoteRecommendationEvent>lambdaQuery()
                .eq(NoteRecommendationEvent::getUserId, userId)
                .eq(NoteRecommendationEvent::getAction, ACTION_INSERTED)
                .ge(NoteRecommendationEvent::getCreatedAt, since));
        } catch (RuntimeException exception) {
            // 查询失败按“暂无偏好”降级，返回空列表
            log.warn("推荐偏好聚合失败 userId={}: {}", userId, exception.getMessage());
            return List.of();
        }
        // 按小节（空串归为「笔记末尾」）分组计数
        Map<String, Long> counts = events.stream()
            .collect(Collectors.groupingBy(event -> sectionKey(event.getSection()), Collectors.counting()));
        // 次数降序、次数相同时按小节名升序，映射为 SectionPreference
        return counts.entrySet().stream()
            .sorted(Map.Entry.<String, Long>comparingByValue().reversed()
                .thenComparing(Map.Entry.<String, Long>comparingByKey()))
            .map(entry -> new SectionPreference(entry.getKey(), entry.getValue().intValue()))
            .toList();
    }

    // 行为类型归一化：去空格转大写，校验是否在白名单内
    private String normalizeAction(String action) {
        if (action == null) {
            // 空行为直接 400
            throw new BusinessException(ResultCode.BAD_REQUEST, "行为类型不能为空");
        }
        String normalized = action.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_ACTIONS.contains(normalized)) {
            // 不在白名单内同样 400
            throw new BusinessException(ResultCode.BAD_REQUEST, "不支持的行为类型: " + action);
        }
        return normalized;
    }

    // 小节 key：空/空白统一归为「笔记末尾」
    private static String sectionKey(String section) {
        if (section == null || section.isBlank()) {
            return "笔记末尾";
        }
        return section.trim();
    }

    // 字符串截断：超过 max 只保留前 max 个字符；null 返回空串
    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() > max ? value.substring(0, max) : value;
    }
}
