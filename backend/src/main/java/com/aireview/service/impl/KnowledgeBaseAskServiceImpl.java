package com.aireview.service.impl;

import com.aireview.common.BusinessException;
import com.aireview.common.ResultCode;
import com.aireview.dto.KnowledgeBaseAskRequest;
import com.aireview.dto.KnowledgeBaseAskResponse;
import com.aireview.dto.KnowledgeBaseCitation;
import com.aireview.entity.Document;
import com.aireview.entity.KnowledgeBase;
import com.aireview.entity.KnowledgeBaseMember;
import com.aireview.entity.KnowledgeBaseResource;
import com.aireview.entity.Note;
import com.aireview.index.IndexingException;
import com.aireview.index.ModelClientProvider;
import com.aireview.index.QwenTextModelClient.Message;
import com.aireview.index.ResourceType;
import com.aireview.index.VectorHit;
import com.aireview.index.VectorSearchFilter;
import com.aireview.index.VectorStore;
import com.aireview.mapper.DocumentMapper;
import com.aireview.mapper.KnowledgeBaseMapper;
import com.aireview.mapper.KnowledgeBaseMemberMapper;
import com.aireview.mapper.KnowledgeBaseResourceMapper;
import com.aireview.mapper.NoteMapper;
import com.aireview.service.KnowledgeBaseAskService;
import com.aireview.util.UserContext;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

/**
 * 知识库问答（RAG）：问题嵌入 → 在该知识库已索引的笔记/文件切片中做向量检索 →
 * 拼提示词调用文本模型生成回答，并返回引用来源。
 *
 * <p>问答仅对<b>知识库成员</b>开放，非成员一律返回 403。为保证跨用户检索命中，
 * 向量检索按<b>资料拥有者</b>的 userId 过滤切片，而非提问者本人。
 */
@Service
public class KnowledgeBaseAskServiceImpl implements KnowledgeBaseAskService {
    private static final Logger log = LoggerFactory.getLogger(KnowledgeBaseAskServiceImpl.class);

    private static final String INDEXED = "INDEXED";
    private static final int SNIPPET_MAX = 200;

    private static final String SYSTEM_PROMPT =
        "你是知识库问答助手。请仅依据下面给出的资料片段回答用户问题，"
            + "不要编造资料中不存在的信息；如果资料不足以回答，请明确说明“资料中未找到相关信息”。"
            + "回答应简洁、准确，使用中文。";

    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final KnowledgeBaseMemberMapper memberMapper;
    private final KnowledgeBaseResourceMapper resourceMapper;
    private final NoteMapper noteMapper;
    private final DocumentMapper documentMapper;
    private final VectorStore vectorStore;
    private final ModelClientProvider modelClientProvider;
    private final int topKPerResource;
    private final int topK;

    public KnowledgeBaseAskServiceImpl(KnowledgeBaseMapper knowledgeBaseMapper,
        KnowledgeBaseMemberMapper memberMapper, KnowledgeBaseResourceMapper resourceMapper,
        NoteMapper noteMapper, DocumentMapper documentMapper,
        @Lazy VectorStore vectorStore, ModelClientProvider modelClientProvider,
        @Value("${ai-review.ask.top-k-per-resource:3}") int topKPerResource,
        @Value("${ai-review.ask.top-k:5}") int topK) {
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.memberMapper = memberMapper;
        this.resourceMapper = resourceMapper;
        this.noteMapper = noteMapper;
        this.documentMapper = documentMapper;
        this.vectorStore = vectorStore;
        this.modelClientProvider = modelClientProvider;
        this.topKPerResource = Math.max(1, topKPerResource);
        this.topK = Math.max(1, topK);
    }

    @Override
    public KnowledgeBaseAskResponse ask(Long knowledgeBaseId, KnowledgeBaseAskRequest request) {
        Context context = prepare(knowledgeBaseId, request);
        if (context.noHitAnswer() != null) {
            return new KnowledgeBaseAskResponse(context.noHitAnswer(), List.of());
        }
        return new KnowledgeBaseAskResponse(
            generate(context.messages(), context.systemPrompt(), request.modelId()), context.citations());
    }

    @Override
    public Context prepare(Long knowledgeBaseId, KnowledgeBaseAskRequest request) {
        Long userId = UserContext.require();
        // 只有成员能提问：知识库在成员之间共享，非成员不可见也不可问。
        boolean member = memberMapper.selectCount(Wrappers.<KnowledgeBaseMember>lambdaQuery()
            .eq(KnowledgeBaseMember::getKnowledgeBaseId, knowledgeBaseId)
            .eq(KnowledgeBaseMember::getUserId, userId)) > 0;
        if (!member) {
            // 与「知识库不存在」共用 403，避免用状态码探测资源
            throw new BusinessException(ResultCode.FORBIDDEN);
        }
        KnowledgeBase kb = knowledgeBaseMapper.selectById(knowledgeBaseId);
        if (kb == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        // 直接查该知识库的资源关联；资料拥有者由 collectIndexed 填充。
        List<KnowledgeBaseResource> resources = resourceMapper.selectList(
            Wrappers.<KnowledgeBaseResource>lambdaQuery()
                .eq(KnowledgeBaseResource::getKnowledgeBaseId, knowledgeBaseId));
        List<IndexedResource> indexed = collectIndexed(resources);
        if (indexed.isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, noIndexedHint(resources));
        }

        float[] queryVector = embedQuestion(request.question());

        List<RetrievedChunk> chunks;
        try {
            chunks = retrieve(indexed, queryVector);
        } catch (RuntimeException exception) {
            log.warn("向量检索失败: {}", exception.getMessage());
            throw new BusinessException(ResultCode.UPSTREAM_UNAVAILABLE, "检索服务暂时不可用，请稍后重试");
        }
        if (chunks.isEmpty()) {
            return new Context(List.of(), null, List.of(), "知识库资料中未找到与问题相关的信息。");
        }

        List<KnowledgeBaseCitation> citations = chunks.stream()
            .map(chunk -> new KnowledgeBaseCitation(
                chunk.resource().type().name(), chunk.resource().id(), chunk.resource().name(),
                snippet(chunk.hit().content())))
            .toList();
        StringBuilder contextText = new StringBuilder("以下是知识库中的相关资料片段：\n\n");
        for (int i = 0; i < chunks.size(); i++) {
            RetrievedChunk item = chunks.get(i);
            contextText.append('[').append(i + 1).append("] 《").append(item.resource().name()).append("》\n")
                .append(item.hit().content()).append('\n');
        }
        contextText.append("\n用户问题：").append(request.question()).append("\n\n请依据上述资料回答。");
        List<Message> messages = new ArrayList<>();
        if (request.contextSummary() != null && !request.contextSummary().isBlank()) {
            messages.add(new Message("system", "以下是之前对话的摘要：\n" + request.contextSummary()));
        }
        if (request.history() != null) messages.addAll(request.history());
        messages.add(new Message("user", contextText.toString()));
        return new Context(messages, SYSTEM_PROMPT, citations, null);
    }

    private List<IndexedResource> collectIndexed(List<KnowledgeBaseResource> resources) {
        List<Long> noteIds = new ArrayList<>();
        List<Long> documentIds = new ArrayList<>();
        for (KnowledgeBaseResource resource : resources) {
            if (ResourceType.NOTE.name().equals(resource.getResourceType())) {
                noteIds.add(resource.getResourceId());
            } else if (ResourceType.DOCUMENT.name().equals(resource.getResourceType())) {
                documentIds.add(resource.getResourceId());
            }
        }

        Map<Long, Note> notes = noteIds.isEmpty() ? Map.of() : noteMapper.selectBatchIds(noteIds).stream()
            .collect(Collectors.toMap(Note::getId, Function.identity()));
        Map<Long, Document> documents = documentIds.isEmpty() ? Map.of() : documentMapper.selectBatchIds(documentIds).stream()
            .collect(Collectors.toMap(Document::getId, Function.identity()));

        List<IndexedResource> result = new ArrayList<>();
        for (KnowledgeBaseResource resource : resources) {
            long ownerId;
            String name;
            int contentVersion;
            String indexStatus;
            if (ResourceType.NOTE.name().equals(resource.getResourceType())) {
                Note note = notes.get(resource.getResourceId());
                if (note == null) {
                    continue;
                }
                ownerId = note.getUserId();
                name = note.getTitle();
                contentVersion = version(note.getContentVersion());
                indexStatus = note.getIndexStatus();
            } else if (ResourceType.DOCUMENT.name().equals(resource.getResourceType())) {
                Document document = documents.get(resource.getResourceId());
                if (document == null) {
                    continue;
                }
                ownerId = document.getUserId();
                name = document.getFileName();
                contentVersion = version(document.getContentVersion());
                indexStatus = document.getIndexStatus();
            } else {
                continue;
            }
            if (!INDEXED.equals(indexStatus)) {
                continue;
            }
            result.add(new IndexedResource(ResourceType.valueOf(resource.getResourceType()),
                resource.getResourceId(), displayName(name), contentVersion, ownerId));
        }
        return result;
    }

    /**
     * 知识库没有任何「可检索资料」时的提示：区分「没关联资料」与「关联了但索引没成功」，
     * 后者直接带上失败原因（如模型未配置），避免用户只看到「请等待索引完成」却无从下手。
     */
    private String noIndexedHint(List<KnowledgeBaseResource> resources) {
        if (resources.isEmpty()) {
            return "知识库还没有关联任何笔记或文件，请先在知识库中添加资料";
        }
        String status = null;
        String reason = null;
        for (KnowledgeBaseResource resource : resources) {
            String current = null;
            String error = null;
            if (ResourceType.NOTE.name().equals(resource.getResourceType())) {
                Note note = noteMapper.selectById(resource.getResourceId());
                if (note != null) {
                    current = note.getIndexStatus();
                    error = note.getIndexError();
                }
            } else if (ResourceType.DOCUMENT.name().equals(resource.getResourceType())) {
                Document document = documentMapper.selectById(resource.getResourceId());
                if (document != null) {
                    current = document.getIndexStatus();
                    error = document.getIndexError();
                }
            }
            if (current != null) {
                status = current;
            }
            if (error != null && !error.isBlank()) {
                reason = error;
            }
        }
        StringBuilder hint = new StringBuilder("知识库已关联 ").append(resources.size())
            .append(" 篇资料，但都还没有索引成功（当前状态：")
            .append(status == null ? "未知" : status).append("）");
        if (reason != null) {
            hint.append("。失败原因：").append(reason);
        }
        return hint.append("。请修复配置后对资料执行「重建索引」，再回来提问。").toString();
    }

    private float[] embedQuestion(String question) {
        try {
            List<float[]> vectors = modelClientProvider.embed(List.of(question));
            if (vectors.isEmpty()) {
                throw new IndexingException("嵌入模型返回空结果");
            }
            return vectors.get(0);
        } catch (IndexingException exception) {
            log.warn("问题嵌入失败: {}", exception.getMessage());
            throw new BusinessException(ResultCode.UPSTREAM_UNAVAILABLE,
                exception.isConfigurationError() ? exception.getMessage() : "AI 服务暂时不可用，请稍后重试");
        }
    }

    private List<RetrievedChunk> retrieve(List<IndexedResource> indexed, float[] queryVector) {
        List<RetrievedChunk> chunks = new ArrayList<>();
        for (IndexedResource resource : indexed) {
            // 按资料拥有者的 userId 过滤切片：成员之间共享资料，
            // 检索必须命中资料拥有者写入的切片，而非提问者本人。
            List<VectorHit> hits = vectorStore.search(
                new VectorSearchFilter(resource.ownerId(), resource.type(), resource.id(),
                    resource.contentVersion(), topKPerResource),
                queryVector);
            for (VectorHit hit : hits) {
                chunks.add(new RetrievedChunk(resource, hit));
            }
        }
        chunks.sort(Comparator.comparingDouble((RetrievedChunk chunk) -> chunk.hit().score()).reversed());
        return chunks.stream().limit(topK).toList();
    }

    private String generate(List<Message> messages, String systemPrompt, String modelId) {
        try {
            return modelClientProvider.chatWithMessages(systemPrompt, messages,
                ModelClientProvider.SCENE_RAG, modelId);
        } catch (IndexingException exception) {
            log.warn("文本模型调用失败: {}", exception.getMessage());
            throw new BusinessException(ResultCode.UPSTREAM_UNAVAILABLE,
                exception.isConfigurationError() ? exception.getMessage() : "AI 服务暂时不可用，请稍后重试");
        }
    }

    private static int version(Integer value) {
        return value == null ? 0 : value;
    }

    private static String displayName(String name) {
        return name == null || name.isBlank() ? "未命名资料" : name;
    }

    private static String snippet(String content) {
        if (content == null) {
            return "";
        }
        String text = content.replace('\n', ' ').trim();
        return text.length() <= SNIPPET_MAX ? text : text.substring(0, SNIPPET_MAX) + "…";
    }

    private record IndexedResource(ResourceType type, long id, String name, int contentVersion, long ownerId) {
    }

    private record RetrievedChunk(IndexedResource resource, VectorHit hit) {
    }
}
