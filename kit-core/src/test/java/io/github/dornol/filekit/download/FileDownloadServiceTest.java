package io.github.dornol.filekit.download;

import io.github.dornol.filekit.domain.DownloadResult;
import io.github.dornol.filekit.domain.FileFormat;
import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.event.FileEventPublisher;
import io.github.dornol.filekit.spi.ChecksumCalculator;
import io.github.dornol.filekit.spi.FileEncryptor;
import io.github.dornol.filekit.spi.FileEventListener;
import io.github.dornol.filekit.spi.FileMetadataRepository;
import io.github.dornol.filekit.spi.NoOpFileEncryptor;
import io.github.dornol.filekit.spi.Sha256ChecksumCalculator;
import io.github.dornol.filekit.storage.FileStorageException;
import io.github.dornol.filekit.storage.FileStorage;
import io.github.dornol.filekit.storage.FileStorageResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileDownloadServiceTest {

    enum StorageType { LOCAL }

    FileMetadataRepository metadataRepository = mock(FileMetadataRepository.class);
    FileStorageResolver storageResolver = mock(FileStorageResolver.class);
    FileStorage fileStorage = mock(FileStorage.class);

    FileDownloadService service;

    private final FileMetadata metadata = new FileMetadata(
            "file-key", "test.txt", 5, "checksum",
            new FileFormat("text/plain", "txt", "text"),
            new FileLocation("bucket", "obj-key", StorageType.LOCAL)
    );

    @BeforeEach
    void setUp() {
        service = FileDownloadService.builder(metadataRepository, storageResolver).build();
    }

    // ── Download ─────────────────────────────────────────────────────

    @Nested
    class Download {

        @Test
        void returnsResultWithStream() {
            InputStream content = new ByteArrayInputStream("hello".getBytes());
            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.load(metadata)).thenReturn(content);

            DownloadResult result = service.download("file-key");

            assertNotNull(result);
            assertEquals(metadata, result.metadata());
            assertEquals(content, result.content());
        }

        @Test
        void throwsWhenFileNotFound() {
            when(metadataRepository.getByKey("missing")).thenThrow(
                    new FileStorageException(FileStorageException.FILE_NOT_FOUND, "File not found: missing"));

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> service.download("missing"));
            assertEquals(FileStorageException.FILE_NOT_FOUND, ex.getMessageKey());
        }

        @Test
        void nullFileKey_throws() {
            assertThrows(NullPointerException.class, () -> service.download(null));
        }
    }

    // ── Resolve URI ──────────────────────────────────────────────────

    @Nested
    class ResolveUri {

        @Test
        void returnsUri() {
            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.resolveUri(metadata)).thenReturn("https://example.com/file");

            String uri = service.resolveUri("file-key");
            assertEquals("https://example.com/file", uri);
        }

        @Test
        void throwsWhenFileNotFound() {
            when(metadataRepository.getByKey("missing")).thenThrow(
                    new FileStorageException(FileStorageException.FILE_NOT_FOUND, "File not found: missing"));

            assertThrows(FileStorageException.class, () -> service.resolveUri("missing"));
        }

        @Test
        void nullFileKey_throws() {
            assertThrows(NullPointerException.class, () -> service.resolveUri(null));
        }
    }

    // ── Constructor validation ───────────────────────────────────────

    @Nested
    class BuilderBasicValidation {

        @Test
        void nullMetadataRepository_throws() {
            assertThrows(NullPointerException.class,
                    () -> FileDownloadService.builder(null, storageResolver));
        }

        @Test
        void nullStorageResolver_throws() {
            assertThrows(NullPointerException.class,
                    () -> FileDownloadService.builder(metadataRepository, null));
        }

        @Test
        void withEncryptor_valid() {
            FileDownloadService svc = FileDownloadService.builder(metadataRepository, storageResolver)
                    .fileEncryptor(new NoOpFileEncryptor()).build();
            assertNotNull(svc);
        }
    }

    // ── Event integration ────────────────────────────────────────────

    @Nested
    class EventIntegration {

        FileEventListener listener = mock(FileEventListener.class);
        FileDownloadService serviceWithEvents = FileDownloadService.builder(metadataRepository, storageResolver)
                .eventPublisher(new FileEventPublisher(List.of(listener))).build();

        @Test
        void downloadFires_onDownloaded() {
            InputStream content = new ByteArrayInputStream("hello".getBytes());
            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.load(metadata)).thenReturn(content);

            serviceWithEvents.download("file-key");

            verify(listener).onDownloaded(metadata);
        }

        @Test
        void resolveUri_doesNotFireEvent() {
            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.resolveUri(metadata)).thenReturn("uri");

            serviceWithEvents.resolveUri("file-key");

            verify(listener, never()).onDownloaded(any());
        }

        @Test
        void listenerException_doesNotBreakDownload() {
            InputStream content = new ByteArrayInputStream("hello".getBytes());
            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.load(metadata)).thenReturn(content);
            doThrow(new RuntimeException("boom")).when(listener).onDownloaded(any());

            DownloadResult result = serviceWithEvents.download("file-key");

            assertNotNull(result);
            assertEquals(metadata, result.metadata());
        }

        @Test
        void storageLoadFailure_firesOnDownloadFailed_andRethrows() {
            FileStorageException failure = new FileStorageException(
                    FileStorageException.DOWNLOAD_FAILED, "object missing");
            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.load(metadata)).thenThrow(failure);

            FileStorageException thrown = assertThrows(FileStorageException.class,
                    () -> serviceWithEvents.download("file-key"));

            assertSame(failure, thrown);
            verify(listener).onDownloadFailed(metadata, failure);
            verify(listener, never()).onDownloaded(any());
        }

        @Test
        void unresolvableStorage_firesOnDownloadFailed() {
            FileStorageException failure = new FileStorageException(
                    FileStorageException.STORAGE_NOT_FOUND, "no storage");
            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenThrow(failure);

            assertThrows(FileStorageException.class, () -> serviceWithEvents.download("file-key"));

            verify(listener).onDownloadFailed(metadata, failure);
        }

        @Test
        void decryptionFailure_firesOnDownloadFailed_andClosesContent() {
            boolean[] closed = {false};
            InputStream content = new ByteArrayInputStream("x".getBytes()) {
                @Override
                public void close() throws IOException {
                    closed[0] = true;
                    super.close();
                }
            };
            FileEncryptor failing = new FileEncryptor() {
                @Override
                public void encrypt(InputStream plainInput, OutputStream cipherOutput) {}

                @Override
                public void decrypt(InputStream cipherInput, OutputStream plainOutput) throws IOException {
                    throw new IOException("bad key");
                }
            };
            FileDownloadService encrypted = FileDownloadService.builder(metadataRepository, storageResolver)
                    .fileEncryptor(failing)
                    .eventPublisher(new FileEventPublisher(List.of(listener))).build();
            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.load(metadata)).thenReturn(content);

            FileStorageException thrown = assertThrows(FileStorageException.class,
                    () -> encrypted.download("file-key"));

            assertEquals(FileStorageException.DECRYPTION_FAILED, thrown.getMessageKey());
            assertTrue(closed[0], "the loaded stream must be closed");
            verify(listener).onDownloadFailed(metadata, thrown);
        }

        @Test
        void missingMetadata_doesNotFireOnDownloadFailed() {
            when(metadataRepository.getByKey("missing")).thenThrow(
                    new FileStorageException(FileStorageException.FILE_NOT_FOUND, "File not found"));

            assertThrows(FileStorageException.class, () -> serviceWithEvents.download("missing"));

            verify(listener, never()).onDownloadFailed(any(), any());
        }
    }

    // ── Full constructor validation ──────────────────────────────────

    @Nested
    class BuilderEventPublisherValidation {

        @Test
        void withEventPublisher_valid() {
            FileDownloadService svc = FileDownloadService.builder(metadataRepository, storageResolver)
                    .eventPublisher(new FileEventPublisher(List.of())).build();
            assertNotNull(svc);
        }
    }

    // ── Decryption integration ──────────────────────────────────────

    @Nested
    class DecryptionIntegration {

        @Test
        void noOpEncryptor_returnsRawStream() {
            InputStream content = new ByteArrayInputStream("hello".getBytes());
            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.load(metadata)).thenReturn(content);

            DownloadResult result = service.download("file-key");

            // With NoOp, the original stream is returned directly
            assertEquals(content, result.content());
        }

        @Test
        void customEncryptor_decryptsContent() throws IOException {
            // Simple XOR-based encryptor for testing
            FileEncryptor xorEncryptor = new FileEncryptor() {
                @Override
                public void encrypt(InputStream plainInput, OutputStream cipherOutput) throws IOException {
                    int b;
                    while ((b = plainInput.read()) != -1) {
                        cipherOutput.write(b ^ 0x42);
                    }
                }
                @Override
                public void decrypt(InputStream cipherInput, OutputStream plainOutput) throws IOException {
                    int b;
                    while ((b = cipherInput.read()) != -1) {
                        plainOutput.write(b ^ 0x42);
                    }
                }
            };

            FileDownloadService encryptedService = FileDownloadService.builder(metadataRepository, storageResolver)
                    .fileEncryptor(xorEncryptor).build();

            // Simulate encrypted storage content (XOR'd)
            byte[] plain = "hello".getBytes();
            byte[] encrypted = new byte[plain.length];
            for (int i = 0; i < plain.length; i++) encrypted[i] = (byte) (plain[i] ^ 0x42);

            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.load(metadata)).thenReturn(new ByteArrayInputStream(encrypted));

            DownloadResult result = encryptedService.download("file-key");

            byte[] decrypted = result.content().readAllBytes();
            assertArrayEquals(plain, decrypted);
        }

        @Test
        void decryptedStream_closeCleansUpTempFile() throws IOException {
            // Simple pass-through encryptor to trigger decryption path
            FileEncryptor passThrough = new FileEncryptor() {
                @Override
                public void encrypt(InputStream plainInput, OutputStream cipherOutput) throws IOException {
                    plainInput.transferTo(cipherOutput);
                }
                @Override
                public void decrypt(InputStream cipherInput, OutputStream plainOutput) throws IOException {
                    cipherInput.transferTo(plainOutput);
                }
            };

            FileDownloadService passThroughService = FileDownloadService.builder(metadataRepository, storageResolver)
                    .fileEncryptor(passThrough).build();

            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.load(metadata)).thenReturn(new ByteArrayInputStream("hello".getBytes()));

            DownloadResult result = passThroughService.download("file-key");

            // Read and close — should clean up temp file without errors
            try (InputStream is = result.content()) {
                assertArrayEquals("hello".getBytes(), is.readAllBytes());
            }
        }

        @Test
        void decryptionFailure_throwsDecryptionFailed() {
            FileEncryptor failingEncryptor = new FileEncryptor() {
                @Override
                public void encrypt(InputStream plainInput, OutputStream cipherOutput) {}
                @Override
                public void decrypt(InputStream cipherInput, OutputStream plainOutput) throws IOException {
                    throw new IOException("decryption error");
                }
            };

            FileDownloadService failingService = FileDownloadService.builder(metadataRepository, storageResolver)
                    .fileEncryptor(failingEncryptor).build();

            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.load(metadata)).thenReturn(new ByteArrayInputStream("data".getBytes()));

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> failingService.download("file-key"));
            assertEquals(FileStorageException.DECRYPTION_FAILED, ex.getMessageKey());
        }
    }

    // ── Builder validation ────────────────────────────────────────────

    @Nested
    class BuilderValidation {

        @Test
        void builder_nullMetadataRepository_throws() {
            assertThrows(NullPointerException.class,
                    () -> FileDownloadService.builder(null, storageResolver));
        }

        @Test
        void builder_nullStorageResolver_throws() {
            assertThrows(NullPointerException.class,
                    () -> FileDownloadService.builder(metadataRepository, null));
        }

        @Test
        void builder_defaultsWork() {
            FileDownloadService svc = FileDownloadService.builder(metadataRepository, storageResolver).build();
            assertNotNull(svc);
        }

        @Test
        void builder_withFileEncryptor() {
            FileDownloadService svc = FileDownloadService.builder(metadataRepository, storageResolver)
                    .fileEncryptor(new NoOpFileEncryptor())
                    .build();
            assertNotNull(svc);
        }

        @Test
        void builder_withEventPublisher() {
            FileEventListener listener = mock(FileEventListener.class);
            FileDownloadService svc = FileDownloadService.builder(metadataRepository, storageResolver)
                    .eventPublisher(new FileEventPublisher(List.of(listener)))
                    .build();

            InputStream content = new ByteArrayInputStream("hello".getBytes());
            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.load(metadata)).thenReturn(content);

            svc.download("file-key");

            verify(listener).onDownloaded(metadata);
        }

        @Test
        void builder_withAllOptions() {
            FileDownloadService svc = FileDownloadService.builder(metadataRepository, storageResolver)
                    .fileEncryptor(new NoOpFileEncryptor())
                    .eventPublisher(new FileEventPublisher(List.of()))
                    .build();
            assertNotNull(svc);
        }

        @Test
        void builder_chainingReturnsSameBuilder() {
            FileDownloadService.Builder builder = FileDownloadService.builder(metadataRepository, storageResolver);
            FileDownloadService.Builder same = builder.fileEncryptor(new NoOpFileEncryptor());
            assertSame(builder, same);
        }
    }

    // ── Pre-signed URL ───────────────────────────────────────────────

    @Nested
    class PresignedUrl {

        @Test
        void delegatesToStorage() {
            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.generatePresignedUrl(metadata, Duration.ofHours(1)))
                    .thenReturn("https://example.com/presigned");

            String url = service.generatePresignedUrl("file-key", Duration.ofHours(1));

            assertEquals("https://example.com/presigned", url);
            verify(fileStorage).generatePresignedUrl(metadata, Duration.ofHours(1));
        }

        @Test
        void throwsWhenFileNotFound() {
            when(metadataRepository.getByKey("missing")).thenThrow(
                    new FileStorageException(FileStorageException.FILE_NOT_FOUND, "File not found"));

            assertThrows(FileStorageException.class,
                    () -> service.generatePresignedUrl("missing", Duration.ofHours(1)));
        }

        @Test
        void throwsWhenStorageDoesNotSupport() {
            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.generatePresignedUrl(metadata, Duration.ofHours(1)))
                    .thenThrow(new UnsupportedOperationException("Not supported"));

            assertThrows(UnsupportedOperationException.class,
                    () -> service.generatePresignedUrl("file-key", Duration.ofHours(1)));
        }

        @Test
        void nullFileKey_throws() {
            assertThrows(NullPointerException.class,
                    () -> service.generatePresignedUrl(null, Duration.ofHours(1)));
        }

        @Test
        void nullExpiration_throws() {
            assertThrows(NullPointerException.class,
                    () -> service.generatePresignedUrl("file-key", null));
        }

        @Test
        void shortExpiration() {
            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            Duration shortDuration = Duration.ofSeconds(30);
            when(fileStorage.generatePresignedUrl(metadata, shortDuration))
                    .thenReturn("https://example.com/short");

            String url = service.generatePresignedUrl("file-key", shortDuration);

            assertEquals("https://example.com/short", url);
        }

        @Test
        void longExpiration() {
            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            Duration longDuration = Duration.ofDays(7);
            when(fileStorage.generatePresignedUrl(metadata, longDuration))
                    .thenReturn("https://example.com/long");

            String url = service.generatePresignedUrl("file-key", longDuration);

            assertEquals("https://example.com/long", url);
        }
    }

    // ── Checksum verification ───────────────────────────────────────

    @Nested
    class ChecksumVerification {

        @Test
        void checksumMatch_returnsContent() throws IOException {
            byte[] content = "hello".getBytes();
            Sha256ChecksumCalculator calc = new Sha256ChecksumCalculator();
            String checksum = calc.checksum(content);

            FileMetadata meta = new FileMetadata(
                    "file-key", "test.txt", content.length, checksum,
                    new FileFormat("text/plain", "txt", "text"),
                    new FileLocation("bucket", "obj-key", StorageType.LOCAL));

            FileDownloadService svc = FileDownloadService.builder(metadataRepository, storageResolver)
                    .checksumCalculator(calc).build();

            when(metadataRepository.getByKey("file-key")).thenReturn(meta);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.load(meta)).thenReturn(new ByteArrayInputStream(content));

            DownloadResult result = svc.download("file-key");

            assertArrayEquals(content, result.content().readAllBytes());
        }

        @Test
        void checksumMismatch_throwsOnReadToEof() {
            FileMetadata meta = new FileMetadata(
                    "file-key", "test.txt", 5, "wrong-checksum",
                    new FileFormat("text/plain", "txt", "text"),
                    new FileLocation("bucket", "obj-key", StorageType.LOCAL));

            FileDownloadService svc = FileDownloadService.builder(metadataRepository, storageResolver)
                    .checksumCalculator(new Sha256ChecksumCalculator()).build();

            when(metadataRepository.getByKey("file-key")).thenReturn(meta);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.load(meta)).thenReturn(new ByteArrayInputStream("hello".getBytes()));

            // download() itself no longer throws — the verifying stream is lazy.
            DownloadResult result = svc.download("file-key");

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> result.content().readAllBytes());
            assertEquals(FileStorageException.CHECKSUM_MISMATCH, ex.getMessageKey());
        }

        @Test
        void noChecksumCalculator_skipsVerification() {
            // default service has no checksumCalculator
            InputStream content = new ByteArrayInputStream("hello".getBytes());
            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.load(metadata)).thenReturn(content);

            DownloadResult result = service.download("file-key");

            assertNotNull(result);
        }
    }

    // ── Pre-signed URL max expiration ───────────────────────────────

    @Nested
    class PresignedMaxExpiration {

        @Test
        void withinLimit_succeeds() {
            FileDownloadService svc = FileDownloadService.builder(metadataRepository, storageResolver)
                    .maxPresignedExpiration(Duration.ofHours(2)).build();

            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.generatePresignedUrl(metadata, Duration.ofHours(1)))
                    .thenReturn("https://example.com/ok");

            String url = svc.generatePresignedUrl("file-key", Duration.ofHours(1));

            assertEquals("https://example.com/ok", url);
        }

        @Test
        void exceedsLimit_throws() {
            FileDownloadService svc = FileDownloadService.builder(metadataRepository, storageResolver)
                    .maxPresignedExpiration(Duration.ofHours(1)).build();

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> svc.generatePresignedUrl("file-key", Duration.ofHours(2)));
            assertEquals(FileStorageException.PRESIGNED_URL_FAILED, ex.getMessageKey());
        }

        @Test
        void exactLimit_succeeds() {
            FileDownloadService svc = FileDownloadService.builder(metadataRepository, storageResolver)
                    .maxPresignedExpiration(Duration.ofHours(1)).build();

            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.generatePresignedUrl(metadata, Duration.ofHours(1)))
                    .thenReturn("https://example.com/exact");

            String url = svc.generatePresignedUrl("file-key", Duration.ofHours(1));

            assertEquals("https://example.com/exact", url);
        }

        @Test
        void noLimit_allowsAnyDuration() {
            // default service has no max
            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(fileStorage);
            when(fileStorage.generatePresignedUrl(metadata, Duration.ofDays(365)))
                    .thenReturn("https://example.com/year");

            String url = service.generatePresignedUrl("file-key", Duration.ofDays(365));

            assertEquals("https://example.com/year", url);
        }

        @Test
        void negativeMaxExpiration_throwsOnBuild() {
            assertThrows(IllegalArgumentException.class,
                    () -> FileDownloadService.builder(metadataRepository, storageResolver)
                            .maxPresignedExpiration(Duration.ofSeconds(-1)));
        }

        @Test
    void zeroMaxExpiration_throwsOnBuild() {
            assertThrows(IllegalArgumentException.class,
                    () -> FileDownloadService.builder(metadataRepository, storageResolver)
                            .maxPresignedExpiration(Duration.ZERO));
        }
    }

    @Test
    void nonPositiveRequestedExpiration_throws() {
        assertAll(
                () -> assertThrows(FileStorageException.class,
                        () -> service.generatePresignedUrl("file-key", Duration.ZERO)),
                () -> assertThrows(FileStorageException.class,
                        () -> service.generatePresignedUrl("file-key", Duration.ofSeconds(-1)))
        );
    }
}
