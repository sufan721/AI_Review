package com.aireview.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.Result;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.UpdateResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.elasticsearch.core.search.TotalHitsRelation;
import com.aireview.entity.Note;
import com.aireview.mapper.NoteMapper;
import com.aireview.mapper.NoteTombstoneMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.io.IOException;
import java.util.List;
import java.util.function.Function;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class NoteSearchRebuildFailureTest {
    private final ElasticsearchClient client = mock(ElasticsearchClient.class);
    private final NoteMapper notes = mock(NoteMapper.class);
    private final NoteTombstoneMapper tombstones = mock(NoteTombstoneMapper.class);
    private final NoteSearchService service = spy(new NoteSearchService(client,
        new NoteSearchProperties("localhost", 9200, "notes"), notes, tombstones));

    @BeforeEach
    void skipIndexSetup() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Note.class);
        doNothing().when(service).ensureIndex();
    }

    @Test
    void reportsIndexWriteFailureInsteadOfCountingItAsSuccess() throws Exception {
        Note note = new Note();
        note.setId(42L);
        note.setUserId(7L);
        Page<Note> page = new Page<>(1, 500);
        page.setRecords(List.of(note));
        doReturn(page).when(notes).selectPage(any(), any());
        when(client.index(any(Function.class))).thenThrow(new IOException("unavailable"));

        assertThatThrownBy(service::rebuildAll)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("noteId=42")
            .hasCauseInstanceOf(IOException.class);
    }

    @Test
    void reportsReconciliationFailure() throws Exception {
        doReturn(new Page<Note>(1, 500)).when(notes).selectPage(any(), any());
        when(client.search(any(Function.class), eq(NoteSearchDoc.class)))
            .thenThrow(new IOException("unavailable"));

        assertThatThrownBy(service::rebuildAll)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("孤儿对账失败")
            .hasCauseInstanceOf(IOException.class);
    }

    @Test
    void refusesToReportSuccessWhenReconciliationExceedsScanLimit() throws Exception {
        doReturn(new Page<Note>(1, 500)).when(notes).selectPage(any(), any());
        SearchResponse<NoteSearchDoc> response = SearchResponse.of(r -> r
            .took(1).timedOut(false).shards(s -> s.total(1).successful(1).failed(0))
            .hits(h -> h.total(t -> t.value(10001).relation(TotalHitsRelation.Eq)).hits(List.of())));
        when(client.search(any(Function.class), eq(NoteSearchDoc.class))).thenReturn(response);

        assertThatThrownBy(service::rebuildAll)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("孤儿对账失败")
            .hasRootCauseMessage("全文搜索孤儿对账超出扫描上限或无法确定总数");
    }

    @Test
    void reportsFailureToWriteAnOrphanTombstone() throws Exception {
        doReturn(new Page<Note>(1, 500)).when(notes).selectPage(any(), any());
        NoteSearchDoc doc = new NoteSearchDoc(42, 7, "title", "content", false, false, 1, false, null);
        Hit<NoteSearchDoc> hit = Hit.of(h -> h.index("notes").id("42").source(doc));
        SearchResponse<NoteSearchDoc> response = SearchResponse.of(r -> r
            .took(1).timedOut(false).shards(s -> s.total(1).successful(1).failed(0))
            .hits(h -> h.total(t -> t.value(1).relation(TotalHitsRelation.Eq)).hits(List.of(hit))));
        when(client.search(any(Function.class), eq(NoteSearchDoc.class))).thenReturn(response);
        when(notes.selectList(any())).thenReturn(List.of());
        when(client.update(any(Function.class), eq(NoteSearchDoc.class)))
            .thenThrow(new IOException("unavailable"));

        assertThatThrownBy(service::rebuildAll)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("孤儿对账失败")
            .hasCauseInstanceOf(IOException.class);
    }

    @Test
    void reportsPartialSearchResultsAsFailure() throws Exception {
        doReturn(new Page<Note>(1, 500)).when(notes).selectPage(any(), any());
        SearchResponse<NoteSearchDoc> response = SearchResponse.of(r -> r
            .took(1).timedOut(true).shards(s -> s.total(1).successful(1).failed(0))
            .hits(h -> h.total(t -> t.value(0).relation(TotalHitsRelation.Eq)).hits(List.of())));
        when(client.search(any(Function.class), eq(NoteSearchDoc.class))).thenReturn(response);

        assertThatThrownBy(service::rebuildAll)
            .isInstanceOf(IllegalStateException.class)
            .hasRootCauseMessage("全文搜索孤儿对账超时或分片查询失败");
    }

    @Test
    void reportsOrphanTombstoneNoopInsteadOfCountingItAsDeleted() throws Exception {
        doReturn(new Page<Note>(1, 500)).when(notes).selectPage(any(), any());
        NoteSearchDoc doc = new NoteSearchDoc(42, 7, "title", "content", false, false, 5, false, null);
        Hit<NoteSearchDoc> hit = Hit.of(h -> h.index("notes").id("42").source(doc));
        SearchResponse<NoteSearchDoc> response = SearchResponse.of(r -> r
            .took(1).timedOut(false).shards(s -> s.total(1).successful(1).failed(0))
            .hits(h -> h.total(t -> t.value(1).relation(TotalHitsRelation.Eq)).hits(List.of(hit))));
        when(client.search(any(Function.class), eq(NoteSearchDoc.class))).thenReturn(response);
        when(notes.selectList(any())).thenReturn(List.of());
        when(tombstones.findVersion(42)).thenReturn(2L);
        UpdateResponse<NoteSearchDoc> update = mock(UpdateResponse.class);
        when(update.result()).thenReturn(Result.NoOp);
        when(client.update(any(Function.class), eq(NoteSearchDoc.class))).thenReturn(update);

        assertThatThrownBy(service::rebuildAll)
            .isInstanceOf(IllegalStateException.class)
            .hasRootCauseMessage("孤儿删除标记未生效 noteId=42");
    }

    @Test
    void countsOrphanOnlyAfterSuccessfulTombstoneWrite() throws Exception {
        doReturn(new Page<Note>(1, 500)).when(notes).selectPage(any(), any());
        NoteSearchDoc doc = new NoteSearchDoc(42, 7, "title", "content", false, false, 1, false, null);
        Hit<NoteSearchDoc> hit = Hit.of(h -> h.index("notes").id("42").source(doc));
        SearchResponse<NoteSearchDoc> response = SearchResponse.of(r -> r
            .took(1).timedOut(false).shards(s -> s.total(1).successful(1).failed(0))
            .hits(h -> h.total(t -> t.value(1).relation(TotalHitsRelation.Eq)).hits(List.of(hit))));
        when(client.search(any(Function.class), eq(NoteSearchDoc.class))).thenReturn(response);
        when(notes.selectList(any())).thenReturn(List.of());
        UpdateResponse<NoteSearchDoc> update = mock(UpdateResponse.class);
        when(update.result()).thenReturn(Result.Updated);
        when(client.update(any(Function.class), eq(NoteSearchDoc.class))).thenReturn(update);

        assertThat(service.rebuildAll().orphaned()).isEqualTo(1);
    }
}
