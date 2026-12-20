package com.aireview.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aireview.dto.NoteCreateRequest;
import com.aireview.entity.Note;
import com.aireview.index.IndexingService;
import com.aireview.mapper.NoteMapper;
import com.aireview.mapper.NoteTombstoneMapper;
import com.aireview.search.NoteSearchService;
import com.aireview.security.OwnershipService;
import com.aireview.service.impl.NoteServiceImpl;
import com.aireview.util.TransactionSynchronizationExecutor;
import com.aireview.util.UserContext;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class NoteCreationTransactionTest {
    private final NoteMapper notes = mock(NoteMapper.class);
    private final NoteTombstoneMapper tombstones = mock(NoteTombstoneMapper.class);
    private final NoteSearchService search = mock(NoteSearchService.class);
    private final NoteServiceImpl service = new NoteServiceImpl(notes, mock(IndexingService.class),
        mock(KnowledgeBaseService.class), mock(OwnershipService.class), search, tombstones,
        new TransactionSynchronizationExecutor());
    private final AtomicReference<Note> inserted = new AtomicReference<>();

    @BeforeEach
    void startTransaction() {
        UserContext.set(7L);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        doAnswer(invocation -> {
            Note note = invocation.getArgument(0);
            note.setId(42L);
            inserted.set(note);
            return 1;
        }).when(notes).insert(any(Note.class));
    }

    @AfterEach
    void cleanup() {
        TransactionSynchronizationManager.clearSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(false);
        UserContext.clear();
    }

    @Test
    void indexesCreatedNoteOnlyAfterCommit() throws Exception {
        when(tombstones.findVersion(42)).thenReturn(5L);
        when(notes.selectById(42L)).thenAnswer(invocation -> inserted.get());

        assertThat(NoteServiceImpl.class.getMethod("create", NoteCreateRequest.class)
            .getAnnotation(Transactional.class)).isNotNull();
        service.create(new NoteCreateRequest("title", "body"));

        verify(notes).bumpSearchVersion(42L, 6L);
        verify(search, never()).upsert(any());
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(search).upsert(inserted.get());
        assertThat(inserted.get().getSearchVersion()).isEqualTo(6);
    }

    @Test
    void doesNotIndexWhenTransactionRollsBack() {
        when(notes.selectById(42L)).thenAnswer(invocation -> inserted.get());
        service.create(new NoteCreateRequest("title", "body"));

        TransactionSynchronizationManager.getSynchronizations()
            .forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        verify(search, never()).upsert(any());
    }

    @Test
    void doesNotScheduleIndexingWhenVersionLookupFails() {
        when(tombstones.findVersion(42)).thenThrow(new IllegalStateException("database unavailable"));

        assertThatThrownBy(() -> service.create(new NoteCreateRequest("title", "body")))
            .isInstanceOf(IllegalStateException.class);
        assertThat(TransactionSynchronizationManager.getSynchronizations()).isEmpty();
        verify(search, never()).upsert(any());
    }
}
