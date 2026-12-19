package com.aireview.controller;

import com.aireview.common.PageResult;
import com.aireview.common.Result;
import com.aireview.dto.NoteAiSuggestionRequest;
import com.aireview.dto.NoteAiSuggestionVO;
import com.aireview.dto.NoteCreateRequest;
import com.aireview.dto.NoteQueryRequest;
import com.aireview.dto.NoteSummaryVO;
import com.aireview.dto.NoteUpdateRequest;
import com.aireview.dto.NoteVO;
import com.aireview.dto.RecommendationFeedbackRequest;
import com.aireview.dto.SectionPreference;
import com.aireview.logging.OperationLog;
import com.aireview.service.NoteAiSuggestionService;
import com.aireview.service.NoteRecommendationFeedbackService;
import com.aireview.service.NoteService;
import com.aireview.util.UserContext;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/notes")
public class NoteController {
    private final NoteService noteService;
    private final NoteAiSuggestionService noteAiSuggestionService;
    private final NoteRecommendationFeedbackService noteRecommendationFeedbackService;

    public NoteController(NoteService noteService, NoteAiSuggestionService noteAiSuggestionService,
        NoteRecommendationFeedbackService noteRecommendationFeedbackService) {
        this.noteService = noteService;
        this.noteAiSuggestionService = noteAiSuggestionService;
        this.noteRecommendationFeedbackService = noteRecommendationFeedbackService;
    }

    @GetMapping
    public Result<PageResult<NoteSummaryVO>> list(@Valid NoteQueryRequest query) {
        return Result.ok(noteService.list(query));
    }

    @PostMapping("/ai-suggestions")
    public Result<List<NoteAiSuggestionVO>> aiSuggestions(@Valid @RequestBody NoteAiSuggestionRequest request) {
        return Result.ok(noteAiSuggestionService.suggest(UserContext.require(), request));
    }

    /** 上报一条推荐行为（查看 / 添加 / 换一批），用于行为采集与特征计算。 */
    @PostMapping("/recommendation-feedback")
    public Result<Void> recordRecommendationFeedback(@Valid @RequestBody RecommendationFeedbackRequest request) {
        noteRecommendationFeedbackService.record(UserContext.require(), request);
        return Result.ok();
    }

    /** 查询本人近期「添加」偏好，便于在界面验证特征实时计算的效果。 */
    @GetMapping("/recommendation-feedback/summary")
    public Result<List<SectionPreference>> recommendationPreferenceSummary() {
        return Result.ok(noteRecommendationFeedbackService.applicablePreferences(UserContext.require()));
    }

    @PostMapping
    @OperationLog(module = "笔记", action = "新建笔记")
    public Result<NoteVO> create(@Valid @RequestBody NoteCreateRequest request) {
        return Result.ok(noteService.create(request));
    }

    @GetMapping("/{id}")
    public Result<NoteVO> detail(@PathVariable Long id) {
        return Result.ok(noteService.detail(id));
    }

    @PutMapping("/{id}")
    @OperationLog(module = "笔记", action = "更新笔记")
    public Result<NoteVO> update(@PathVariable Long id, @Valid @RequestBody NoteUpdateRequest request) {
        return Result.ok(noteService.update(id, request));
    }

    @DeleteMapping("/{id}")
    @OperationLog(module = "笔记", action = "删除笔记")
    public Result<Void> delete(@PathVariable Long id) {
        noteService.delete(id);
        return Result.ok(null);
    }

    @PostMapping("/{id}/reindex")
    @OperationLog(module = "笔记", action = "重建索引")
    public Result<NoteVO> reindex(@PathVariable Long id) {
        return Result.ok(noteService.reindex(id));
    }

    @PatchMapping("/{id}/pin")
    @OperationLog(module = "笔记", action = "置顶/取消置顶")
    public Result<NoteVO> togglePinned(@PathVariable Long id) {
        return Result.ok(noteService.togglePinned(id));
    }

    @PatchMapping("/{id}/archive")
    @OperationLog(module = "笔记", action = "归档/取消归档")
    public Result<NoteVO> toggleArchived(@PathVariable Long id) {
        return Result.ok(noteService.toggleArchived(id));
    }
}
