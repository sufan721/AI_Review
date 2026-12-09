package com.aireview.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aireview.common.BusinessException;
import com.aireview.dto.AskQuestionRequest;
import com.aireview.dto.AskRagRequest;
import com.aireview.dto.AskResultVO;
import com.aireview.dto.ChatMessagePageVO;
import com.aireview.dto.ChatSessionVO;
import com.aireview.dto.CreateChatSessionRequest;
import com.aireview.dto.KnowledgeBaseAskResponse;
import com.aireview.dto.SelectedScope;
import com.aireview.entity.ChatMessage;
import com.aireview.entity.ChatSession;
import com.aireview.index.ModelClientProvider;
import com.aireview.index.VectorStore;
import com.aireview.mapper.ChatMessageMapper;
import com.aireview.mapper.ChatSessionMapper;
import com.aireview.mapper.DocumentMapper;
import com.aireview.mapper.NoteMapper;
import com.aireview.service.KnowledgeBaseAskService;
import com.aireview.util.UserContext;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ChatServiceImplTest {
    @Mock private ChatSessionMapper sessionMapper;
    @Mock private ChatMessageMapper messageMapper;
    @Mock private NoteMapper noteMapper;
    @Mock private DocumentMapper documentMapper;
    @Mock private VectorStore vectorStore;
    @Mock private ModelClientProvider modelClientProvider;
    @Mock private KnowledgeBaseAskService knowledgeBaseAskService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private ChatServiceImpl service;

    @BeforeEach
    void setUp() {
        // 纯 Mockito 单测无 Spring 上下文，手动初始化 MyBatis-Plus lambda 列缓存
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), ChatSession.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), ChatMessage.class);
        UserContext.set(42L);
        service = new ChatServiceImpl(sessionMapper, messageMapper, noteMapper, documentMapper,
            vectorStore, modelClientProvider, knowledgeBaseAskService, objectMapper, 3, 5);
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void listOrdersSessionsByLatestActivity() {
        ChatSession older = session(1L, 42L, "chat", "较早会话");
        older.setCreatedAt(java.time.LocalDateTime.of(2026, 12, 1, 9, 0));
        older.setUpdatedAt(java.time.LocalDateTime.of(2026, 12, 1, 9, 0));
        ChatSession newer = session(2L, 42L, "chat", "刚聊过的会话");
        newer.setCreatedAt(java.time.LocalDateTime.of(2026, 12, 1, 8, 0));
        newer.setUpdatedAt(java.time.LocalDateTime.of(2026, 12, 1, 8, 0));
        when(sessionMapper.selectList(any())).thenReturn(List.of(newer, older));
        // 会话 2 最近一条消息更晚，应排到最前
        ChatMessage latest = new ChatMessage();
        latest.setSessionId(2L);
        latest.setCreatedAt(java.time.LocalDateTime.of(2026, 12, 9, 20, 0));
        when(messageMapper.selectList(any())).thenReturn(List.of(latest));

        List<ChatSessionVO> result = service.list(null);

        assertThat(result).extracting(ChatSessionVO::id).containsExactly(2L, 1L);
    }

    @Test
    void listFallsBackToSessionTimeWhenNoMessages() {
        ChatSession old = session(1L, 42L, "chat", "旧的");
        old.setCreatedAt(java.time.LocalDateTime.of(2026, 12, 1, 9, 0));
        old.setUpdatedAt(java.time.LocalDateTime.of(2026, 12, 1, 9, 0));
        ChatSession latest = session(2L, 42L, "chat", "新建的空会话");
        latest.setCreatedAt(java.time.LocalDateTime.of(2026, 12, 9, 20, 0));
        latest.setUpdatedAt(java.time.LocalDateTime.of(2026, 12, 9, 20, 0));
        when(sessionMapper.selectList(any())).thenReturn(List.of(old, latest));
        when(messageMapper.selectList(any())).thenReturn(List.of());

        List<ChatSessionVO> result = service.list(null);

        assertThat(result).extracting(ChatSessionVO::id).containsExactly(2L, 1L);
    }

    @Test
    void createSetsCurrentUserDefaultTitleAndUnifiedMode() {
        when(sessionMapper.selectList(any())).thenReturn(List.of());
        when(sessionMapper.selectById(any())).thenAnswer(inv -> session(1L, 42L, "chat", "新会话"));

        ChatSessionVO vo = service.create(new CreateChatSessionRequest("rag", ""));

        ArgumentCaptor<ChatSession> captor = ArgumentCaptor.forClass(ChatSession.class);
        verify(sessionMapper).insert(captor.capture());
        assertThat(captor.getValue().getUserId()).isEqualTo(42L);
        assertThat(captor.getValue().getMode()).isEqualTo("chat");
        assertThat(captor.getValue().getTitle()).isEqualTo("新会话");
        assertThat(vo.title()).isEqualTo("新会话");
    }

    @Test
    void createReusesExistingEmptySession() {
        ChatSession empty = session(5L, 42L, "chat", "新会话");
        when(sessionMapper.selectList(any())).thenReturn(List.of(empty));
        when(messageMapper.selectList(any())).thenReturn(List.of());

        ChatSessionVO vo = service.create(new CreateChatSessionRequest("chat", ""));

        verify(sessionMapper, never()).insert(any(ChatSession.class));
        assertThat(vo.id()).isEqualTo(5L);
    }

    @Test
    void createDoesNotReuseSessionWithMessages() {
        ChatSession used = session(6L, 42L, "chat", "有内容");
        when(sessionMapper.selectList(any())).thenReturn(List.of(used));
        ChatMessage msg = new ChatMessage();
        msg.setSessionId(6L);
        when(messageMapper.selectList(any())).thenReturn(List.of(msg));
        when(sessionMapper.selectById(any())).thenAnswer(inv -> session(7L, 42L, "chat", "新会话"));

        service.create(new CreateChatSessionRequest("chat", ""));

        verify(sessionMapper).insert(any(ChatSession.class));
    }

    @Test
    void updateChangesTitleAndScope() throws Exception {
        ChatSession session = session(9L, 42L, "chat", "旧标题");
        when(sessionMapper.selectOne(any())).thenReturn(session);
        when(sessionMapper.selectById(9L)).thenReturn(session);
        com.aireview.dto.UpdateChatSessionRequest request =
            new com.aireview.dto.UpdateChatSessionRequest("新标题", new SelectedScope(3L, null));

        ChatSessionVO vo = service.update(9L, request);

        assertThat(session.getTitle()).isEqualTo("新标题");
        assertThat(session.getSelectedScope()).contains("knowledgeBaseId");
        verify(sessionMapper).updateById(session);
        assertThat(vo.id()).isEqualTo(9L);
    }

    @Test
    void loadSessionRejectsOtherUsersSession() {
        when(sessionMapper.selectOne(any())).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
            () -> service.messages(9L));

        assertThat(exception.getCode()).isEqualTo(404);
    }

    @Test
    void askChatPersistsTwoMessages() {
        ChatSession session = session(7L, 42L, "chat", "聊天");
        when(sessionMapper.selectOne(any())).thenReturn(session);
        when(messageMapper.insert(any(ChatMessage.class))).thenAnswer(inv -> null);
        when(messageMapper.selectById(any())).thenAnswer(inv -> {
            ChatMessage m = new ChatMessage();
            m.setId(100L);
            m.setSessionId(7L);
            m.setRole("user");
            m.setContent("你好");
            return m;
        });
        when(modelClientProvider.chatWithMessages(isNull(), anyList(),
            eq(ModelClientProvider.SCENE_CHAT), isNull()))
            .thenReturn("你好！有什么可以帮你？");

        AskResultVO result = service.askChat(7L, new AskQuestionRequest("  你好  "));

        assertThat(result.userMessage().content()).isEqualTo("你好");
        assertThat(result.assistantMessage()).isNotNull();
        verify(messageMapper, org.mockito.Mockito.times(2)).insert(any(ChatMessage.class));
    }

    @Test
    void firstMessageSetsTitleAndTime() {
        ChatSession session = session(7L, 42L, "chat", "新会话");
        when(sessionMapper.selectOne(any())).thenReturn(session);
        when(messageMapper.selectCount(any())).thenReturn(0L);
        ChatMessage userMessage = new ChatMessage();
        userMessage.setId(100L);
        userMessage.setSessionId(7L);
        userMessage.setRole("user");
        userMessage.setContent("请问差旅报销标准是什么？");
        userMessage.setCreatedAt(java.time.LocalDateTime.of(2026, 12, 9, 14, 0, 0));
        when(messageMapper.selectById(any())).thenReturn(userMessage);
        when(modelClientProvider.chatWithMessages(isNull(), anyList(),
            eq(ModelClientProvider.SCENE_CHAT), isNull())).thenReturn("回答");
        when(modelClientProvider.summarizeTitle(anyString(), isNull())).thenReturn("差旅报销标准咨询");

        AskResultVO result = service.askChat(7L, new AskQuestionRequest("请问差旅报销标准是什么？"));

        assertThat(result.session().title()).isEqualTo("差旅报销标准咨询");
        assertThat(result.session().firstMessageAt()).isEqualTo(userMessage.getCreatedAt());
        verify(sessionMapper).updateById(session);
    }

    @Test
    void firstMessageFallsBackToQuestionWhenSummaryFails() {
        ChatSession session = session(7L, 42L, "chat", "新会话");
        when(sessionMapper.selectOne(any())).thenReturn(session);
        when(messageMapper.selectCount(any())).thenReturn(0L);
        ChatMessage userMessage = new ChatMessage();
        userMessage.setId(100L);
        userMessage.setSessionId(7L);
        userMessage.setRole("user");
        userMessage.setContent("这是一条模型摘要失败时的长提问内容");
        java.util.Map<Long, ChatMessage> stored = new java.util.HashMap<>();
        final long[] nextId = {100L};
        when(messageMapper.insert(any(ChatMessage.class))).thenAnswer(inv -> {
            ChatMessage message = inv.getArgument(0);
            message.setId(nextId[0]++);
            stored.put(message.getId(), message);
            return 1;
        });
        when(messageMapper.selectById(any())).thenAnswer(inv ->
            stored.getOrDefault(inv.getArgument(0), userMessage));
        when(modelClientProvider.chatWithMessages(isNull(), anyList(),
            eq(ModelClientProvider.SCENE_CHAT), isNull())).thenReturn("回答");
        when(modelClientProvider.summarizeTitle(anyString(), isNull()))
            .thenThrow(new RuntimeException("模型不可用"));

        AskResultVO result = service.askChat(7L, new AskQuestionRequest("这是一条模型摘要失败时的长提问内容"));

        assertThat(result.session().title()).isEqualTo("这是一条模型摘要失败时的长提问内容");
        assertThat(result.assistantMessage().content()).isEqualTo("回答");
    }

    @Test
    void laterMessagesDoNotChangeTitle() {
        ChatSession session = session(7L, 42L, "chat", "自定义标题");
        when(sessionMapper.selectOne(any())).thenReturn(session);
        when(messageMapper.selectCount(any())).thenReturn(3L);
        ChatMessage userMessage = new ChatMessage();
        userMessage.setId(101L);
        userMessage.setSessionId(7L);
        userMessage.setContent("第二批问题");
        when(messageMapper.selectById(any())).thenReturn(userMessage);
        when(modelClientProvider.chatWithMessages(isNull(), anyList(),
            eq(ModelClientProvider.SCENE_CHAT), isNull())).thenReturn("回答");

        AskResultVO result = service.askChat(7L, new AskQuestionRequest("第二批问题"));

        assertThat(result.session().title()).isEqualTo("自定义标题");
        // 非首条消息也要刷新活跃时间，供列表「最近消息置顶」使用
        ArgumentCaptor<ChatSession> captor = ArgumentCaptor.forClass(ChatSession.class);
        verify(sessionMapper).updateById(captor.capture());
        assertThat(captor.getValue().getUpdatedAt()).isNotNull();
        assertThat(captor.getValue().getFirstMessageAt()).isNull();
    }

    @Test
    void askRagWithKnowledgeBaseDelegatesAndPersistsScope() {
        ChatSession session = session(8L, 42L, "rag", "问答");
        when(sessionMapper.selectOne(any())).thenReturn(session);
        when(messageMapper.selectById(any())).thenAnswer(inv -> {
            ChatMessage m = new ChatMessage();
            m.setId(200L);
            m.setSessionId(8L);
            return m;
        });
        when(knowledgeBaseAskService.ask(eq(3L), any()))
            .thenReturn(new KnowledgeBaseAskResponse("答案", List.of()));

        AskRagRequest request = new AskRagRequest("问题", new SelectedScope(3L, null));
        AskResultVO result = service.askRag(8L, request);

        assertThat(result.assistantMessage()).isNotNull();
        verify(knowledgeBaseAskService).ask(eq(3L), any());
        ArgumentCaptor<ChatSession> captor = ArgumentCaptor.forClass(ChatSession.class);
        verify(sessionMapper).updateById(captor.capture());
        assertThat(captor.getValue().getSelectedScope()).contains("knowledgeBaseId");
    }

    @Test
    void askRagRejectsEmptyScope() {
        ChatSession session = session(8L, 42L, "rag", "问答");
        when(sessionMapper.selectOne(any())).thenReturn(session);
        when(messageMapper.selectById(any())).thenReturn(new ChatMessage());

        BusinessException exception = assertThrows(BusinessException.class,
            () -> service.askRag(8L, new AskRagRequest("问题", new SelectedScope(null, List.of()))));

        assertThat(exception.getCode()).isEqualTo(400);
        verify(knowledgeBaseAskService, never()).ask(any(), any());
    }

    private static ChatSession session(long id, long userId, String mode, String title) {
        ChatSession session = new ChatSession();
        session.setId(id);
        session.setUserId(userId);
        session.setMode(mode);
        session.setTitle(title);
        return session;
    }
}
