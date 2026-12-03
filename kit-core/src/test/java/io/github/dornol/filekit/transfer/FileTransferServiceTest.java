package io.github.dornol.filekit.transfer;

import io.github.dornol.filekit.domain.FileFormat;
import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.event.FileEventPublisher;
import io.github.dornol.filekit.quota.QuotaChecker;
import io.github.dornol.filekit.spi.FileEventListener;
import io.github.dornol.filekit.spi.FileMetadataRepository;
import io.github.dornol.filekit.storage.FileStorage;
import io.github.dornol.filekit.storage.FileStorageException;
import io.github.dornol.filekit.storage.FileStorageResolver;
import io.github.dornol.filekit.storage.FileUploadCommand;
import io.github.dornol.filekit.storage.memory.InMemoryFileStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileTransferServiceTest {

    enum StorageType { LOCAL, S3 }

    FileMetadataRepository metadataRepository = mock(FileMetadataRepository.class);
    FileStorageResolver storageResolver = mock(FileStorageResolver.class);
    FileStorage sourceStorage = mock(FileStorage.class);
    FileStorage targetStorage = mock(FileStorage.class);

    FileTransferService service;

    private final FileMetadata sourceMetadata = new FileMetadata(
            "source-key", "test.txt", 5, "checksum123",
            new FileFormat("text/plain", "txt", "text"),
            new FileLocation("source-bucket", "obj-key", StorageType.LOCAL)
    );

    @BeforeEach
    void setUp() {
        service = FileTransferService.builder(metadataRepository, storageResolver).build();
    }

    private void setupCopyMocks() {
        when(metadataRepository.getByKey("source-key")).thenReturn(sourceMetadata);
        when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(sourceStorage);
        when(storageResolver.resolve(StorageType.S3)).thenReturn(targetStorage);
        when(sourceStorage.load(sourceMetadata)).thenReturn(new ByteArrayInputStream("hello".getBytes()));
        when(targetStorage.upload(any(FileUploadCommand.class)))
                .thenReturn(new FileLocation("target-bucket", "new-obj-key", StorageType.S3));
        when(metadataRepository.save(any(FileMetadata.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    // ── Copy ────────────────────────────────────────────────────────

    @Nested
    class Copy {

        @Test
        void createsNewKeyAndPreservesMetadata() {
            setupCopyMocks();

            FileMetadata copied = service.copy("source-key", StorageType.S3, "target-bucket");

            assertNotNull(copied);
            assertNotEquals("source-key", copied.key());
            assertEquals("test.txt", copied.name());
            assertEquals(5, copied.size());
            assertEquals("checksum123", copied.checksum());
            assertEquals("text/plain", copied.format().mimeType());
            assertEquals("txt", copied.format().extension());
            assertEquals("text", copied.format().primaryType());
            assertEquals("target-bucket", copied.location().bucket());
        }

        @Test
        void newKeyIsUuidFormat() {
            setupCopyMocks();

            FileMetadata copied = service.copy("source-key", StorageType.S3, "target-bucket");

            // UUID format: 8-4-4-4-12
            assertTrue(copied.key().matches(
                    "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"));
        }

        @Test
        void uploadsToTargetStorage() {
            setupCopyMocks();

            service.copy("source-key", StorageType.S3, "target-bucket");

            ArgumentCaptor<FileUploadCommand> captor = ArgumentCaptor.forClass(FileUploadCommand.class);
            verify(targetStorage).upload(captor.capture());

            FileUploadCommand cmd = captor.getValue();
            assertEquals("test.txt", cmd.originalFilename());
            assertEquals("text/plain", cmd.mimeType());
            assertEquals("txt", cmd.extension());
            assertEquals("target-bucket", cmd.bucket());
            assertEquals(5, cmd.contentLength());
        }

        @Test
        void sourceRemainsAfterCopy() {
            setupCopyMocks();

            service.copy("source-key", StorageType.S3, "target-bucket");

            verify(sourceStorage, never()).delete(any());
            verify(metadataRepository, never()).deleteByKey("source-key");
        }

        @Test
        void savesNewMetadata() {
            setupCopyMocks();

            service.copy("source-key", StorageType.S3, "target-bucket");

            ArgumentCaptor<FileMetadata> captor = ArgumentCaptor.forClass(FileMetadata.class);
            verify(metadataRepository).save(captor.capture());

            FileMetadata saved = captor.getValue();
            assertNotEquals("source-key", saved.key());
            assertEquals("test.txt", saved.name());
            assertEquals("checksum123", saved.checksum());
        }

        @Test
        void copyToSameStorageType() {
            when(metadataRepository.getByKey("source-key")).thenReturn(sourceMetadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(sourceStorage);
            when(sourceStorage.load(sourceMetadata)).thenReturn(new ByteArrayInputStream("hello".getBytes()));
            when(sourceStorage.upload(any(FileUploadCommand.class)))
                    .thenReturn(new FileLocation("other-bucket", "new-obj-key", StorageType.LOCAL));
            when(metadataRepository.save(any(FileMetadata.class))).thenAnswer(inv -> inv.getArgument(0));

            FileMetadata copied = service.copy("source-key", StorageType.LOCAL, "other-bucket");

            assertNotNull(copied);
            assertNotEquals("source-key", copied.key());
            assertEquals("other-bucket", copied.location().bucket());
        }

        @Test
        void throwsWhenFileNotFound() {
            when(metadataRepository.getByKey("missing")).thenThrow(
                    new FileStorageException(FileStorageException.FILE_NOT_FOUND, "File not found"));

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> service.copy("missing", StorageType.S3, "bucket"));
            assertEquals(FileStorageException.FILE_NOT_FOUND, ex.getMessageKey());
        }

        @Test
        void throwsWhenStorageNotFound() {
            when(metadataRepository.getByKey("source-key")).thenReturn(sourceMetadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(sourceStorage);
            when(storageResolver.resolve(StorageType.S3)).thenThrow(
                    new FileStorageException(FileStorageException.STORAGE_NOT_FOUND, "Storage not found"));

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> service.copy("source-key", StorageType.S3, "bucket"));
            assertEquals(FileStorageException.STORAGE_NOT_FOUND, ex.getMessageKey());
        }

        @Test
        void throwsWhenUploadFails() {
            when(metadataRepository.getByKey("source-key")).thenReturn(sourceMetadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(sourceStorage);
            when(storageResolver.resolve(StorageType.S3)).thenReturn(targetStorage);
            when(sourceStorage.load(sourceMetadata)).thenReturn(new ByteArrayInputStream("hello".getBytes()));
            when(targetStorage.upload(any(FileUploadCommand.class)))
                    .thenThrow(new FileStorageException(FileStorageException.UPLOAD_FAILED, "Upload failed"));

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> service.copy("source-key", StorageType.S3, "target-bucket"));
            assertEquals(FileStorageException.UPLOAD_FAILED, ex.getMessageKey());
        }

        @Test
        void uploadFails_doesNotDeleteFromTarget() {
            when(metadataRepository.getByKey("source-key")).thenReturn(sourceMetadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(sourceStorage);
            when(storageResolver.resolve(StorageType.S3)).thenReturn(targetStorage);
            when(sourceStorage.load(sourceMetadata)).thenReturn(new ByteArrayInputStream("hello".getBytes()));
            when(targetStorage.upload(any(FileUploadCommand.class)))
                    .thenThrow(new FileStorageException(FileStorageException.UPLOAD_FAILED, "Upload failed"));

            assertThrows(FileStorageException.class,
                    () -> service.copy("source-key", StorageType.S3, "target-bucket"));
            verify(targetStorage, never()).delete(any());
        }

        @Test
        void saveFails_deletesUploadedTargetObject() {
            // e.g. a unique checksum constraint rejecting the second record
            setupCopyMocks();
            RuntimeException constraint = new IllegalStateException("duplicate checksum");
            when(metadataRepository.save(any(FileMetadata.class))).thenThrow(constraint);

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> service.copy("source-key", StorageType.S3, "target-bucket"));

            assertEquals(FileStorageException.COPY_FAILED, ex.getMessageKey());
            assertEquals(constraint, ex.getCause());
            ArgumentCaptor<FileMetadata> deleted = ArgumentCaptor.forClass(FileMetadata.class);
            verify(targetStorage).delete(deleted.capture());
            assertEquals("target-bucket", deleted.getValue().location().bucket());
            assertEquals("new-obj-key", deleted.getValue().location().objectKey());
            verify(sourceStorage, never()).delete(any());
        }

        @Test
        void saveFailsWithFileStorageException_propagatedAsIs_andTargetCleaned() {
            setupCopyMocks();
            FileStorageException saveEx = new FileStorageException(FileStorageException.UPLOAD_FAILED, "db down");
            when(metadataRepository.save(any(FileMetadata.class))).thenThrow(saveEx);

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> service.copy("source-key", StorageType.S3, "target-bucket"));

            assertEquals(saveEx, ex);
            verify(targetStorage).delete(any(FileMetadata.class));
        }

        @Test
        void saveFails_andCleanupFails_cleanupErrorSuppressed() {
            setupCopyMocks();
            RuntimeException constraint = new IllegalStateException("duplicate checksum");
            RuntimeException cleanup = new IllegalStateException("cleanup failed");
            when(metadataRepository.save(any(FileMetadata.class))).thenThrow(constraint);
            doThrow(cleanup).when(targetStorage).delete(any(FileMetadata.class));

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> service.copy("source-key", StorageType.S3, "target-bucket"));

            assertEquals(constraint, ex.getCause());
            assertEquals(List.of(cleanup), List.of(constraint.getSuppressed()));
        }

        @Test
        void saveFails_noCopiedEvent() {
            FileEventListener listener = mock(FileEventListener.class);
            service = FileTransferService.builder(metadataRepository, storageResolver)
                    .eventPublisher(new FileEventPublisher(List.of(listener)))
                    .build();
            setupCopyMocks();
            when(metadataRepository.save(any(FileMetadata.class))).thenThrow(new IllegalStateException("dup"));

            assertThrows(FileStorageException.class,
                    () -> service.copy("source-key", StorageType.S3, "target-bucket"));
            verify(listener, never()).onCopied(any(), any());
        }
    }

    // ── Move ────────────────────────────────────────────────────────

    @Nested
    class Move {

        @Test
        void copiesAndDeletesSource() {
            setupCopyMocks();

            FileMetadata moved = service.move("source-key", StorageType.S3, "target-bucket");

            assertNotNull(moved);
            assertNotEquals("source-key", moved.key());
            assertEquals("test.txt", moved.name());
            verify(sourceStorage).delete(sourceMetadata);
            verify(metadataRepository).deleteByKey("source-key");
        }

        @Test
        void deletesMetadataBeforeStorage() {
            setupCopyMocks();

            service.move("source-key", StorageType.S3, "target-bucket");

            var order = inOrder(metadataRepository, sourceStorage);
            order.verify(metadataRepository).deleteByKey("source-key");
            order.verify(sourceStorage).delete(sourceMetadata);
        }

        @Test
        void movedMetadataHasNewLocation() {
            setupCopyMocks();

            FileMetadata moved = service.move("source-key", StorageType.S3, "target-bucket");

            assertEquals("target-bucket", moved.location().bucket());
        }

        @Test
        void throwsWhenFileNotFound() {
            when(metadataRepository.getByKey("missing")).thenThrow(
                    new FileStorageException(FileStorageException.FILE_NOT_FOUND, "File not found"));

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> service.move("missing", StorageType.S3, "bucket"));
            assertEquals(FileStorageException.FILE_NOT_FOUND, ex.getMessageKey());
        }

        @Test
        void throwsWhenSourceDeleteFails() {
            setupCopyMocks();
            doThrow(new RuntimeException("Delete failed"))
                    .when(sourceStorage).delete(sourceMetadata);

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> service.move("source-key", StorageType.S3, "target-bucket"));
            assertEquals(FileStorageException.MOVE_FAILED, ex.getMessageKey());
            assertNotNull(ex.getCause());
        }

        @Test
        void throwsWhenMetadataDeleteFails() {
            setupCopyMocks();
            doThrow(new RuntimeException("Metadata delete failed"))
                    .when(metadataRepository).deleteByKey("source-key");

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> service.move("source-key", StorageType.S3, "target-bucket"));
            assertEquals(FileStorageException.MOVE_FAILED, ex.getMessageKey());
        }

        @Test
        void copyStillExistsAfterMoveFails() {
            setupCopyMocks();
            doThrow(new RuntimeException("Delete failed"))
                    .when(sourceStorage).delete(sourceMetadata);

            assertThrows(FileStorageException.class,
                    () -> service.move("source-key", StorageType.S3, "target-bucket"));

            // Copy was saved before the delete failure
            verify(metadataRepository).save(any(FileMetadata.class));
        }

        @Test
        void moveToSameStorageType() {
            when(metadataRepository.getByKey("source-key")).thenReturn(sourceMetadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(sourceStorage);
            when(sourceStorage.load(sourceMetadata)).thenReturn(new ByteArrayInputStream("hello".getBytes()));
            when(sourceStorage.upload(any(FileUploadCommand.class)))
                    .thenReturn(new FileLocation("other-bucket", "new-obj-key", StorageType.LOCAL));
            when(metadataRepository.save(any(FileMetadata.class))).thenAnswer(inv -> inv.getArgument(0));

            FileMetadata moved = service.move("source-key", StorageType.LOCAL, "other-bucket");

            assertNotNull(moved);
            verify(sourceStorage).delete(sourceMetadata);
            verify(metadataRepository).deleteByKey("source-key");
        }

        @Test
        void saveFails_sourceUntouched_targetCleaned() {
            setupCopyMocks();
            when(metadataRepository.save(any(FileMetadata.class))).thenThrow(new IllegalStateException("dup"));

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> service.move("source-key", StorageType.S3, "target-bucket"));

            assertEquals(FileStorageException.COPY_FAILED, ex.getMessageKey());
            verify(targetStorage).delete(any(FileMetadata.class));
            verify(metadataRepository, never()).deleteByKey("source-key");
            verify(sourceStorage, never()).delete(any());
        }
    }

    // ── Parameter validation ────────────────────────────────────────

    @Nested
    class ParameterValidation {

        @Test
        void copyNullFileKey_throws() {
            assertThrows(NullPointerException.class,
                    () -> service.copy(null, StorageType.S3, "bucket"));
        }

        @Test
        void copyNullStorageType_throws() {
            assertThrows(NullPointerException.class,
                    () -> service.copy("key", null, "bucket"));
        }

        @Test
        void copyNullBucket_throws() {
            assertThrows(NullPointerException.class,
                    () -> service.copy("key", StorageType.S3, null));
        }

        @Test
        void moveNullFileKey_throws() {
            assertThrows(NullPointerException.class,
                    () -> service.move(null, StorageType.S3, "bucket"));
        }

        @Test
        void moveNullStorageType_throws() {
            assertThrows(NullPointerException.class,
                    () -> service.move("key", null, "bucket"));
        }

        @Test
        void moveNullBucket_throws() {
            assertThrows(NullPointerException.class,
                    () -> service.move("key", StorageType.S3, null));
        }
    }

    // ── Quota integration ─────────────────────────────────────────────

    @Nested
    class QuotaIntegration {

        QuotaChecker quotaChecker = mock(QuotaChecker.class);
        FileTransferService serviceWithQuota = FileTransferService.builder(metadataRepository, storageResolver)
                .quotaChecker(quotaChecker).build();

        @Test
        void copy_quotaExceeded_throwsBeforeUpload() {
            setupCopyMocks();
            doThrow(new FileStorageException(FileStorageException.QUOTA_EXCEEDED, "Quota exceeded"))
                    .when(quotaChecker).check(StorageType.S3, "target-bucket", 5L);

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> serviceWithQuota.copy("source-key", StorageType.S3, "target-bucket"));
            assertEquals(FileStorageException.QUOTA_EXCEEDED, ex.getMessageKey());
            verify(targetStorage, never()).upload(any());
        }

        @Test
        void move_quotaExceeded_throwsBeforeUpload() {
            setupCopyMocks();
            doThrow(new FileStorageException(FileStorageException.QUOTA_EXCEEDED, "Quota exceeded"))
                    .when(quotaChecker).check(StorageType.S3, "target-bucket", 5L);

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> serviceWithQuota.move("source-key", StorageType.S3, "target-bucket"));
            assertEquals(FileStorageException.QUOTA_EXCEEDED, ex.getMessageKey());
            verify(sourceStorage, never()).delete(any());
        }

        @Test
        void copy_quotaPasses_uploadsNormally() {
            setupCopyMocks();

            FileMetadata copied = serviceWithQuota.copy("source-key", StorageType.S3, "target-bucket");

            assertNotNull(copied);
            verify(quotaChecker).check(StorageType.S3, "target-bucket", 5L);
            verify(metadataRepository).save(any());
        }

        @Test
        void copy_quotaUsesStoredSize_notMetadataSize() {
            setupCopyMocks();
            // Stored object (e.g. encrypted: IV + ciphertext + tag) is larger than metadata.size()
            byte[] stored = new byte[33];
            when(sourceStorage.load(sourceMetadata)).thenReturn(new ByteArrayInputStream(stored));

            FileMetadata copied = serviceWithQuota.copy("source-key", StorageType.S3, "target-bucket");

            verify(quotaChecker).check(StorageType.S3, "target-bucket", 33L);
            verify(quotaChecker, never()).check(StorageType.S3, "target-bucket", 5L);
            // metadata keeps the plaintext size
            assertEquals(5L, copied.size());
        }

        @Test
        void copy_storedSizeOverQuota_rejectedEvenIfPlaintextFits() {
            setupCopyMocks();
            when(sourceStorage.load(sourceMetadata)).thenReturn(new ByteArrayInputStream(new byte[33]));
            doThrow(new FileStorageException(FileStorageException.QUOTA_EXCEEDED, "Quota exceeded"))
                    .when(quotaChecker).check(StorageType.S3, "target-bucket", 33L);

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> serviceWithQuota.copy("source-key", StorageType.S3, "target-bucket"));

            assertEquals(FileStorageException.QUOTA_EXCEEDED, ex.getMessageKey());
            verify(targetStorage, never()).upload(any());
            verify(metadataRepository, never()).save(any());
        }

        @Test
        void nullQuotaChecker_skipsCheck() {
            setupCopyMocks();

            FileMetadata copied = service.copy("source-key", StorageType.S3, "target-bucket");

            assertNotNull(copied);
        }
    }

    // ── Event integration ────────────────────────────────────────────

    @Nested
    class EventIntegration {

        FileEventListener listener = mock(FileEventListener.class);
        FileTransferService serviceWithEvents = FileTransferService.builder(metadataRepository, storageResolver)
                .eventPublisher(new FileEventPublisher(List.of(listener))).build();

        @Test
        void copy_fires_onCopied() {
            setupCopyMocks();

            FileMetadata copied = serviceWithEvents.copy("source-key", StorageType.S3, "target-bucket");

            verify(listener).onCopied(sourceMetadata, copied);
            verify(listener, never()).onMoved(any(), any());
        }

        @Test
        void move_fires_onMoved_notCopied() {
            setupCopyMocks();

            FileMetadata moved = serviceWithEvents.move("source-key", StorageType.S3, "target-bucket");

            verify(listener).onMoved(sourceMetadata, moved);
            verify(listener, never()).onCopied(any(), any());
        }

        @Test
        void move_deleteFailure_doesNotFireEvent() {
            setupCopyMocks();
            doThrow(new RuntimeException("Delete failed"))
                    .when(sourceStorage).delete(sourceMetadata);

            assertThrows(FileStorageException.class,
                    () -> serviceWithEvents.move("source-key", StorageType.S3, "target-bucket"));

            verify(listener, never()).onMoved(any(), any());
            verify(listener, never()).onCopied(any(), any());
        }

        @Test
        void copy_listenerException_doesNotBreakCopy() {
            setupCopyMocks();
            doThrow(new RuntimeException("boom")).when(listener).onCopied(any(), any());

            FileMetadata copied = serviceWithEvents.copy("source-key", StorageType.S3, "target-bucket");

            assertNotNull(copied);
            verify(metadataRepository).save(any());
        }

        @Test
        void move_listenerException_doesNotBreakMove() {
            setupCopyMocks();
            doThrow(new RuntimeException("boom")).when(listener).onMoved(any(), any());

            FileMetadata moved = serviceWithEvents.move("source-key", StorageType.S3, "target-bucket");

            assertNotNull(moved);
            verify(sourceStorage).delete(sourceMetadata);
            verify(metadataRepository).deleteByKey("source-key");
        }
    }

    // ── Constructor validation ──────────────────────────────────────

    @Nested
    class BuilderValidation {

        @Test
        void nullMetadataRepository_throws() {
            assertThrows(NullPointerException.class,
                    () -> FileTransferService.builder(null, storageResolver));
        }

        @Test
        void nullStorageResolver_throws() {
            assertThrows(NullPointerException.class,
                    () -> FileTransferService.builder(metadataRepository, null));
        }

        @Test
        void defaultsWork() {
            FileTransferService svc = FileTransferService.builder(metadataRepository, storageResolver).build();
            assertNotNull(svc);
        }

        @Test
        void nullQuotaChecker_allowed() {
            FileTransferService svc = FileTransferService.builder(metadataRepository, storageResolver)
                    .quotaChecker(null).build();
            assertNotNull(svc);
        }

        @Test
        void withEventPublisher() {
            FileEventListener listener = mock(FileEventListener.class);
            FileTransferService svc = FileTransferService.builder(metadataRepository, storageResolver)
                    .eventPublisher(new FileEventPublisher(List.of(listener))).build();
            assertNotNull(svc);
        }
    }

    // ── Storage-side copy (same storage instance) ─────────────────────

    @Nested
    class StorageSideCopy {

        private final FileLocation copiedLocation = new FileLocation("target-bucket", "copied.txt", StorageType.LOCAL);

        private void sameStorage() {
            when(metadataRepository.getByKey("source-key")).thenReturn(sourceMetadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(sourceStorage);
            when(sourceStorage.load(sourceMetadata)).thenReturn(new ByteArrayInputStream("hello".getBytes()));
            when(sourceStorage.upload(any(FileUploadCommand.class)))
                    .thenReturn(new FileLocation("target-bucket", "streamed.txt", StorageType.LOCAL));
            when(metadataRepository.save(any(FileMetadata.class))).thenAnswer(inv -> inv.getArgument(0));
        }

        @Test
        void storageCopies_contentNotStreamed() {
            sameStorage();
            ArgumentCaptor<String> newKey = ArgumentCaptor.forClass(String.class);
            when(sourceStorage.copy(eq(sourceMetadata), newKey.capture(), eq("target-bucket")))
                    .thenReturn(copiedLocation);

            FileMetadata copied = service.copy("source-key", StorageType.LOCAL, "target-bucket");

            assertEquals(newKey.getValue(), copied.key());
            assertEquals(copiedLocation, copied.location());
            assertEquals("checksum123", copied.checksum());
            assertEquals(5, copied.size());
            verify(sourceStorage, never()).load(any());
            verify(sourceStorage, never()).upload(any());
            verify(metadataRepository).save(copied);
        }

        @Test
        void storageDeclines_fallsBackToStreaming() {
            sameStorage();
            when(sourceStorage.copy(any(), any(), any())).thenReturn(null);

            FileMetadata copied = service.copy("source-key", StorageType.LOCAL, "target-bucket");

            assertEquals("streamed.txt", copied.location().objectKey());
            verify(sourceStorage).copy(eq(sourceMetadata), eq(copied.key()), eq("target-bucket"));
            verify(sourceStorage).upload(any(FileUploadCommand.class));
        }

        @Test
        void differentStorages_neverAskStorageToCopy() {
            setupCopyMocks();

            service.copy("source-key", StorageType.S3, "target-bucket");

            verify(sourceStorage, never()).copy(any(), any(), any());
            verify(targetStorage, never()).copy(any(), any(), any());
            verify(targetStorage).upload(any(FileUploadCommand.class));
        }

        @Test
        void storageCopyFailure_propagatesWithoutSave() {
            sameStorage();
            when(sourceStorage.copy(any(), any(), any()))
                    .thenThrow(new FileStorageException(FileStorageException.COPY_FAILED, "boom"));

            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> service.copy("source-key", StorageType.LOCAL, "target-bucket"));

            assertEquals(FileStorageException.COPY_FAILED, e.getMessageKey());
            verify(sourceStorage, never()).upload(any());
            verify(metadataRepository, never()).save(any());
        }

        @Test
        void storageCopyUnexpectedFailure_wrappedAsCopyFailed() {
            sameStorage();
            IllegalStateException cause = new IllegalStateException("sdk");
            when(sourceStorage.copy(any(), any(), any())).thenThrow(cause);

            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> service.copy("source-key", StorageType.LOCAL, "target-bucket"));

            assertEquals(FileStorageException.COPY_FAILED, e.getMessageKey());
            assertEquals(cause, e.getCause());
        }

        @Test
        void saveFailureAfterStorageCopy_deletesCopy() {
            sameStorage();
            when(sourceStorage.copy(any(), any(), any())).thenReturn(copiedLocation);
            RuntimeException saveFailure = new RuntimeException("db down");
            when(metadataRepository.save(any(FileMetadata.class))).thenThrow(saveFailure);

            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> service.copy("source-key", StorageType.LOCAL, "target-bucket"));

            assertEquals(FileStorageException.COPY_FAILED, e.getMessageKey());
            assertEquals(saveFailure, e.getCause());
            ArgumentCaptor<FileMetadata> deleted = ArgumentCaptor.forClass(FileMetadata.class);
            verify(sourceStorage).delete(deleted.capture());
            assertEquals(copiedLocation, deleted.getValue().location());
            verify(sourceStorage, never()).delete(sourceMetadata);
        }

        @Test
        void move_storageCopy_thenDeletesSource() {
            sameStorage();
            when(sourceStorage.copy(any(), any(), any())).thenReturn(copiedLocation);

            FileMetadata moved = service.move("source-key", StorageType.LOCAL, "target-bucket");

            assertEquals(copiedLocation, moved.location());
            verify(sourceStorage, never()).load(any());
            verify(metadataRepository).deleteByKey("source-key");
            verify(sourceStorage).delete(sourceMetadata);
        }

        @Test
        void inMemoryStorage_copyAndMoveEndToEnd() throws Exception {
            InMemoryFileStorage memory = new InMemoryFileStorage(StorageType.LOCAL);
            FileLocation location = memory.upload(FileUploadCommand.ofBytes(
                    "source-key", "test.txt", "hello".getBytes(), "text/plain", "txt", "source-bucket"));
            FileMetadata source = new FileMetadata("source-key", "test.txt", 5, "checksum123",
                    sourceMetadata.format(), location);
            when(metadataRepository.getByKey("source-key")).thenReturn(source);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(memory);
            when(metadataRepository.save(any(FileMetadata.class))).thenAnswer(inv -> inv.getArgument(0));

            FileMetadata copied = service.copy("source-key", StorageType.LOCAL, "target-bucket");
            FileMetadata moved = service.move("source-key", StorageType.LOCAL, "archive");

            try (InputStream c = memory.load(copied); InputStream m = memory.load(moved)) {
                assertArrayEquals("hello".getBytes(), c.readAllBytes());
                assertArrayEquals("hello".getBytes(), m.readAllBytes());
            }
            assertEquals(copied.key() + ".txt", copied.location().objectKey());
            assertEquals("archive", moved.location().bucket());
            assertEquals(2, memory.size(), "source removed by move");
        }

        @Nested
        class WithQuota {

            QuotaChecker quotaChecker = mock(QuotaChecker.class);
            FileTransferService serviceWithQuota = FileTransferService.builder(metadataRepository, storageResolver)
                    .quotaChecker(quotaChecker).build();

            @Test
            void knownStoredSize_checkedBeforeStorageCopy() {
                sameStorage();
                when(sourceStorage.storedSize(sourceMetadata)).thenReturn(42L);
                when(sourceStorage.copy(any(), any(), any())).thenReturn(copiedLocation);

                serviceWithQuota.copy("source-key", StorageType.LOCAL, "target-bucket");

                var order = inOrder(quotaChecker, sourceStorage);
                order.verify(quotaChecker).check(StorageType.LOCAL, "target-bucket", 42L);
                order.verify(sourceStorage).copy(any(), any(), any());
                verify(sourceStorage, never()).load(any());
            }

            @Test
            void quotaExceeded_storageNotAskedToCopy() {
                sameStorage();
                when(sourceStorage.storedSize(sourceMetadata)).thenReturn(42L);
                doThrow(new FileStorageException(FileStorageException.QUOTA_EXCEEDED, "Quota exceeded"))
                        .when(quotaChecker).check(StorageType.LOCAL, "target-bucket", 42L);

                FileStorageException e = assertThrows(FileStorageException.class,
                        () -> serviceWithQuota.copy("source-key", StorageType.LOCAL, "target-bucket"));

                assertEquals(FileStorageException.QUOTA_EXCEEDED, e.getMessageKey());
                verify(sourceStorage, never()).copy(any(), any(), any());
                verify(sourceStorage, never()).upload(any());
            }

            @Test
            void unknownStoredSize_streamsAndChecksActualSize() {
                sameStorage();
                when(sourceStorage.storedSize(sourceMetadata)).thenReturn(-1L);

                FileMetadata copied = serviceWithQuota.copy("source-key", StorageType.LOCAL, "target-bucket");

                assertEquals("streamed.txt", copied.location().objectKey());
                verify(sourceStorage, never()).copy(any(), any(), any());
                verify(quotaChecker).check(StorageType.LOCAL, "target-bucket", 5L);
            }
        }
    }
}
