// 本类所在的包：搜索层（基于 Elasticsearch 的检索能力）
package com.aireview.search;

// Elasticsearch 高级客户端
import co.elastic.clients.elasticsearch.ElasticsearchClient;
// ES 查询用的字段值包装（term 查询里比较的值）
import co.elastic.clients.elasticsearch._types.FieldValue;
// 布尔查询构建器（组合 must/filter/mustNot）
import co.elastic.clients.elasticsearch._types.query_dsl.BoolQuery;
// 查询 DSL 的统一抽象
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
// 搜索响应类型
import co.elastic.clients.elasticsearch.core.SearchResponse;
// 命中文档包装（含打分 score 与源文档 source）
import co.elastic.clients.elasticsearch.core.search.Hit;
// 推荐请求入参 DTO
import com.aireview.dto.NoteRecommendationRequest;
// 推荐结果出参 DTO
import com.aireview.dto.NoteRecommendationVO;
// IO 异常：ES 调用失败时的捕获对象
import java.io.IOException;
// 可扩容列表
import java.util.ArrayList;
// 列表集合类型
import java.util.List;
// 日志门面
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
// Spring 服务组件注解
import org.springframework.stereotype.Service;

/**
 * 编辑页右侧的实时相关笔记推荐。
 *
 * <p>推荐只读当前用户自己的 ES 笔记副本，不调用外部模型；前端停止输入后按草稿的
 * 标题和正文请求，这里用 more_like_this 找相似笔记。推荐失败时返回空列表，不能
 * 影响笔记编辑和保存主链路。
 */
@Service
public class NoteRecommendationService {
    // 日志对象
    private static final Logger log = LoggerFactory.getLogger(NoteRecommendationService.class);

    /** 草稿太短时容易匹配出噪声，不发起相似度查询。 */
    private static final int MIN_QUERY_LENGTH = 4;
    /** 长笔记只取前一部分参与相似度计算，避免 ES 生成过大的查询。 */
    private static final int MAX_QUERY_LENGTH = 5000;
    // 推荐摘要长度（正文只截取前若干字符展示）
    private static final int SNIPPET_LENGTH = 100;

    // Elasticsearch 客户端
    private final ElasticsearchClient client;
    // 笔记搜索相关配置（索引名等）
    private final NoteSearchProperties properties;
    // 笔记搜索服务（用于确保索引存在）
    private final NoteSearchService noteSearchService;

    // 构造器注入 ES 客户端、搜索配置与搜索服务
    public NoteRecommendationService(ElasticsearchClient client, NoteSearchProperties properties,
        NoteSearchService noteSearchService) {
        this.client = client;
        this.properties = properties;
        this.noteSearchService = noteSearchService;
    }

    // 对外推荐入口：根据用户与请求返回相关笔记列表
    public List<NoteRecommendationVO> recommend(long userId, NoteRecommendationRequest request) {
        // 请求为空直接返回空列表，防御性处理
        if (request == null) {
            return List.of();
        }
        // 组装参与相似度计算的文本（标题 + 正文，Markdown 已清洗）
        String queryText = buildQueryText(request.title(), request.content());
        // 文本太短不做相似度查询，避免噪声
        if (queryText.length() < MIN_QUERY_LENGTH) {
            return List.of();
        }
        // 推荐条数：夹在 1~10 之间（默认 5）
        int limit = Math.max(1, Math.min(10, request.limitOrDefault()));

        try {
            // 确保笔记索引存在，避免后续查询报错
            noteSearchService.ensureIndex();
            // 过滤条件列表：只匹配当前用户、未删除、未归档的笔记
            List<Query> filters = new ArrayList<>();
            filters.add(Query.of(q -> q.term(t -> t.field("userId").value(FieldValue.of(userId)))));
            filters.add(Query.of(q -> q.term(t -> t.field("deleted").value(FieldValue.of(false)))));
            filters.add(Query.of(q -> q.term(t -> t.field("isArchived").value(FieldValue.of(false)))));

            // more_like_this 的 fields 不支持 title^3 这类字段加权写法（会报“No analyzer configured”），
            // 这里按标题 + 正文做内容相似度；标题本身较短，命中时分数通常更高。
            Query similar = Query.of(q -> q.moreLikeThis(m -> m
                .fields("title", "content")
                .like(l -> l.text(queryText))
                .minTermFreq(1)
                .minDocFreq(1)
                .maxQueryTerms(50)
                .minimumShouldMatch("1")));

            // 组合：必须命中相似度查询，且满足过滤条件
            BoolQuery.Builder bool = new BoolQuery.Builder().must(similar).filter(filters);
            // 若请求带了当前笔记 id，则排除自身，避免推荐出“正在编辑的这篇”
            if (request.noteId() != null) {
                Long excludedId = request.noteId();
                bool.mustNot(n -> n.term(t -> t.field("noteId").value(FieldValue.of(excludedId))));
            }
            // 把布尔查询包装为顶层 Query
            Query query = Query.of(q -> q.bool(bool.build()));

            // 执行 ES 搜索：指定索引、条数与查询，反序列化为 NoteSearchDoc
            SearchResponse<NoteSearchDoc> response = client.search(s -> s.index(properties.indexName())
                .size(limit).query(query), NoteSearchDoc.class);

            // 结果列表
            List<NoteRecommendationVO> recommendations = new ArrayList<>();
            // 遍历命中文档
            for (Hit<NoteSearchDoc> hit : response.hits().hits()) {
                NoteSearchDoc doc = hit.source();
                // 源文档为空，或不属于该用户 / 已删除 / 已归档的一律跳过（再兜底一层）
                if (doc == null || doc.userId() != userId || doc.deleted() || doc.isArchived()) {
                    continue;
                }
                // 组装推荐项：摘要截断展示，score 为空补 0
                recommendations.add(new NoteRecommendationVO(doc.noteId(), doc.title(), snippet(doc.content()),
                    doc.updatedAt(), hit.score() == null ? 0d : hit.score()));
            }
            return recommendations;
        } catch (IOException | RuntimeException e) {
            // 推荐失败只记日志并返回空列表，绝不影响编辑/保存主链路
            log.warn("Elasticsearch 相关笔记推荐失败，返回空结果", e);
            return List.of();
        }
    }

    // 组装查询文本：标题与正文经 Markdown 清洗后拼接，超长只取前 MAX_QUERY_LENGTH
    private String buildQueryText(String title, String content) {
        String combined = (MarkdownTextCleaner.clean(title) + " "
            + MarkdownTextCleaner.clean(content)).trim();
        return combined.length() > MAX_QUERY_LENGTH ? combined.substring(0, MAX_QUERY_LENGTH) : combined;
    }

    // 生成摘要：正文清洗后截断到 SNIPPET_LENGTH，超出加省略号
    private String snippet(String content) {
        String text = MarkdownTextCleaner.clean(content);
        if (text.length() <= SNIPPET_LENGTH) {
            return text;
        }
        return text.substring(0, SNIPPET_LENGTH) + "…";
    }
}
