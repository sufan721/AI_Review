package com.aireview.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.aireview.dto.AttachmentStorageSetting;
import com.aireview.entity.Attachment;
import com.aireview.mapper.AttachmentBlobMapper;
import com.aireview.mapper.AttachmentMapper;
import com.aireview.security.OwnershipService;
import com.aireview.service.InstanceSettingService;
import com.aireview.util.UserContext;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class AttachmentFileTransactionTest {
    @TempDir Path directory;
    private final AttachmentMapper attachments = mock(AttachmentMapper.class);
    private final InstanceSettingService settings = mock(InstanceSettingService.class);
    private final AttachmentServiceImpl service = new AttachmentServiceImpl(attachments,
        mock(AttachmentBlobMapper.class), settings, mock(OwnershipService.class));
    private final AtomicReference<Attachment> inserted = new AtomicReference<>();

    @BeforeEach
    void startTransaction() {
        UserContext.set(7L);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        when(settings.getAttachmentStorage()).thenAnswer(invocation -> new AttachmentStorageSetting(
            AttachmentStorageSetting.Mode.LOCAL_FS, directory.toString(), 20));
    }

    @AfterEach
    void cleanup() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
        UserContext.clear();
    }

    @Test
    void uploadedFileIsRemovedWhenTransactionRollsBack() {
        prepareUpload();
        service.upload(upload());
        Path file = directory.resolve(inserted.get().getStorageKey());
        assertThat(file).exists();

        complete(TransactionSynchronization.STATUS_ROLLED_BACK);

        assertThat(file).doesNotExist();
    }

    @ParameterizedTest
    @ValueSource(ints = {TransactionSynchronization.STATUS_COMMITTED, TransactionSynchronization.STATUS_UNKNOWN})
    void uploadedFileSurvivesCommitAndUnknownCompletion(int status) {
        prepareUpload();
        service.upload(upload());
        Path file = directory.resolve(inserted.get().getStorageKey());

        complete(status);

        assertThat(file).exists();
    }

    @Test
    void uploadedFileIsRemovedWhenTheFinalDatabaseReadFails() {
        prepareUpload();
        when(attachments.selectById(42L)).thenThrow(new IllegalStateException("database failure"));

        assertThatThrownBy(() -> service.upload(upload())).isInstanceOf(IllegalStateException.class);
        Path file = directory.resolve(inserted.get().getStorageKey());
        assertThat(file).exists();
        complete(TransactionSynchronization.STATUS_ROLLED_BACK);
        assertThat(file).doesNotExist();
    }

    @Test
    void fileDeletionWaitsForCommit() throws Exception {
        Path file = prepareExistingFile();

        service.delete(42L);
        assertThat(file).exists();
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);

        assertThat(file).doesNotExist();
    }

    @Test
    void fileDeletionIsCancelledOnRollback() throws Exception {
        Path file = prepareExistingFile();

        service.delete(42L);
        complete(TransactionSynchronization.STATUS_ROLLED_BACK);

        assertThat(file).exists();
    }

    @Test
    void fileOperationsRequireAnActiveTransaction() {
        TransactionSynchronizationManager.clearSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(false);

        assertThatThrownBy(() -> service.upload(upload()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("需要事务");
    }

    private void prepareUpload() {
        doAnswer(invocation -> {
            Attachment attachment = invocation.getArgument(0);
            attachment.setId(42L);
            inserted.set(attachment);
            return 1;
        }).when(attachments).insert(any(Attachment.class));
        when(attachments.selectById(42L)).thenAnswer(invocation -> inserted.get());
    }

    private Path prepareExistingFile() throws Exception {
        Path file = directory.resolve("existing.txt");
        Files.writeString(file, "data");
        Attachment attachment = new Attachment();
        attachment.setId(42L);
        attachment.setUserId(7L);
        attachment.setStorageMode("LOCAL_FS");
        attachment.setStorageKey("existing.txt");
        when(attachments.selectOne(any())).thenReturn(attachment);
        return file;
    }

    private static MockMultipartFile upload() {
        return new MockMultipartFile("file", "note.txt", "text/plain", "data".getBytes(StandardCharsets.UTF_8));
    }

    private static void complete(int status) {
        TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCompletion(status));
    }
}
