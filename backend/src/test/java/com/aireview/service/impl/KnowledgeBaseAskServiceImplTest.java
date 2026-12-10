package com.aireview.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aireview.common.BusinessException;
import com.aireview.dto.KnowledgeBaseAskRequest;
import com.aireview.dto.KnowledgeBaseAskResponse;
import com.aireview.entity.Document;
import com.aireview.entity.KnowledgeBase;
import com.aireview.entity.KnowledgeBaseResource;
import com.aireview.entity.Note;
import com.aireview.index.IndexingException;
import com.aireview.index.ModelClientProvider;
import com.aireview.index.ResourceType;
import com.aireview.index.VectorHit;
import com.aireview.index.VectorSearchFilter;
import com.aireview.index.VectorStore;
import com.aireview.mapper.DocumentMapper;
import com.aireview.mapper.KnowledgeBaseMapper;
import com.aireview.mapper.KnowledgeBaseMemberMapper;
import com.aireview.mapper.KnowledgeBaseResourceMapper;
import com.aireview.mapper.NoteMapper;
import com.aireview.util.UserContext;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class KnowledgeBaseAskServiceImplTest {
    @Mock private KnowledgeBaseMapper knowledgeBaseMapper;
    @Mock private KnowledgeBaseMemberMapper memberMapper;
    @Mock private KnowledgeBaseResourceMapper resourceMapper;
    @Mock private NoteMapper noteMapper;
    @Mock private DocumentMapper documentMapper;
    @Mock private VectorStore vectorStore;
    @Mock private ModelClientProvider modelClientProvider;

    private KnowledgeBaseAskServiceImpl service;

    @BeforeEach
    void setUp() {
        UserContext.set(42L);
        // 提问现在要求成员身份：默认让 42 号用户是该知识库成员
        when(memberMapper.selectCount(any())).thenReturn(1L);
        service = new KnowledgeBaseAskServiceImpl(knowledgeBaseMapper, memberMapper, resourceMapper,
            noteMapper, documentMapper, vectorStore, modelClientProvider, 3, 5);
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void throwsWhenKnowledgeBaseMissing() {
        when(knowledgeBaseMapper.selectById(10L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
            () -> service.ask(10L, new KnowledgeBaseAskRequest("问题")));

        assertThat(exception.getCode()).isEqualTo(404);
    }

    @Test
    void fallsBackToChatWhenNoIndexedResources() {
        // 空知识库不再报 400「请先添加资料」，而是照常按普通聊天回答
        when(knowledgeBaseMapper.selectById(10L)).thenReturn(new KnowledgeBase());
        when(resourceMapper.selectList(any())).thenReturn(List.of());
        when(modelClientProvider.chatWithMessages(isNull(), anyList(),
            eq(ModelClientProvider.SCENE_CHAT), isNull())).thenReturn("普通聊天回答");

        KnowledgeBaseAskResponse response = service.ask(10L, new KnowledgeBaseAskRequest("问题"));

        assertThat(response.answer()).isEqualTo("普通聊天回答");
        assertThat(response.citations()).isEmpty();
    }

    @Test
    void prepareMarksFallbackInsteadOfThrowing() {
        when(knowledgeBaseMapper.selectById(10L)).thenReturn(new KnowledgeBase());
        when(resourceMapper.selectList(any())).thenReturn(List.of());

        var context = service.prepare(10L, new KnowledgeBaseAskRequest("问题"));

        assertThat(context.fallbackToChat()).isTrue();
        assertThat(context.noHitAnswer()).isNull();
    }

    @Test
    void returnsAnswerWithCitations() {
        when(knowledgeBaseMapper.selectById(10L)).thenReturn(new KnowledgeBase());
        when(resourceMapper.selectList(any())).thenReturn(List.of(
            resource(1L, "NOTE"), resource(2L, "DOCUMENT")));
        when(noteMapper.selectBatchIds(anyList())).thenReturn(List.of(note(1L, 7L, 3, "笔记A")));
        when(documentMapper.selectBatchIds(anyList())).thenReturn(List.of(document(2L, 9L, 5, "文件B")));
        when(modelClientProvider.embed(anyList())).thenReturn(List.of(new float[] {0.5f}));
        when(vectorStore.search(any(), any())).thenReturn(List.of(
            new VectorHit(100L, 1L, 3, "片段内容", 0.9f)));
        when(modelClientProvider.chatWithMessages(any(), anyList(),
            eq(ModelClientProvider.SCENE_RAG), isNull())).thenReturn("回答内容");

        KnowledgeBaseAskResponse response = service.ask(10L, new KnowledgeBaseAskRequest("问题"));

        assertThat(response.answer()).isEqualTo("回答内容");
        assertThat(response.citations()).hasSize(2);
        assertThat(response.citations().get(0).resourceName()).isEqualTo("笔记A");
        assertThat(response.citations().get(1).resourceName()).isEqualTo("文件B");
    }

    @Test
    void searchesByResourceOwnerNotAsker() {
        when(knowledgeBaseMapper.selectById(10L)).thenReturn(new KnowledgeBase());
        when(resourceMapper.selectList(any())).thenReturn(List.of(resource(1L, "NOTE")));
        when(noteMapper.selectBatchIds(anyList())).thenReturn(List.of(note(1L, 7L, 3, "笔记A")));
        when(modelClientProvider.embed(anyList())).thenReturn(List.of(new float[] {0.5f}));
        when(vectorStore.search(any(), any())).thenReturn(List.of(
            new VectorHit(100L, 1L, 3, "片段内容", 0.9f)));
        when(modelClientProvider.chatWithMessages(any(), anyList(),
            eq(ModelClientProvider.SCENE_RAG), isNull())).thenReturn("回答内容");

        service.ask(10L, new KnowledgeBaseAskRequest("问题"));

        ArgumentCaptor<VectorSearchFilter> filterCaptor = ArgumentCaptor.forClass(VectorSearchFilter.class);
        verify(vectorStore).search(filterCaptor.capture(), any());
        // 提问者是 42，但检索必须按资料拥有者 7 过滤
        assertThat(filterCaptor.getValue().userId()).isEqualTo(7L);
    }

    @Test
    void returnsNotFoundWhenNoHits() {
        when(knowledgeBaseMapper.selectById(10L)).thenReturn(new KnowledgeBase());
        when(resourceMapper.selectList(any())).thenReturn(List.of(resource(1L, "NOTE")));
        when(noteMapper.selectBatchIds(anyList())).thenReturn(List.of(note(1L, 7L, 3, "笔记A")));
        when(modelClientProvider.embed(anyList())).thenReturn(List.of(new float[] {0.5f}));
        when(vectorStore.search(any(), any())).thenReturn(List.of());

        KnowledgeBaseAskResponse response = service.ask(10L, new KnowledgeBaseAskRequest("问题"));

        assertThat(response.answer()).contains("未找到");
        assertThat(response.citations()).isEmpty();
    }

    @Test
    void mapsEmbeddingFailureToUnavailable() {
        when(knowledgeBaseMapper.selectById(10L)).thenReturn(new KnowledgeBase());
        when(resourceMapper.selectList(any())).thenReturn(List.of(resource(1L, "NOTE")));
        when(noteMapper.selectBatchIds(anyList())).thenReturn(List.of(note(1L, 7L, 3, "笔记A")));
        when(modelClientProvider.embed(anyList())).thenThrow(new IndexingException("嵌入失败"));

        BusinessException exception = assertThrows(BusinessException.class,
            () -> service.ask(10L, new KnowledgeBaseAskRequest("问题")));

        assertThat(exception.getCode()).isEqualTo(503);
    }

    @Test
    void mapsChatFailureToUnavailable() {
        when(knowledgeBaseMapper.selectById(10L)).thenReturn(new KnowledgeBase());
        when(resourceMapper.selectList(any())).thenReturn(List.of(resource(1L, "NOTE")));
        when(noteMapper.selectBatchIds(anyList())).thenReturn(List.of(note(1L, 7L, 3, "笔记A")));
        when(modelClientProvider.embed(anyList())).thenReturn(List.of(new float[] {0.5f}));
        when(vectorStore.search(any(), any())).thenReturn(List.of(
            new VectorHit(100L, 1L, 3, "片段内容", 0.9f)));
        when(modelClientProvider.chatWithMessages(any(), anyList(),
            eq(ModelClientProvider.SCENE_RAG), isNull()))
            .thenThrow(new IndexingException("文本模型失败"));

        BusinessException exception = assertThrows(BusinessException.class,
            () -> service.ask(10L, new KnowledgeBaseAskRequest("问题")));

        assertThat(exception.getCode()).isEqualTo(503);
    }

    @Test
    void mapsVectorSearchFailureToUnavailable() {
        when(knowledgeBaseMapper.selectById(10L)).thenReturn(new KnowledgeBase());
        when(resourceMapper.selectList(any())).thenReturn(List.of(resource(1L, "NOTE")));
        when(noteMapper.selectBatchIds(anyList())).thenReturn(List.of(note(1L, 7L, 3, "笔记A")));
        when(modelClientProvider.embed(anyList())).thenReturn(List.of(new float[] {0.5f}));
        when(vectorStore.search(any(), any())).thenThrow(new RuntimeException("milvus down"));

        BusinessException exception = assertThrows(BusinessException.class,
            () -> service.ask(10L, new KnowledgeBaseAskRequest("问题")));

        assertThat(exception.getCode()).isEqualTo(503);
    }

    private static KnowledgeBaseResource resource(long resourceId, String resourceType) {
        KnowledgeBaseResource resource = new KnowledgeBaseResource();
        resource.setKnowledgeBaseId(10L);
        resource.setResourceType(resourceType);
        resource.setResourceId(resourceId);
        return resource;
    }

    private static Note note(long id, long userId, int contentVersion, String title) {
        Note note = new Note();
        note.setId(id);
        note.setUserId(userId);
        note.setContentVersion(contentVersion);
        note.setTitle(title);
        note.setIndexStatus("INDEXED");
        return note;
    }

    private static Document document(long id, long userId, int contentVersion, String fileName) {
        Document document = new Document();
        document.setId(id);
        document.setUserId(userId);
        document.setContentVersion(contentVersion);
        document.setFileName(fileName);
        document.setIndexStatus("INDEXED");
        return document;
    }
}
