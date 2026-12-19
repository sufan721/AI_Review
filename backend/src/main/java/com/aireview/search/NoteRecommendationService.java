package com.aireview.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.query_dsl.BoolQuery;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.aireview.dto.NoteRecommendationRequest;
import com.aireview.dto.NoteRecommendationVO;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
    private static final Logger log = LoggerFactory.getLogger(NoteRecommendationService.class);

    /** 草稿太短时容易匹配出噪声，不发起相似度查询。 */
    private static final int MIN_QUERY_LENGTH = 4;
    /** 长笔记只取前一部分参与相似度计算，避免 ES 生成过大的查询。 */
    private static final int MAX_QUERY_LENGTH = 5000;
    private static final int SNIPPET_LENGTH = 100;

    private final ElasticsearchClient client;
    private final NoteSearchProperties properties;
    private final NoteSearchService noteSearchService;

    public NoteRecommendationService(ElasticsearchClient client, NoteSearchProperties properties,
        NoteSearchService noteSearchService) {
        this.client = client;
        this.properties = properties;
        this.noteSearchService = noteSearchService;
    }

    public List<NoteRecommendationVO> recommend(long userId, NoteRecommendationRequest request) {
        if (request == null) {
            return List.of();
        }
        String queryText = buildQueryText(request.title(), request.content());
        if (queryText.length() < MIN_QUERY_LENGTH) {
            return List.of();
        }
        int limit = Math.max(1, Math.min(10, request.limitOrDefault()));

        try {
            noteSearchService.ensureIndex();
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

            BoolQuery.Builder bool = new BoolQuery.Builder().must(similar).filter(filters);
            if (request.noteId() != null) {
                Long excludedId = request.noteId();
                bool.mustNot(n -> n.term(t -> t.field("noteId").value(FieldValue.of(excludedId))));
            }
            Query query = Query.of(q -> q.bool(bool.build()));

            SearchResponse<NoteSearchDoc> response = client.search(s -> s.index(properties.indexName())
                .size(limit).query(query), NoteSearchDoc.class);

            List<NoteRecommendationVO> recommendations = new ArrayList<>();
            for (Hit<NoteSearchDoc> hit : response.hits().hits()) {
                NoteSearchDoc doc = hit.source();
                if (doc == null || doc.userId() != userId || doc.deleted() || doc.isArchived()) {
                    continue;
                }
                recommendations.add(new NoteRecommendationVO(doc.noteId(), doc.title(), snippet(doc.content()),
                    doc.updatedAt(), hit.score() == null ? 0d : hit.score()));
            }
            return recommendations;
        } catch (IOException | RuntimeException e) {
            log.warn("Elasticsearch 相关笔记推荐失败，返回空结果", e);
            return List.of();
        }
    }

    private String buildQueryText(String title, String content) {
        String combined = (MarkdownTextCleaner.clean(title) + " "
            + MarkdownTextCleaner.clean(content)).trim();
        return combined.length() > MAX_QUERY_LENGTH ? combined.substring(0, MAX_QUERY_LENGTH) : combined;
    }

    private String snippet(String content) {
        String text = MarkdownTextCleaner.clean(content);
        if (text.length() <= SNIPPET_LENGTH) {
            return text;
        }
        return text.substring(0, SNIPPET_LENGTH) + "…";
    }
}
