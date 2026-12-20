package com.aireview.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.Result;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch._types.query_dsl.TextQueryType;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.UpdateResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.json.JsonData;
import com.aireview.entity.Note;
import com.aireview.mapper.NoteMapper;
import com.aireview.mapper.NoteTombstoneMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.io.IOException;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

/**
 * 笔记关键词全文搜索：ES 是可重建副本，MySQL 是主数据源。
 * 所有写入口统一用「版本化 tombstone + 仅更高版本覆盖」的 scripted upsert，
 * 内容与删除标记都按 {@code searchVersion} 比较，只有更高版本状态才能覆盖。
 */
@Service
public class NoteSearchService {
    private static final Logger log = LoggerFactory.getLogger(NoteSearchService.class);

    private static final int BATCH_SIZE = 500;

    private final ElasticsearchClient client;
    private final NoteSearchProperties properties;
    private final NoteMapper noteMapper;
    private final NoteTombstoneMapper tombstoneMapper;

    public NoteSearchService(ElasticsearchClient client, NoteSearchProperties properties,
        NoteMapper noteMapper, NoteTombstoneMapper tombstoneMapper) {
        this.client = client;
        this.properties = properties;
        this.noteMapper = noteMapper;
        this.tombstoneMapper = tombstoneMapper;
    }

    public void ensureIndex() {
        try {
            if (client.indices().exists(e -> e.index(properties.indexName())).value()) return;
            // 全文检索--3：标题和正文使用 IK 分词器。
            client.indices().create(c -> c.index(properties.indexName()).settings(s -> s.numberOfShards("1"))
                .mappings(m -> m.properties("noteId", p -> p.long_(l -> l))
                    .properties("userId", p -> p.long_(l -> l))
                    .properties("title", p -> p.text(t -> t.analyzer("ik_max_word")))
                    .properties("content", p -> p.text(t -> t.analyzer("ik_max_word")))
                    .properties("isPinned", p -> p.boolean_(b -> b))
                    .properties("isArchived", p -> p.boolean_(b -> b))
                    .properties("searchVersion", p -> p.long_(l -> l))
                    .properties("deleted", p -> p.boolean_(b -> b))
                    .properties("updatedAt", p -> p.date(d -> d))));
        } catch (Exception e) {
            // ES 不可用不破坏 MySQL 主链路，只记日志，靠全量重建兜底
            log.warn("Elasticsearch 索引检查/创建失败", e);
        }
    }

    public void upsert(Note note) {
        ensureIndex();
        upsert(toDoc(note));
    }

    /** 写删除标记（tombstone）。version 由删除事务内的锁定版本 + 1 产生。 */
    public void delete(long noteId, long version) {
        ensureIndex();
        upsert(new NoteSearchDoc(noteId, 0, "", "", false, false, version, true, null));
    }

    private void upsert(NoteSearchDoc doc) {
        try {
            writeVersioned(doc);
        } catch (IOException | RuntimeException e) {
            log.warn("Elasticsearch 笔记同步失败 noteId={}, operation={}", doc.noteId(), doc.deleted() ? "delete" : "upsert", e);
        }
    }

    private UpdateResponse<NoteSearchDoc> writeVersioned(NoteSearchDoc doc) throws IOException {
        return client.update(u -> u.index(properties.indexName()).id(String.valueOf(doc.noteId()))
            .script(s -> s.inline(i -> i.lang("painless")
                .source("if (ctx._source == null || params.doc.searchVersion > ctx._source.searchVersion) { ctx._source = params.doc; } else { ctx.op = 'noop'; }")
                .params("doc", JsonData.of(doc))))
            .upsert(doc), NoteSearchDoc.class);
    }

    /**
     * 运维重建专用：以 MySQL 为准无条件覆盖 ES 文档，绕过「只允许更高版本覆盖」守卫。
     *
     * <p>数据库被重置/快照回滚后，ES 里可能残留更高版本的 tombstone，正常 upsert 会因版本
     * 比较被 noop，导致重建也修不好；全量重建是管理员显式触发、以 DB 为唯一事实来源的场景，
     * 必须能覆盖旧副本，否则搜索会永久缺失这些笔记。
     */
    private void indexForce(NoteSearchDoc doc) {
        try {
            client.index(i -> i.index(properties.indexName()).id(String.valueOf(doc.noteId()))
                .document(doc));
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("Elasticsearch 笔记重建写入失败 noteId=" + doc.noteId(), e);
        }
    }

    public NoteSearchPage search(long userId, String keyword, Boolean pinned, Boolean archived, long page, long size) {
        try {
            ensureIndex();
            List<Query> filters = new ArrayList<>();
            filters.add(Query.of(q -> q.term(t -> t.field("userId").value(FieldValue.of(userId)))));
            filters.add(Query.of(q -> q.term(t -> t.field("deleted").value(false))));
            if (pinned != null) filters.add(Query.of(q -> q.term(t -> t.field("isPinned").value(pinned))));
            if (archived != null) filters.add(Query.of(q -> q.term(t -> t.field("isArchived").value(archived))));
            // 短语匹配：要求关键词的每个 IK 词元连续出现，避免单字（如“层”）误命中无关笔记
            // 全文检索--4：短语匹配，标题权重高于正文。
            Query query = Query.of(q -> q.bool(b -> b.must(m -> m.multiMatch(mm -> mm.query(keyword)
                .fields("title^3", "content")
                .type(TextQueryType.Phrase))).filter(filters)));
            SearchResponse<NoteSearchDoc> response = client.search(s -> s.index(properties.indexName())
                .from(Math.toIntExact((page - 1) * size)).size(Math.toIntExact(size)).query(query)
                .highlight(h -> h.preTags("<mark>").postTags("</mark>")
                    .fields("title", f -> f.numberOfFragments(0))
                    .fields("content", f -> f.fragmentSize(120).numberOfFragments(1)))
                .trackTotalHits(t -> t.enabled(true)), NoteSearchDoc.class);
            List<Long> ids = response.hits().hits().stream().map(Hit::id).filter(Objects::nonNull)
                .map(Long::valueOf).toList();
            long total = response.hits().total() == null ? ids.size() : response.hits().total().value();
            Map<Long, String> highlights = new HashMap<>();
            for (Hit<NoteSearchDoc> hit : response.hits().hits()) {
                if (hit.id() == null || hit.highlight() == null) {
                    continue;
                }
                long noteId = Long.parseLong(hit.id());
                String snippet = snippet(hit.highlight());
                if (snippet != null) {
                    highlights.put(noteId, snippet);
                }
            }
            return new NoteSearchPage(ids, total, highlights);
        } catch (IOException | RuntimeException e) {
            // ES 是副本：检索失败时降级为 MySQL 模糊查询，避免用户看到「搜不到」而以为笔记丢了
            log.warn("Elasticsearch 搜索失败，降级为 MySQL 模糊查询", e);
            return searchByLike(userId, keyword, pinned, archived, page, size);
        }
    }

    /** ES 不可用时的降级检索：按标题/正文直接模糊匹配，过滤与排序尽量贴近 ES 语义。 */
    private NoteSearchPage searchByLike(long userId, String keyword, Boolean pinned, Boolean archived,
        long page, long size) {
        var wrapper = Wrappers.<Note>lambdaQuery()
            .eq(Note::getUserId, userId)
            .eq(pinned != null, Note::getIsPinned, pinned)
            .eq(archived != null, Note::getIsArchived, archived)
            .and(w -> w.like(Note::getTitle, keyword).or().like(Note::getContent, keyword))
            .orderByDesc(Note::getIsPinned)
            .orderByDesc(Note::getUpdatedAt);
        Page<Note> result = noteMapper.selectPage(new Page<>(page, size), wrapper);
        List<Long> ids = new ArrayList<>(result.getRecords().size());
        Map<Long, String> highlights = new HashMap<>();
        for (Note note : result.getRecords()) {
            ids.add(note.getId());
            String snippet = likeSnippet(note, keyword);
            if (snippet != null) {
                highlights.put(note.getId(), snippet);
            }
        }
        return new NoteSearchPage(ids, result.getTotal(), highlights);
    }

    /** 截取命中位置附近的一段正文（其次标题），HTML 转义后只高亮第一处。 */
    private String likeSnippet(Note note, String keyword) {
        String content = note.getContent() == null ? "" : note.getContent();
        String needle = keyword.toLowerCase(Locale.ROOT);
        String source;
        int index = content.toLowerCase(Locale.ROOT).indexOf(needle);
        if (index >= 0) {
            int from = Math.max(0, index - 40);
            int to = Math.min(content.length(), index + needle.length() + 40);
            source = content.substring(from, to);
        } else if (note.getTitle() != null && note.getTitle().toLowerCase(Locale.ROOT).contains(needle)) {
            source = note.getTitle();
        } else {
            return null;
        }
        String escaped = HtmlUtils.htmlEscape(source);
        String escapedKeyword = HtmlUtils.htmlEscape(keyword);
        int at = escaped.toLowerCase(Locale.ROOT).indexOf(escapedKeyword.toLowerCase(Locale.ROOT));
        if (at < 0) {
            return escaped;
        }
        String matched = escaped.substring(at, at + escapedKeyword.length());
        return escaped.substring(0, at) + "<mark>" + matched + "</mark>"
            + escaped.substring(at + escapedKeyword.length());
    }

    /** 优先取正文高亮片段，其次标题；返回前做 HTML 转义，仅保留 mark 标签。 */
    private String snippet(Map<String, List<String>> highlight) {
        List<String> content = highlight.get("content");
        if (content != null && !content.isEmpty()) {
            return escape(content.get(0));
        }
        List<String> title = highlight.get("title");
        if (title != null && !title.isEmpty()) {
            return escape(title.get(0));
        }
        return null;
    }

    private String escape(String snippet) {
        String escaped = HtmlUtils.htmlEscape(snippet);
        return escaped.replace("&lt;mark&gt;", "<mark>").replace("&lt;/mark&gt;", "</mark>");
    }

    /**
     * 全量重建：不清空、先按 MySQL 逐批强制写入文档（忽略 ES 版本守卫），再对账清理孤儿。
     * 可重复执行、幂等；搜索副本在重建期间可能有短暂缺失（交付限制）。
     */
    // 全文检索--1：按 MySQL 重建索引并对账。
    public RebuildResult rebuildAll() {
        ensureIndex();
        long upserted = 0;
        long pageNo = 1;
        while (true) {
            Page<Note> page = noteMapper.selectPage(new Page<>(pageNo, BATCH_SIZE),
                Wrappers.<Note>lambdaQuery().orderByAsc(Note::getId));
            if (page.getRecords().isEmpty()) break;
            for (Note note : page.getRecords()) {
                indexForce(toDoc(note));
                upserted++;
            }
            if (page.getRecords().size() < BATCH_SIZE) break;
            pageNo++;
        }
        long orphaned = reconcileOrphans();
        log.info("全文搜索重建完成：upsert={}，清理孤儿={}", upserted, orphaned);
        return new RebuildResult(upserted, orphaned);
    }

    /**
     * 孤儿对账：ES 里存在、但 MySQL 已无该 id 的内容文档 → 写版本化 tombstone（不物理删除）。
     * 删除版本优先取账本 {@code note_tombstone}，无账本时按 ES 现有版本 + 1 兜底。
     */
    // 全文检索--2：对账按 noteId 使用 search_after；普通用户搜索仍使用分页查询。
    private long reconcileOrphans() {
        long orphaned = 0;
        List<FieldValue> cursor = List.of();
        long previousId = Long.MIN_VALUE;
        try {
            while (true) {
                List<FieldValue> after = cursor;
                SearchResponse<NoteSearchDoc> response = client.search(s -> {
                    s.index(properties.indexName()).size(BATCH_SIZE)
                        .query(q -> q.matchAll(m -> m))
                        .sort(o -> o.field(f -> f.field("noteId").order(SortOrder.Asc)))
                        .source(src -> src.filter(f -> f.includes(List.of("noteId", "searchVersion", "deleted"))));
                    if (!after.isEmpty()) {
                        s.searchAfter(after);
                    }
                    return s;
                }, NoteSearchDoc.class);
                if (response.timedOut() || response.shards().failed().intValue() > 0) {
                    throw new IllegalStateException("全文搜索孤儿对账超时或分片查询失败");
                }
                List<Hit<NoteSearchDoc>> hits = response.hits().hits();
                if (hits.isEmpty()) {
                    return orphaned;
                }
                List<FieldValue> next = hits.get(hits.size() - 1).sort();
                if (next.size() != 1 || !next.get(0).isLong() || next.get(0).longValue() <= previousId) {
                    throw new IllegalStateException("全文搜索孤儿对账游标无效");
                }
                previousId = next.get(0).longValue();
                cursor = next;
                Set<Long> existing = existingIds(hits);
                for (Hit<NoteSearchDoc> hit : hits) {
                    long noteId = Long.parseLong(hit.id());
                    NoteSearchDoc doc = hit.source();
                    if (doc == null || doc.noteId() != noteId) {
                        throw new IllegalStateException("孤儿对账文档缺失或 ID 不匹配 noteId=" + noteId);
                    }
                    if (doc.deleted()) continue;
                    if (existing.contains(noteId)) continue;
                    Long ledger = tombstoneMapper.findVersion(noteId);
                    long version = ledger != null ? ledger : doc.searchVersion() + 1;
                    UpdateResponse<NoteSearchDoc> update = writeVersioned(
                        new NoteSearchDoc(noteId, 0, "", "", false, false, version, true, null));
                    if (update.result() == Result.NoOp) {
                        throw new IllegalStateException("孤儿删除标记未生效 noteId=" + noteId);
                    }
                    orphaned++;
                }
            }
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("全文搜索孤儿对账失败", e);
        }
    }

    private Set<Long> existingIds(List<Hit<NoteSearchDoc>> hits) {
        List<Long> ids = hits.stream().map(h -> Long.valueOf(h.id())).toList();
        Set<Long> existing = new HashSet<>();
        if (ids.isEmpty()) return existing;
        for (int from = 0; from < ids.size(); from += BATCH_SIZE) {
            List<Long> chunk = ids.subList(from, Math.min(ids.size(), from + BATCH_SIZE));
            noteMapper.selectList(Wrappers.<Note>lambdaQuery().select(Note::getId).in(Note::getId, chunk))
                .forEach(n -> existing.add(n.getId()));
        }
        return existing;
    }

    private NoteSearchDoc toDoc(Note n) {
        String updatedAt = n.getUpdatedAt() == null ? null
            : n.getUpdatedAt().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        return new NoteSearchDoc(n.getId(), n.getUserId(), n.getTitle(), MarkdownTextCleaner.clean(n.getContent()),
            Boolean.TRUE.equals(n.getIsPinned()), Boolean.TRUE.equals(n.getIsArchived()),
            n.getSearchVersion() == null ? 1 : n.getSearchVersion(), false, updatedAt);
    }
}
