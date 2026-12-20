package com.aireview.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aireview.dto.BackupVerifyVO;
import com.aireview.dto.RestoreResultVO;
import com.aireview.entity.Document;
import com.aireview.entity.Note;
import com.aireview.index.IndexingService;
import com.aireview.index.ResourceType;
import com.aireview.mapper.DocumentMapper;
import com.aireview.mapper.NoteMapper;
import com.aireview.persistence.RestoreWriter;
import com.aireview.search.NoteSearchService;
import com.aireview.service.BackupService;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;

class RestoreServiceImplTest {
    private final BackupService backup = mock(BackupService.class);
    private final RestoreWriter writer = mock(RestoreWriter.class);
    private final NoteMapper notes = mock(NoteMapper.class);
    private final DocumentMapper documents = mock(DocumentMapper.class);
    private final IndexingService indexing = mock(IndexingService.class);
    private final NoteSearchService search = mock(NoteSearchService.class);
    private final TaskExecutor executor = mock(TaskExecutor.class);
    private final RestoreServiceImpl service =
        new RestoreServiceImpl(backup, writer, notes, documents, indexing, search, executor);
    private final List<Note> restoredNotes = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(backup.verify(1)).thenReturn(BackupVerifyVO.ok());
        when(backup.resolveArchive(1)).thenReturn(Path.of("archive.zip"));
        when(writer.write(any())).thenReturn(new RestoreResultVO(20, 99));
        for (long id = 1; id <= 8; id++) {
            Note note = new Note();
            note.setId(id);
            note.setUserId(7L);
            restoredNotes.add(note);
        }
        Document document = new Document();
        document.setId(9L);
        document.setUserId(7L);
        when(notes.selectList(null)).thenReturn(restoredNotes);
        when(documents.selectList(null)).thenReturn(List.of(document));
    }

    @Test
    void submitsOneJobAndAttemptsEveryRebuildEvenWhenOneFails() {
        List<Runnable> jobs = new ArrayList<>();
        doAnswer(invocation -> { jobs.add(invocation.getArgument(0)); return null; })
            .when(executor).execute(any());
        doThrow(new IllegalStateException("index unavailable")).when(indexing).indexNow(ResourceType.NOTE, 1, 7);

        RestoreResultVO result = service.restore(1);

        assertThat(jobs).hasSize(1);
        assertThat(result.reindexScheduled()).isEqualTo(9);
        jobs.get(0).run();
        InOrder order = inOrder(search, indexing);
        order.verify(search).rebuildAll();
        order.verify(indexing).indexNow(ResourceType.NOTE, 1, 7);
        for (long id = 2; id <= 8; id++) {
            verify(indexing).indexNow(ResourceType.NOTE, id, 7);
        }
        verify(indexing).indexNow(ResourceType.DOCUMENT, 9, 7);
    }

    @Test
    void executesRebuildInlineIfExecutorRejectsTheBatch() {
        doThrow(new TaskRejectedException("queue full")).when(executor).execute(any());

        RestoreResultVO result = service.restore(1);

        assertThat(result.reindexScheduled()).isEqualTo(9);
        verify(executor, times(1)).execute(any());
        verify(search).rebuildAll();
        for (long id = 1; id <= 8; id++) {
            verify(indexing).indexNow(ResourceType.NOTE, id, 7);
        }
        verify(indexing).indexNow(ResourceType.DOCUMENT, 9, 7);
    }

    @Test
    void searchFailureDoesNotPreventVectorRebuilds() {
        doThrow(new TaskRejectedException("queue full")).when(executor).execute(any());
        when(search.rebuildAll()).thenThrow(new IllegalStateException("search unavailable"));

        service.restore(1);

        verify(indexing).indexNow(ResourceType.NOTE, 8, 7);
        verify(indexing).indexNow(ResourceType.DOCUMENT, 9, 7);
    }
}
