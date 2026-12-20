// 本类所在的包：Controller 层
// 笔记--后端：笔记 CRUD、置顶、归档、搜索和索引重建接口。
package com.aireview.controller;

// 分页结果包装类
import com.aireview.common.PageResult;
// 统一响应包装类
import com.aireview.common.Result;
// AI 建议入参 DTO
import com.aireview.dto.NoteAiSuggestionRequest;
// AI 建议出参 DTO
import com.aireview.dto.NoteAiSuggestionVO;
// 新建笔记入参 DTO
import com.aireview.dto.NoteCreateRequest;
// 笔记查询入参 DTO
import com.aireview.dto.NoteQueryRequest;
// 笔记摘要出参 DTO
import com.aireview.dto.NoteSummaryVO;
// 更新笔记入参 DTO
import com.aireview.dto.NoteUpdateRequest;
// 笔记详情出参 DTO
import com.aireview.dto.NoteVO;
// 推荐行为上报入参 DTO
import com.aireview.dto.RecommendationFeedbackRequest;
// 小节偏好出参 DTO
import com.aireview.dto.SectionPreference;
// 操作日志注解：记录增删改操作
import com.aireview.logging.OperationLog;
// AI 建议服务
import com.aireview.service.NoteAiSuggestionService;
// 推荐行为反馈服务
import com.aireview.service.NoteRecommendationFeedbackService;
// 笔记服务
import com.aireview.service.NoteService;
// 当前登录用户上下文
import com.aireview.util.UserContext;
// 参数校验注解
import jakarta.validation.Valid;
// 列表集合类型
import java.util.List;
// DELETE 请求映射
import org.springframework.web.bind.annotation.DeleteMapping;
// GET 请求映射
import org.springframework.web.bind.annotation.GetMapping;
// PATCH 请求映射
import org.springframework.web.bind.annotation.PatchMapping;
// 路径变量参数
import org.springframework.web.bind.annotation.PathVariable;
// POST 请求映射
import org.springframework.web.bind.annotation.PostMapping;
// PUT 请求映射
import org.springframework.web.bind.annotation.PutMapping;
// 请求体参数
import org.springframework.web.bind.annotation.RequestBody;
// 类级请求路径前缀
import org.springframework.web.bind.annotation.RequestMapping;
// REST 控制器注解
import org.springframework.web.bind.annotation.RestController;

/**
 * 笔记相关接口，含「实时推荐」：AI 建议生成、推荐行为上报与偏好查询。
 */
@RestController
// 所有接口统一前缀 /api/notes
@RequestMapping("/api/notes")
public class NoteController {
    // 笔记服务
    private final NoteService noteService;
    // AI 建议服务（实时推荐核心）
    private final NoteAiSuggestionService noteAiSuggestionService;
    // 推荐行为反馈服务（采集 + 偏好）
    private final NoteRecommendationFeedbackService noteRecommendationFeedbackService;

    // 构造器注入三个服务
    public NoteController(NoteService noteService, NoteAiSuggestionService noteAiSuggestionService,
        NoteRecommendationFeedbackService noteRecommendationFeedbackService) {
        this.noteService = noteService;
        this.noteAiSuggestionService = noteAiSuggestionService;
        this.noteRecommendationFeedbackService = noteRecommendationFeedbackService;
    }

    /** 笔记列表（分页 + 查询条件）。 */
    @GetMapping
    public Result<PageResult<NoteSummaryVO>> list(@Valid NoteQueryRequest query) {
        return Result.ok(noteService.list(query));
    }

    /** 笔记推荐--后端：根据当前笔记生成 AI 建议。 */
    @PostMapping("/ai-suggestions")
    public Result<List<NoteAiSuggestionVO>> aiSuggestions(@Valid @RequestBody NoteAiSuggestionRequest request) {
        // 从登录上下文取当前用户，调用 AI 建议服务
        return Result.ok(noteAiSuggestionService.suggest(UserContext.require(), request));
    }

    /** 上报一条推荐行为（查看 / 添加 / 换一批），用于行为采集与特征计算。 */
    @PostMapping("/recommendation-feedback")
    public Result<Void> recordRecommendationFeedback(@Valid @RequestBody RecommendationFeedbackRequest request) {
        // 记录行为（旁路写库，失败内部已兜底）
        noteRecommendationFeedbackService.record(UserContext.require(), request);
        return Result.ok();
    }

    /** 查询本人近期「添加」偏好，便于在界面验证特征实时计算的效果。 */
    @GetMapping("/recommendation-feedback/summary")
    public Result<List<SectionPreference>> recommendationPreferenceSummary() {
        // 返回达到门槛的偏好列表
        return Result.ok(noteRecommendationFeedbackService.applicablePreferences(UserContext.require()));
    }

    /** 新建笔记。 */
    @PostMapping
    @OperationLog(module = "笔记", action = "新建笔记")
    public Result<NoteVO> create(@Valid @RequestBody NoteCreateRequest request) {
        return Result.ok(noteService.create(request));
    }

    /** 笔记详情。 */
    @GetMapping("/{id}")
    public Result<NoteVO> detail(@PathVariable Long id) {
        return Result.ok(noteService.detail(id));
    }

    /** 更新笔记。 */
    @PutMapping("/{id}")
    @OperationLog(module = "笔记", action = "更新笔记")
    public Result<NoteVO> update(@PathVariable Long id, @Valid @RequestBody NoteUpdateRequest request) {
        return Result.ok(noteService.update(id, request));
    }

    /** 删除笔记。 */
    @DeleteMapping("/{id}")
    @OperationLog(module = "笔记", action = "删除笔记")
    public Result<Void> delete(@PathVariable Long id) {
        noteService.delete(id);
        return Result.ok(null);
    }

    /** 重建笔记搜索索引。 */
    @PostMapping("/{id}/reindex")
    @OperationLog(module = "笔记", action = "重建索引")
    public Result<NoteVO> reindex(@PathVariable Long id) {
        return Result.ok(noteService.reindex(id));
    }

    /** 置顶/取消置顶。 */
    @PatchMapping("/{id}/pin")
    @OperationLog(module = "笔记", action = "置顶/取消置顶")
    public Result<NoteVO> togglePinned(@PathVariable Long id) {
        return Result.ok(noteService.togglePinned(id));
    }

    /** 归档/取消归档。 */
    @PatchMapping("/{id}/archive")
    @OperationLog(module = "笔记", action = "归档/取消归档")
    public Result<NoteVO> toggleArchived(@PathVariable Long id) {
        return Result.ok(noteService.toggleArchived(id));
    }
}
