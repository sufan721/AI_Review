package com.aireview.service.impl;

import com.aireview.common.BusinessException;
import com.aireview.common.ResultCode;
import com.aireview.dto.AskMessageRequest;
import com.aireview.dto.AskQuestionRequest;
import com.aireview.dto.AskRagRequest;
import com.aireview.dto.AskResultVO;
import com.aireview.dto.UpdateChatSessionRequest;
import com.aireview.dto.ChatCitation;
import com.aireview.dto.ChatMessagePageVO;
import com.aireview.dto.ChatMessageVO;
import com.aireview.dto.ChatSessionVO;
import com.aireview.dto.CreateChatSessionRequest;
import com.aireview.dto.KnowledgeBaseAskRequest;
import com.aireview.dto.KnowledgeBaseAskResponse;
import com.aireview.dto.KnowledgeBaseCitation;
import com.aireview.dto.ScopedResource;
import com.aireview.dto.SelectedScope;
import com.aireview.entity.ChatMessage;
import com.aireview.entity.ChatSession;
import com.aireview.entity.Document;
import com.aireview.entity.Note;
import com.aireview.index.IndexingException;
import com.aireview.index.ModelClientProvider;
import com.aireview.index.QwenTextModelClient;
import com.aireview.index.QwenTextModelClient.Message;
import com.aireview.index.ResourceType;
import com.aireview.index.VectorHit;
import com.aireview.index.VectorSearchFilter;
import com.aireview.index.VectorStore;
import com.aireview.mapper.ChatMessageMapper;
import com.aireview.mapper.ChatSessionMapper;
import com.aireview.mapper.DocumentMapper;
import com.aireview.mapper.NoteMapper;
import com.aireview.service.ChatService;
import com.aireview.service.KnowledgeBaseAskService;
import com.aireview.util.UserContext;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 问答会话与提问实现。所有登录用户可用，数据按 user_id 隔离。 */
@Service
public class ChatServiceImpl implements ChatService {
    private static final Logger log = LoggerFactory.getLogger(ChatServiceImpl.class);

    private static final String MODE_CHAT = "chat";
    private static final String MODE_RAG = "rag";
    private static final String ROLE_USER = "user";
    private static final String ROLE_ASSISTANT = "assistant";
    private static final String INDEXED = "INDEXED";
    private static final int SNIPPET_MAX = 200;
    /** 首条消息自动生成标题的最大字数，超出截断。 */
    private static final int TITLE_MAX = 40;
    /** 默认带入的历史轮数（一问一答算一轮）。 */
    private static final int DEFAULT_CONTEXT_TURNS = 3;
    /** 单会话最多保留的历史轮数，防止上下文无限膨胀。 */
    private static final int MAX_CONTEXT_TURNS = 20;
    /** 会话活跃时间统一用北京时间写入，避免容器 JVM 默认时区不同导致列表排序错乱。 */
    private static final ZoneId BEIJING_ZONE = ZoneId.of("Asia/Shanghai");
    private static final String SYSTEM_PROMPT =
        "你是知识库问答助手。请仅依据下面给出的资料片段回答用户问题，"
            + "不要编造资料中不存在的信息；如果资料不足以回答，请明确说明“资料中未找到相关信息”。"
            + "回答应简洁、准确，使用中文。";

    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final NoteMapper noteMapper;
    private final DocumentMapper documentMapper;
    private final VectorStore vectorStore;
    private final ModelClientProvider modelClientProvider;
    private final KnowledgeBaseAskService knowledgeBaseAskService;
    private final ObjectMapper objectMapper;
    private final int topKPerResource;
    private final int topK;

    public ChatServiceImpl(ChatSessionMapper sessionMapper, ChatMessageMapper messageMapper,
        NoteMapper noteMapper, DocumentMapper documentMapper, @Lazy VectorStore vectorStore,
        ModelClientProvider modelClientProvider, KnowledgeBaseAskService knowledgeBaseAskService,
        ObjectMapper objectMapper,
        @Value("${ai-review.ask.top-k-per-resource:3}") int topKPerResource,
        @Value("${ai-review.ask.top-k:5}") int topK) {
        this.sessionMapper = sessionMapper;
        this.messageMapper = messageMapper;
        this.noteMapper = noteMapper;
        this.documentMapper = documentMapper;
        this.vectorStore = vectorStore;
        this.modelClientProvider = modelClientProvider;
        this.knowledgeBaseAskService = knowledgeBaseAskService;
        this.objectMapper = objectMapper;
        this.topKPerResource = Math.max(1, topKPerResource);
        this.topK = Math.max(1, topK);
    }

    @Override
    public List<ChatSessionVO> list(String keyword) {
        Long userId = UserContext.require();
        var query = Wrappers.<ChatSession>lambdaQuery().eq(ChatSession::getUserId, userId);
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            // 命中标题，或命中该会话下任一消息正文
            List<Long> matched = messageMapper.selectList(
                Wrappers.<ChatMessage>lambdaQuery()
                    .like(ChatMessage::getContent, kw)
                    .select(ChatMessage::getSessionId))
                .stream().map(ChatMessage::getSessionId).distinct().toList();
            query.and(w -> w.like(ChatSession::getTitle, kw)
                .or(!matched.isEmpty(), i -> i.in(ChatSession::getId, matched)));
        }
        List<ChatSession> sessions = sessionMapper.selectList(query);
        Map<Long, LocalDateTime> lastMessageAt = lastMessageTimes(sessions);
        // 按最近活跃时间倒序：刚发过消息的会话排到最上面；同一时刻用 id 兜底，保证顺序稳定
        return sessions.stream()
            .sorted(Comparator.comparing((ChatSession session) ->
                    activityAt(session, lastMessageAt.get(session.getId())))
                .reversed()
                .thenComparing(ChatSession::getId, Comparator.reverseOrder()))
            .map(this::toSessionVO)
            .toList();
    }

    /** 批量取每个会话最近一条消息的时间；一次分组查询，避免逐会话查询。 */
    private Map<Long, LocalDateTime> lastMessageTimes(List<ChatSession> sessions) {
        if (sessions.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = sessions.stream().map(ChatSession::getId).toList();
        QueryWrapper<ChatMessage> aggregate = new QueryWrapper<>();
        aggregate.select("session_id", "MAX(created_at) AS created_at")
            .in("session_id", ids)
            .groupBy("session_id");
        Map<Long, LocalDateTime> latest = new HashMap<>();
        messageMapper.selectList(aggregate).forEach(message ->
            latest.put(message.getSessionId(), message.getCreatedAt()));
        return latest;
    }

    /** 会话活跃时间：最近消息优先，其次更新/创建时间；全部缺失时排到最后。 */
    private static LocalDateTime activityAt(ChatSession session, LocalDateTime lastMessageAt) {
        LocalDateTime activity = lastMessageAt;
        if (session.getUpdatedAt() != null
            && (activity == null || session.getUpdatedAt().isAfter(activity))) {
            activity = session.getUpdatedAt();
        }
        if (session.getCreatedAt() != null
            && (activity == null || session.getCreatedAt().isAfter(activity))) {
            activity = session.getCreatedAt();
        }
        return activity == null ? LocalDateTime.MIN : activity;
    }

    @Override
    public ChatSessionVO create(CreateChatSessionRequest request) {
        Long userId = UserContext.require();
        // 复用已有的空会话：没有任何消息的会话直接返回，避免反复新建堆积
        List<ChatSession> sessions = sessionMapper.selectList(
            Wrappers.<ChatSession>lambdaQuery()
                .eq(ChatSession::getUserId, userId)
                .orderByDesc(ChatSession::getUpdatedAt));
        if (!sessions.isEmpty()) {
            List<Long> ids = sessions.stream().map(ChatSession::getId).toList();
            List<Long> nonEmpty = messageMapper.selectList(
                Wrappers.<ChatMessage>lambdaQuery()
                    .in(ChatMessage::getSessionId, ids)
                    .select(ChatMessage::getSessionId))
                .stream().map(ChatMessage::getSessionId).distinct().toList();
            ChatSession empty = sessions.stream()
                .filter(session -> !nonEmpty.contains(session.getId()))
                .findFirst().orElse(null);
            if (empty != null) {
                // 复用空会话时刷新活跃时间，保证「新建会话」后仍排在列表最前
                empty.setUpdatedAt(beijingNow());
                sessionMapper.updateById(empty);
                return toSessionVO(empty);
            }
        }
        ChatSession session = new ChatSession();
        session.setUserId(userId);
        // 会话类型不再区分，统一存 chat；mode 仅作兼容保留
        session.setMode(MODE_CHAT);
        session.setTitle(request.title() == null || request.title().isBlank() ? "新会话" : request.title().trim());
        sessionMapper.insert(session);
        return toSessionVO(sessionMapper.selectById(session.getId()));
    }

    @Override
    public ChatSessionVO update(Long sessionId, UpdateChatSessionRequest request) {
        ChatSession session = loadSession(sessionId);
        boolean changed = false;
        if (request.title() != null && !request.title().isBlank()) {
            session.setTitle(request.title().trim());
            changed = true;
        }
        if (request.selectedScope() != null) {
            session.setSelectedScope(toJson(request.selectedScope()));
            changed = true;
        }
        if (changed) {
            sessionMapper.updateById(session);
        }
        return toSessionVO(sessionMapper.selectById(sessionId));
    }

    @Override
    public ChatMessagePageVO messages(Long sessionId) {
        ChatSession session = loadSession(sessionId);
        List<ChatMessageVO> messages = messageMapper.selectList(
            Wrappers.<ChatMessage>lambdaQuery()
                .eq(ChatMessage::getSessionId, sessionId)
                .orderByAsc(ChatMessage::getId)).stream()
            .map(this::toMessageVO)
            .toList();
        return new ChatMessagePageVO(messages, parseScope(session.getSelectedScope()));
    }

    @Override
    @Transactional
    public void delete(Long sessionId) {
        loadSession(sessionId);
        messageMapper.delete(Wrappers.<ChatMessage>lambdaQuery().eq(ChatMessage::getSessionId, sessionId));
        sessionMapper.deleteById(sessionId);
    }

    @Override
    @Transactional
    public AskResultVO ask(Long sessionId, AskMessageRequest request) {
        SelectedScope scope = request.selectedScope();
        boolean hasScope = scope != null && scope.knowledgeBaseId() != null
            || scope != null && scope.resourceIds() != null && !scope.resourceIds().isEmpty();
        String modelId = request.modelId();
        if (hasScope) {
            return doAskRag(sessionId, request.question().trim(), scope, modelId);
        }
        return doAskChat(sessionId, request.question().trim(), modelId);
    }

    @Override
    @Transactional
    public AskResultVO askChat(Long sessionId, AskQuestionRequest request) {
        return doAskChat(sessionId, request.question().trim(), null);
    }

    @Override
    @Transactional
    public AskResultVO askRag(Long sessionId, AskRagRequest request) {
        return doAskRag(sessionId, request.question().trim(), request.selectedScope(), null);
    }

    @Override
    public void askStream(Long sessionId, AskMessageRequest request, Long userId, SseEmitter emitter) {
        // 异步线程拿不到请求线程的 UserContext，显式带 userId 进去
        CompletableFuture.runAsync(() -> {
            UserContext.set(userId);
            try {
                doAskStream(sessionId, request, emitter);
            } catch (BusinessException exception) {
                emit(emitter, "error", Map.of("message", exception.getMessage()));
            } catch (Exception exception) {
                log.error("流式问答失败", exception);
                emit(emitter, "error", Map.of("message", "AI 服务暂时不可用，请稍后重试"));
            } finally {
                UserContext.clear();
                emitter.complete();
            }
        });
    }

    private void doAskStream(Long sessionId, AskMessageRequest request, SseEmitter emitter) {
        String question = request.question() == null ? "" : request.question().trim();
        if (question.isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "问题不能为空");
        }
        SelectedScope scope = request.selectedScope();
        boolean hasScope = scope != null && scope.knowledgeBaseId() != null
            || scope != null && scope.resourceIds() != null && !scope.resourceIds().isEmpty();
        String modelId = request.modelId();

        ChatSession session = loadSession(sessionId);
        boolean firstMessage = isFirstMessage(sessionId);
        List<Message> history = loadContextHistory(session);
        ChatMessage userMessage = insertMessage(sessionId, ROLE_USER, question, null);
        // 用户消息先落库先推送：前端不必等模型生成就能上屏
        emit(emitter, "user", toMessageVO(userMessage));
        if (firstMessage) {
            applyFirstMessageMeta(session, userMessage, modelId);
        }
        session.setUpdatedAt(beijingNow());
        sessionMapper.updateById(session);

        String answer;
        List<ChatCitation> citations = List.of();
        if (hasScope && scope.knowledgeBaseId() != null) {
            KnowledgeBaseAskService.Context context = knowledgeBaseAskService.prepare(
                scope.knowledgeBaseId(),
                new KnowledgeBaseAskRequest(question, modelId, history, session.getContextSummary()));
            if (context.fallbackToChat()) {
                // 知识库暂无可检索资料：不提示、不打断，直接按普通聊天接着生成
                List<Message> messages = new ArrayList<>(history);
                messages.add(new Message(ROLE_USER, question));
                answer = streamAnswer(chatSystemPrompt(session), messages,
                    ModelClientProvider.SCENE_CHAT, modelId, emitter);
            } else if (context.noHitAnswer() != null) {
                answer = context.noHitAnswer();
            } else {
                citations = toChatCitations(context.citations());
                emit(emitter, "citations", citations);
                answer = streamAnswer(context.systemPrompt(), context.messages(),
                    ModelClientProvider.SCENE_RAG, modelId, emitter);
            }
        } else if (hasScope) {
            RagStreamContext context = prepareResources(scope.resourceIds(), question, modelId,
                history, session.getContextSummary());
            if (context.noHitAnswer() != null) {
                answer = context.noHitAnswer();
            } else {
                citations = context.citations();
                emit(emitter, "citations", citations);
                answer = streamAnswer(context.systemPrompt(), context.messages(),
                    ModelClientProvider.SCENE_RAG, modelId, emitter);
            }
        } else {
            List<Message> messages = new ArrayList<>(history);
            messages.add(new Message(ROLE_USER, question));
            answer = streamAnswer(chatSystemPrompt(session), messages,
                ModelClientProvider.SCENE_CHAT, modelId, emitter);
        }

        String citationsJson = citations.isEmpty() ? null : toJson(citations);
        ChatMessage assistantMessage = insertMessage(sessionId, ROLE_ASSISTANT, answer, citationsJson);
        emit(emitter, "done", new AskResultVO(toMessageVO(userMessage),
            toMessageVO(assistantMessage), toSessionVO(session)));
    }

    /** 调用流式模型并把每段正文推给前端，返回累积后的完整回答供落库。 */
    private String streamAnswer(String systemPrompt, List<Message> messages, String scene,
        String modelId, SseEmitter emitter) {
        try {
            QwenTextModelClient.Result result = modelClientProvider.chatWithMessagesStream(
                systemPrompt, messages, scene, modelId, delta -> emit(emitter, "delta", delta));
            return result.content();
        } catch (IndexingException exception) {
            log.warn("流式文本模型调用失败: {}", exception.getMessage());
            throw new BusinessException(ResultCode.UPSTREAM_UNAVAILABLE,
                exception.isConfigurationError() ? exception.getMessage() : "AI 服务暂时不可用，请稍后重试");
        }
    }

    /** 客户端断开（切会话 / 刷新）时 send 会失败：忽略即可，回答仍照常落库，下次进入能看全。 */
    private static void emit(SseEmitter emitter, String event, Object payload) {
        try {
            emitter.send(SseEmitter.event().name(event).data(payload, MediaType.APPLICATION_JSON));
        } catch (Exception ignored) {
            log.debug("流式问答客户端已断开，跳过事件 {}", event);
        }
    }

    private List<ChatCitation> toChatCitations(List<KnowledgeBaseCitation> citations) {
        return citations == null ? List.of() : citations.stream().map(this::toChatCitation).toList();
    }

    private record RagStreamContext(List<Message> messages, String systemPrompt,
        List<ChatCitation> citations, String noHitAnswer) {
    }

    private AskResultVO doAskChat(Long sessionId, String question, String modelId) {
        ChatSession session = loadSession(sessionId);
        boolean firstMessage = isFirstMessage(sessionId);
        // 在插入本轮提问之前读取历史，避免把当前问题重复带入上下文
        List<Message> history = loadContextHistory(session);
        ChatMessage userMessage = insertMessage(sessionId, ROLE_USER, question, null);
        if (firstMessage) {
            applyFirstMessageMeta(session, userMessage, modelId);
        }
        // 每轮提问都刷新活跃时间，让刚聊过的会话排到列表最前
        session.setUpdatedAt(beijingNow());
        sessionMapper.updateById(session);
        String answer;
        try {
            List<Message> messages = new ArrayList<>(history);
            messages.add(new Message(ROLE_USER, question));
            answer = modelClientProvider.chatWithMessages(chatSystemPrompt(session), messages,
                ModelClientProvider.SCENE_CHAT, modelId);
        } catch (IndexingException exception) {
            log.warn("普通聊天模型调用失败: {}", exception.getMessage());
            throw new BusinessException(ResultCode.UPSTREAM_UNAVAILABLE,
                exception.isConfigurationError() ? exception.getMessage() : "AI 服务暂时不可用，请稍后重试");
        }
        ChatMessage assistantMessage = insertMessage(sessionId, ROLE_ASSISTANT, answer, null);
        return new AskResultVO(toMessageVO(userMessage), toMessageVO(assistantMessage), toSessionVO(session));
    }

    private AskResultVO doAskRag(Long sessionId, String question, SelectedScope scope, String modelId) {
        ChatSession session = loadSession(sessionId);
        boolean firstMessage = isFirstMessage(sessionId);
        // 在插入本轮提问之前读取历史，避免把当前问题重复带入上下文
        List<Message> history = loadContextHistory(session);
        ChatMessage userMessage = insertMessage(sessionId, ROLE_USER, question, null);
        if (firstMessage) {
            applyFirstMessageMeta(session, userMessage, modelId);
        }

        RagAnswer result;
        try {
            result = answerRag(scope, question, modelId, history, session.getContextSummary());
        } catch (BusinessException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            log.warn("RAG 检索失败: {}", exception.getMessage());
            throw new BusinessException(ResultCode.UPSTREAM_UNAVAILABLE, "检索服务暂时不可用，请稍后重试");
        }

        // 保存本次范围快照（以及首条消息时的标题/时间快照），并刷新活跃时间，供回看时还原与列表排序
        session.setSelectedScope(toJson(scope));
        session.setUpdatedAt(beijingNow());
        sessionMapper.updateById(session);

        String citationsJson = result.citations().isEmpty() ? null : toJson(result.citations());
        ChatMessage assistantMessage = insertMessage(sessionId, ROLE_ASSISTANT, result.answer(), citationsJson);
        return new AskResultVO(toMessageVO(userMessage), toMessageVO(assistantMessage), toSessionVO(session));
    }

    /** 按范围生成回答：knowledgeBaseId 走知识库问答；resourceIds 走指定资料检索。 */
    private RagAnswer answerRag(SelectedScope scope, String question, String modelId,
        List<Message> history, String contextSummary) {
        if (scope == null || (scope.knowledgeBaseId() == null
            && (scope.resourceIds() == null || scope.resourceIds().isEmpty()))) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "请选择知识库或资料");
        }
        if (scope.knowledgeBaseId() != null) {
            KnowledgeBaseAskResponse response = knowledgeBaseAskService.ask(scope.knowledgeBaseId(),
                new com.aireview.dto.KnowledgeBaseAskRequest(question, modelId, history, contextSummary));
            List<ChatCitation> citations = response.citations() == null ? List.of()
                : response.citations().stream().map(this::toChatCitation).toList();
            return new RagAnswer(response.answer(), citations);
        }
        return answerByResources(scope.resourceIds(), question, modelId, history, contextSummary);
    }

    /** 指定本人资料范围：加载资料 → 嵌入问题 → 向量检索 → 生成回答。 */
    private RagAnswer answerByResources(List<ScopedResource> resources, String question, String modelId,
        List<Message> history, String contextSummary) {
        return answerFromContext(prepareResources(resources, question, modelId, history, contextSummary),
            modelId);
    }

    /** 资料范围检索与提示词拼装，流式与非流式共用；不调用文本模型。 */
    private RagStreamContext prepareResources(List<ScopedResource> resources, String question,
        String modelId, List<Message> history, String contextSummary) {
        Long userId = UserContext.require();
        List<Long> noteIds = new ArrayList<>();
        List<Long> documentIds = new ArrayList<>();
        for (ScopedResource resource : resources) {
            if (resource == null || resource.resourceId() == null || resource.resourceType() == null) {
                continue;
            }
            if (ResourceType.NOTE.name().equals(resource.resourceType())) {
                noteIds.add(resource.resourceId());
            } else if (ResourceType.DOCUMENT.name().equals(resource.resourceType())) {
                documentIds.add(resource.resourceId());
            }
        }
        if (noteIds.isEmpty() && documentIds.isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "请选择有效的资料");
        }

        // 只允许检索「本人」的资料：跨用户的 resourceId 会被过滤掉，避免借此读到别人的笔记
        Map<Long, Note> notes = noteIds.isEmpty() ? Map.of() : noteMapper.selectList(
                Wrappers.<Note>lambdaQuery()
                    .in(Note::getId, noteIds)
                    .eq(Note::getUserId, userId)).stream()
            .collect(Collectors.toMap(Note::getId, Function.identity()));
        Map<Long, Document> documents = documentIds.isEmpty() ? Map.of() : documentMapper.selectList(
                Wrappers.<Document>lambdaQuery()
                    .in(Document::getId, documentIds)
                    .eq(Document::getUserId, userId)).stream()
            .collect(Collectors.toMap(Document::getId, Function.identity()));

        record Target(ResourceType type, long id, String name, int version, long ownerId) {}
        List<Target> targets = new ArrayList<>();
        for (ScopedResource resource : resources) {
            if (resource == null || resource.resourceId() == null || resource.resourceType() == null) {
                continue;
            }
            if (ResourceType.NOTE.name().equals(resource.resourceType())) {
                Note note = notes.get(resource.resourceId());
                if (note == null || !INDEXED.equals(note.getIndexStatus())) {
                    continue;
                }
                targets.add(new Target(ResourceType.NOTE, note.getId(), displayName(note.getTitle()),
                    version(note.getContentVersion()), nvl(note.getUserId())));
            } else if (ResourceType.DOCUMENT.name().equals(resource.resourceType())) {
                Document document = documents.get(resource.resourceId());
                if (document == null || !INDEXED.equals(document.getIndexStatus())) {
                    continue;
                }
                targets.add(new Target(ResourceType.DOCUMENT, document.getId(), displayName(document.getFileName()),
                    version(document.getContentVersion()), nvl(document.getUserId())));
            }
        }
        if (targets.isEmpty()) {
            // 覆盖三种情况：资料不存在、不属于当前用户（已被过滤）、尚未索引完成
            throw new BusinessException(ResultCode.BAD_REQUEST,
                "所选资料不可用（可能不存在、不属于你或尚未完成索引）");
        }

        float[] queryVector;
        try {
            List<float[]> vectors = modelClientProvider.embed(List.of(question));
            if (vectors.isEmpty()) {
                throw new IndexingException("嵌入模型返回空结果");
            }
            queryVector = vectors.get(0);
        } catch (IndexingException exception) {
            log.warn("问题嵌入失败: {}", exception.getMessage());
            throw new BusinessException(ResultCode.UPSTREAM_UNAVAILABLE,
                exception.isConfigurationError() ? exception.getMessage() : "AI 服务暂时不可用，请稍后重试");
        }

        record Hit(Target target, VectorHit hit) {}
        List<Hit> hits = new ArrayList<>();
        for (Target target : targets) {
            // 只允许检索本人资料，避免通过范围参数越权读取他人切片
            if (target.ownerId() != userId) {
                continue;
            }
            for (VectorHit hit : vectorStore.search(
                new VectorSearchFilter(target.ownerId(), target.type(), target.id(),
                    target.version(), topKPerResource), queryVector)) {
                hits.add(new Hit(target, hit));
            }
        }
        hits.sort(Comparator.comparingDouble((Hit h) -> h.hit().score()).reversed());
        List<Hit> top = hits.stream().limit(topK).toList();
        if (top.isEmpty()) {
            return new RagStreamContext(List.of(), null, List.of(), "资料中未找到与问题相关的信息。");
        }

        StringBuilder context = new StringBuilder();
        List<ChatCitation> citations = new ArrayList<>();
        for (int i = 0; i < top.size(); i++) {
            Hit item = top.get(i);
            context.append('[').append(i + 1).append("] 《").append(item.target().name()).append("》\n")
                .append(item.hit().content()).append('\n');
            citations.add(new ChatCitation(i + 1, String.valueOf(item.hit().chunkId()),
                item.target().type().name(), item.target().id(), item.target().name(),
                snippet(item.hit().content())));
        }
        String userContent = "以下是资料中的相关内容片段：\n\n" + context
            + "\n用户问题：" + question + "\n\n请依据上述资料回答。";
        List<Message> messages = new ArrayList<>();
        if (history != null) messages.addAll(history);
        messages.add(new Message(ROLE_USER, userContent));
        String systemPrompt = SYSTEM_PROMPT
            + (contextSummary == null || contextSummary.isBlank() ? "" : "\n\n之前对话的摘要：" + contextSummary);
        return new RagStreamContext(messages, systemPrompt, citations, null);
    }

    /** 非流式 RAG：把已检索好的上下文交给同步模型调用；流式路径直接走 streamAnswer。 */
    private RagAnswer answerFromContext(RagStreamContext context, String modelId) {
        if (context.noHitAnswer() != null) {
            return new RagAnswer(context.noHitAnswer(), List.of());
        }
        String answer;
        try {
            answer = modelClientProvider.chatWithMessages(context.systemPrompt(), context.messages(),
                ModelClientProvider.SCENE_RAG, modelId);
        } catch (IndexingException exception) {
            log.warn("文本模型调用失败: {}", exception.getMessage());
            throw new BusinessException(ResultCode.UPSTREAM_UNAVAILABLE,
                exception.isConfigurationError() ? exception.getMessage() : "AI 服务暂时不可用，请稍后重试");
        }
        return new RagAnswer(answer, context.citations());
    }

    /**
     * 读取当前会话最近 N 轮历史对话，作为上下文带入模型。
     * 空配置时给默认轮数；最多取 {@link #MAX_CONTEXT_TURNS} 轮，避免上下文无限膨胀。
     */
    private List<Message> loadContextHistory(ChatSession session) {
        int turns = session.getContextTurns() == null ? DEFAULT_CONTEXT_TURNS : session.getContextTurns();
        turns = Math.max(0, Math.min(turns, MAX_CONTEXT_TURNS));
        if (turns == 0) return List.of();
        List<ChatMessage> all = messageMapper.selectList(Wrappers.<ChatMessage>lambdaQuery()
            .eq(ChatMessage::getSessionId, session.getId())
            .orderByDesc(ChatMessage::getId));
        if (all == null || all.isEmpty()) return List.of();
        int limit = turns * 2;
        List<Message> result = new ArrayList<>();
        for (int i = Math.min(limit, all.size()) - 1; i >= 0; i--) {
            ChatMessage message = all.get(i);
            result.add(new Message(message.getRole(), message.getContent()));
        }
        return result;
    }

    /** 普通聊天的系统提示词：带上已压缩的历史摘要（若有）。 */
    private String chatSystemPrompt(ChatSession session) {
        String summary = session.getContextSummary();
        if (summary == null || summary.isBlank()) return null;
        return "以下是之前对话的摘要，请作为背景参考：\n" + summary
            + "\n\n请基于上述背景与当前对话作答，使用中文。";
    }

    @Override
    @Transactional
    public ChatSessionVO increaseContext(Long sessionId) {
        ChatSession session = loadSession(sessionId);
        int current = session.getContextTurns() == null ? DEFAULT_CONTEXT_TURNS : session.getContextTurns();
        int next = Math.min(current + 2, MAX_CONTEXT_TURNS);
        session.setContextTurns(next);
        sessionMapper.updateById(session);
        return toSessionVO(session);
    }

    @Override
    @Transactional
    public ChatSessionVO compressContext(Long sessionId, String modelId) {
        ChatSession session = loadSession(sessionId);
        List<ChatMessage> all = messageMapper.selectList(Wrappers.<ChatMessage>lambdaQuery()
            .eq(ChatMessage::getSessionId, sessionId)
            .orderByAsc(ChatMessage::getId));
        if (all == null || all.size() < 2) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "对话太短，暂时无法压缩上下文");
        }
        List<Message> messages = all.stream()
            .map(message -> new Message(message.getRole(), message.getContent()))
            .toList();
        String summary;
        try {
            summary = modelClientProvider.compressContext(messages, modelId);
        } catch (IndexingException exception) {
            log.warn("上下文压缩失败: {}", exception.getMessage());
            throw new BusinessException(ResultCode.UPSTREAM_UNAVAILABLE, "AI 服务暂时不可用，请稍后重试");
        }
        // 压缩后只保留最近 1 轮原文，更早内容由摘要承载
        session.setContextSummary(summary == null ? "" : summary.trim());
        session.setContextTurns(1);
        sessionMapper.updateById(session);
        return toSessionVO(session);
    }

    /** 会话尚无消息时视为首条提问；以消息数为准，兼容历史数据（firstMessageAt 可能为空）。 */
    private boolean isFirstMessage(Long sessionId) {
        return messageMapper.selectCount(Wrappers.<ChatMessage>lambdaQuery()
            .eq(ChatMessage::getSessionId, sessionId)) == 0;
    }

    /**
     * 首条消息落地时：标题用文本模型概括提问，首条消息时间取该消息入库时间。
     * 仅改内存中的会话实体，由调用方随既有 updateById 一并落库。
     */
    private void applyFirstMessageMeta(ChatSession session, ChatMessage firstUserMessage, String modelId) {
        session.setTitle(generateTitle(firstUserMessage.getContent(), modelId));
        session.setFirstMessageAt(firstUserMessage.getCreatedAt());
        // 只置空创建时间，避免 updateById 把旧值写回；活跃时间由调用方显式刷新
        session.setCreatedAt(null);
    }

    /** 会话活跃时间：用北京时间计算，写入后列表按最近消息排序。 */
    private static LocalDateTime beijingNow() {
        return LocalDateTime.now(BEIJING_ZONE);
    }

    /** 生成首条提问的标题：模型摘要失败或输出异常时回退到原文截断，保证提问不受影响。 */
    private String generateTitle(String question, String modelId) {
        String fallback = titleFrom(question);
        if ("新会话".equals(fallback)) {
            return fallback;
        }
        try {
            return cleanTitle(modelClientProvider.summarizeTitle(question, modelId), fallback);
        } catch (RuntimeException exception) {
            log.warn("生成会话标题失败，回退为原文摘要: {}", exception.getMessage());
            return fallback;
        }
    }

    /** 清洗模型输出的标题：去引号/前缀/换行，识别复述指令的异常输出，并限制长度。 */
    private static String cleanTitle(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String text = raw.replaceAll("\\s+", " ").trim();
        text = text.replaceAll("^[\"'“”‘’《》\\s]+", "").replaceAll("[\"'“”‘’《》。.!！？?\\s]+$", "");
        text = text.replaceFirst("^(标题|会话标题|标题建议)\\s*[:：]\\s*", "");
        if (text.isBlank() || text.contains("用户输入") || text.contains("严格要求")
            || text.contains("唯一任务") || text.contains("标题生成器")) {
            return fallback;
        }
        return text.length() <= TITLE_MAX ? text : text.substring(0, TITLE_MAX) + "…";
    }

    /** 兜底：首条提问压缩为单行并截断，不依赖模型。 */
    private static String titleFrom(String question) {
        if (question == null || question.isBlank()) {
            return "新会话";
        }
        String text = question.replaceAll("\\s+", " ").trim();
        return text.length() <= TITLE_MAX ? text : text.substring(0, TITLE_MAX) + "…";
    }

    private ChatMessage insertMessage(Long sessionId, String role, String content, String citations) {
        ChatMessage message = new ChatMessage();
        message.setSessionId(sessionId);
        message.setRole(role);
        message.setContent(content);
        message.setCitations(citations);
        messageMapper.insert(message);
        return messageMapper.selectById(message.getId());
    }

    private ChatSession loadSession(Long sessionId) {
        Long userId = UserContext.require();
        ChatSession session = sessionMapper.selectOne(Wrappers.<ChatSession>lambdaQuery()
            .eq(ChatSession::getId, sessionId).eq(ChatSession::getUserId, userId));
        if (session == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        return session;
    }

    private ChatSessionVO toSessionVO(ChatSession session) {
        return new ChatSessionVO(session.getId(), session.getMode(), session.getTitle(),
            session.getCreatedAt(), session.getUpdatedAt(), session.getFirstMessageAt(),
            session.getContextTurns(), session.getContextSummary());
    }

    private ChatMessageVO toMessageVO(ChatMessage message) {
        return new ChatMessageVO(message.getId(), message.getRole(), message.getContent(),
            message.getCreatedAt(), parseCitations(message.getCitations()));
    }

    private ChatCitation toChatCitation(KnowledgeBaseCitation citation) {
        return new ChatCitation(0, "", citation.resourceType(), citation.resourceId(),
            citation.resourceName(), citation.snippet());
    }

    private SelectedScope parseScope(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, SelectedScope.class);
        } catch (JsonProcessingException exception) {
            log.warn("解析范围快照失败: {}", exception.getMessage());
            return null;
        }
    }

    private List<ChatCitation> parseCitations(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return List.of(objectMapper.readValue(json, ChatCitation[].class));
        } catch (JsonProcessingException exception) {
            log.warn("解析引用快照失败: {}", exception.getMessage());
            return List.of();
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new BusinessException(ResultCode.INTERNAL_ERROR, "数据序列化失败");
        }
    }

    private static int version(Integer value) {
        return value == null ? 0 : value;
    }

    private static long nvl(Long value) {
        return value == null ? 0L : value;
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

    private record RagAnswer(String answer, List<ChatCitation> citations) {}
}
