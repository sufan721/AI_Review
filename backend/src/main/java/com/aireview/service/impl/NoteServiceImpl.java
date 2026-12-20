package com.aireview.service.impl;

import com.aireview.common.BusinessException;
import com.aireview.common.PageResult;
import com.aireview.common.ResultCode;
import com.aireview.dto.NoteCreateRequest;
import com.aireview.dto.NoteQueryRequest;
import com.aireview.dto.NoteSummaryVO;
import com.aireview.dto.NoteUpdateRequest;
import com.aireview.dto.NoteVO;
import com.aireview.entity.Note;
import com.aireview.index.IndexingService;
import com.aireview.index.ResourceType;
import com.aireview.mapper.NoteMapper;
import com.aireview.mapper.NoteTombstoneMapper;
import com.aireview.search.NoteSearchPage;
import com.aireview.search.NoteSearchService;
import com.aireview.security.OwnershipService;
import com.aireview.service.KnowledgeBaseService;
import com.aireview.service.NoteService;
import com.aireview.util.TransactionSynchronizationExecutor;
import com.aireview.util.UserContext;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NoteServiceImpl implements NoteService {
    /** 未索引：新建笔记的初始状态，正文变更后也会回到此状态，等待用户手动索引（Milvus 语义，与 ES 无关）。 */
    private static final String INDEX_STATUS_PENDING = "PENDING";

    private final NoteMapper noteMapper;
    private final IndexingService indexingService;
    private final KnowledgeBaseService knowledgeBaseService;
    private final OwnershipService ownershipService;
    private final NoteSearchService noteSearchService;
    private final NoteTombstoneMapper tombstoneMapper;
    private final TransactionSynchronizationExecutor transactionSync;

    public NoteServiceImpl(NoteMapper noteMapper, IndexingService indexingService,
        KnowledgeBaseService knowledgeBaseService, OwnershipService ownershipService,
        NoteSearchService noteSearchService, NoteTombstoneMapper tombstoneMapper,
        TransactionSynchronizationExecutor transactionSync) {
        this.noteMapper = noteMapper;
        this.indexingService = indexingService;
        this.knowledgeBaseService = knowledgeBaseService;
        this.ownershipService = ownershipService;
        this.noteSearchService = noteSearchService;
        this.tombstoneMapper = tombstoneMapper;
        this.transactionSync = transactionSync;
    }

    @Override
    public PageResult<NoteSummaryVO> list(NoteQueryRequest query) {
        if (query.keyword() != null && !query.keyword().isBlank()) {
            return searchByKeyword(query);
        }
        long pageNo = query.pageOrDefault();
        long size = query.sizeOrDefault();
        LambdaQueryWrapper<Note> wrapper = Wrappers.<Note>lambdaQuery()
            .eq(Note::getUserId, UserContext.require())
            .eq(query.isArchived() != null, Note::getIsArchived, query.isArchived())
            .eq(query.isPinned() != null, Note::getIsPinned, query.isPinned())
            // 置顶优先，其次按最近更新
            .orderByDesc(Note::getIsPinned)
            .orderByDesc(Note::getUpdatedAt);

        Page<Note> result = noteMapper.selectPage(new Page<>(pageNo, size), wrapper);
        List<NoteSummaryVO> records = result.getRecords().stream().map(this::toSummary).toList();
        return PageResult.of(records, result.getTotal(), pageNo, size);
    }

    /** 关键词全文搜索：ES 只负责按当前用户命中排序，最终以 MySQL 回查结果为准。 */
    private PageResult<NoteSummaryVO> searchByKeyword(NoteQueryRequest query) {
        long pageNo = query.pageOrDefault();
        long size = query.sizeOrDefault();
        Long userId = UserContext.require();
        NoteSearchPage result = noteSearchService.search(userId, query.keyword().trim(),
            query.isPinned(), query.isArchived(), pageNo, size);
        if (result.noteIds().isEmpty()) {
            return PageResult.of(List.of(), result.total(), pageNo, size);
        }
        // 只按 (noteId, 当前 userId) 回查，绝不用 loadOwned()（它允许管理员跨用户读）
        List<Note> notes = noteMapper.selectList(Wrappers.<Note>lambdaQuery()
            .in(Note::getId, result.noteIds())
            .eq(Note::getUserId, userId));
        Map<Long, Note> byId = notes.stream().collect(Collectors.toMap(Note::getId, n -> n));
        List<NoteSummaryVO> records = new ArrayList<>(result.noteIds().size());
        for (Long id : result.noteIds()) {
            Note note = byId.get(id);
            if (note == null) {
                continue; // 已删除 / 陈旧命中
            }
            // 归档/置顶以 MySQL 当前值为准，剔除同步滞后导致的陈旧命中
            if (query.isArchived() != null && !Objects.equals(note.getIsArchived(), query.isArchived())) {
                continue;
            }
            if (query.isPinned() != null && !Objects.equals(note.getIsPinned(), query.isPinned())) {
                continue;
            }
            records.add(toSummary(note, result.highlights().get(id)));
        }
        return PageResult.of(records, result.total(), pageNo, size);
    }

    // 项目搭建与数据持久化--12、全文检索--1：创建笔记时提交数据库后再同步搜索索引。
    @Override
    @Transactional
    public NoteVO create(NoteCreateRequest request) {
        Note note = new Note();
        note.setUserId(UserContext.require());
        note.setTitle(normalizeTitle(request.title()));
        note.setContent(request.content() == null ? "" : request.content());
        note.setSearchVersion(1L);
        noteMapper.insert(note);
        // MySQL 重启后 AUTO_INCREMENT 会回退到 max(id)+1，被删过的 id 可能被新笔记复用；
        // 若该 id 还留着历史 tombstone，初始版本 1 会被 ES 的版本守卫拒绝，笔记将永远搜不到。
        // 这里把新笔记的起点版本抬到历史墓碑之上，保证「新笔记」在检索副本里一定可见。
        Long staleVersion = tombstoneMapper.findVersion(note.getId());
        if (staleVersion != null && staleVersion >= note.getSearchVersion()) {
            long bumped = staleVersion + 1;
            noteMapper.bumpSearchVersion(note.getId(), bumped);
            note.setSearchVersion(bumped);
        }
        // 笔记不自动进 Milvus（保持 PENDING）；事务提交后同步全文搜索副本。
        Note fresh = noteMapper.selectById(note.getId());
        transactionSync.afterCommit(() -> noteSearchService.upsert(fresh));
        return toVO(fresh);
    }

    @Override
    public NoteVO detail(Long id) {
        return toVO(loadOwned(id));
    }

    @Override
    public NoteVO update(Long id, NoteUpdateRequest request) {
        Note note = loadOwned(id);
        String content = request.content() == null ? "" : request.content();
        boolean contentChanged = !Objects.equals(note.getContent(), content);
        note.setTitle(normalizeTitle(request.title()));
        if (contentChanged) {
            note.setContent(content);
            note.setContentVersion(note.getContentVersion() + 1);
            note.setIndexStatus(INDEX_STATUS_PENDING);
        }
        // 置空时间戳，让数据库的 ON UPDATE CURRENT_TIMESTAMP 生效而不是写回旧值
        note.setCreatedAt(null);
        note.setUpdatedAt(null);
        if (noteMapper.updateById(note) == 0) {
            throw new BusinessException(ResultCode.CONFLICT);
        }
        if (contentChanged) {
            // 旧切片与向量已过期，先清掉并置回未索引；是否重建交给用户手动选择（Milvus）
            indexingService.deleteResource(ResourceType.NOTE, id);
        }
        Note fresh = noteMapper.selectById(id);
        noteSearchService.upsert(fresh);
        return toVO(fresh);
    }

    @Override
    @Transactional
    public void delete(Long id) {
        // 行锁下读取权威版本，删除版本 = 锁定版本 + 1（任何内容版本都 ≤ 锁定版本）
        Note note = lockOwnedForUpdate(id);
        final long tombstoneVersion = (note.getSearchVersion() == null ? 1L : note.getSearchVersion()) + 1;
        noteMapper.deleteById(note.getId());
        knowledgeBaseService.deleteResourceAssociations(ResourceType.NOTE, id);
        indexingService.deleteResource(ResourceType.NOTE, id);
        // 删除版本账本与删除同事务原子提交，ES 不可用也不丢
        tombstoneMapper.upsert(note.getId(), tombstoneVersion);
        // 提交后写 ES tombstone；回调只携带局部变量，不重读已删行
        transactionSync.afterCommit(() -> noteSearchService.delete(id, tombstoneVersion));
    }

    @Override
    public NoteVO reindex(Long id) {
        loadOwned(id);
        indexingService.reindex(ResourceType.NOTE, id);
        return toVO(noteMapper.selectById(id));
    }

    @Override
    public NoteVO togglePinned(Long id) {
        return mutate(id, note -> note.setIsPinned(!Boolean.TRUE.equals(note.getIsPinned())));
    }

    @Override
    public NoteVO toggleArchived(Long id) {
        return mutate(id, note -> note.setIsArchived(!Boolean.TRUE.equals(note.getIsArchived())));
    }

    /**
     * 按 id 锁定笔记行（FOR UPDATE）并做归属校验，供删除事务使用。
     * 语义与 {@link #loadOwned(Long)} 一致，但带行锁以拿到权威版本。
     */
    private Note lockOwnedForUpdate(Long id) {
        Long currentUserId = UserContext.require();
        Note note = noteMapper.selectByIdAndUserIdForUpdate(id, currentUserId);
        if (note != null) {
            return note;
        }
        if (ownershipService.isAdmin(currentUserId)) {
            Note any = noteMapper.selectByIdForUpdate(id);
            if (any == null) {
                throw new BusinessException(ResultCode.NOT_FOUND);
            }
            return any;
        }
        throw new BusinessException(ResultCode.FORBIDDEN);
    }

    /**
     * 按 id 取笔记：
     * <ul>
     *   <li>先按 (id, currentUser) 查，命中即 owner，直接返回；</li>
     *   <li>未命中时，若当前用户是实例管理员，按 id 越权取一条，取不到返回 404；</li>
     *   <li>非 owner 非 admin 一律 403，避免通过状态码探测他人资源是否存在。</li>
     * </ul>
     * 知识库内操作不经过本方法，继续走成员表语义。
     */
    private Note loadOwned(Long id) {
        Long currentUserId = UserContext.require();
        Note note = noteMapper.selectOne(Wrappers.<Note>lambdaQuery()
            .eq(Note::getId, id)
            .eq(Note::getUserId, currentUserId));
        if (note != null) {
            return note;
        }
        if (ownershipService.isAdmin(currentUserId)) {
            Note any = noteMapper.selectById(id);
            if (any == null) {
                throw new BusinessException(ResultCode.NOT_FOUND);
            }
            return any;
        }
        throw new BusinessException(ResultCode.FORBIDDEN);
    }

    private NoteVO mutate(Long id, Consumer<Note> mutation) {
        Note note = loadOwned(id);
        mutation.accept(note);
        // createdAt 置空，避免被旧值覆盖；updatedAt 显式写回读到的原值，
        // 否则数据库的 ON UPDATE CURRENT_TIMESTAMP 会把归档/置顶等状态变更误记为“最近修改”。
        note.setCreatedAt(null);
        if (noteMapper.updateById(note) == 0) {
            throw new BusinessException(ResultCode.CONFLICT);
        }
        Note fresh = noteMapper.selectById(id);
        noteSearchService.upsert(fresh);
        return toVO(fresh);
    }

    private String normalizeTitle(String title) {
        return title == null ? "" : title.trim();
    }

    private NoteSummaryVO toSummary(Note note) {
        return toSummary(note, null);
    }

    private NoteSummaryVO toSummary(Note note, String highlight) {
        return new NoteSummaryVO(note.getId(), note.getTitle(), note.getIsPinned(), note.getIsArchived(),
            note.getIndexStatus(), note.getIndexError(), note.getCreatedAt(), note.getUpdatedAt(), highlight);
    }

    private NoteVO toVO(Note note) {
        return new NoteVO(note.getId(), note.getTitle(), note.getContent(), note.getIsPinned(),
            note.getIsArchived(), note.getContentVersion(), note.getIndexStatus(), note.getIndexError(),
            note.getCreatedAt(), note.getUpdatedAt());
    }
}
