package io.github.dornol.filekit.spring.download;

import io.github.dornol.filekit.domain.FileFormat;
import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.spi.FileEncryptor;
import io.github.dornol.filekit.spi.FileMetadataRepository;
import io.github.dornol.filekit.spi.NoOpFileEncryptor;
import io.github.dornol.filekit.spring.storage.SpringFileStorage;
import io.github.dornol.filekit.storage.FileStorage;
import io.github.dornol.filekit.storage.FileStorageException;
import io.github.dornol.filekit.storage.FileStorageResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SpringDownloadServiceTest {

    enum StorageType { LOCAL }

    FileMetadataRepository metadataRepository = mock(FileMetadataRepository.class);
    FileStorageResolver storageResolver = mock(FileStorageResolver.class);

    SpringDownloadService service;

    private final FileMetadata metadata = new FileMetadata(
            "file-key", "test.txt", 5, "checksum",
            new FileFormat("text/plain", "txt", "text"),
            new FileLocation("bucket", "obj-key", StorageType.LOCAL)
    );

    @BeforeEach
    void setUp() {
        service = SpringDownloadService.builder(metadataRepository, storageResolver).build();
    }

    // ── No encryption (NoOp) ────────────────────────────────────────

    @Nested
    class NoEncryption {

        @Test
        void delegatesToSpringFileStorage() {
            Resource expected = mock(Resource.class);
            SpringFileStorage springStorage = mock(SpringFileStorage.class);

            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(springStorage);
            when(springStorage.loadResource(metadata)).thenReturn(expected);

            Resource result = service.loadResource("file-key");

            assertThat(result).isSameAs(expected);
        }

        @Test
        void wrapsInputStreamForPlainFileStorage() {
            InputStream content = new ByteArrayInputStream("hello".getBytes());
            FileStorage plainStorage = mock(FileStorage.class);

            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(plainStorage);
            when(plainStorage.load(metadata)).thenReturn(content);

            Resource result = service.loadResource("file-key");

            assertThat(result).isInstanceOf(InputStreamResource.class);
        }

        @Test
        void throwsWhenFileNotFound() {
            when(metadataRepository.getByKey("missing")).thenThrow(
                    new FileStorageException(FileStorageException.FILE_NOT_FOUND, "not found"));

            assertThatThrownBy(() -> service.loadResource("missing"))
                    .isInstanceOf(FileStorageException.class);
        }
    }

    // ── With encryption ─────────────────────────────────────────────

    @Nested
    class WithEncryption {

        private SpringDownloadService encryptedService;

        /** Simple XOR-based encryptor for testing: encrypt == decrypt. */
        private final FileEncryptor xorEncryptor = new FileEncryptor() {
            @Override
            public void encrypt(InputStream plainInput, OutputStream cipherOutput) throws IOException {
                xorTransfer(plainInput, cipherOutput);
            }

            @Override
            public void decrypt(InputStream cipherInput, OutputStream plainOutput) throws IOException {
                xorTransfer(cipherInput, plainOutput);
            }

            private void xorTransfer(InputStream in, OutputStream out) throws IOException {
                int b;
                while ((b = in.read()) != -1) {
                    out.write(b ^ 0x42);
                }
            }
        };

        @BeforeEach
        void setUp() {
            encryptedService = SpringDownloadService.builder(metadataRepository, storageResolver)
                    .fileEncryptor(xorEncryptor).build();
        }

        @Test
        void decryptsFromPlainFileStorage() throws IOException {
            // Encrypt "hello" with XOR
            byte[] encrypted = xorBytes("hello".getBytes());
            FileStorage plainStorage = mock(FileStorage.class);

            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(plainStorage);
            when(plainStorage.load(metadata)).thenReturn(new ByteArrayInputStream(encrypted));

            Resource result = encryptedService.loadResource("file-key");

            assertThat(result).isInstanceOf(InputStreamResource.class);
            try (InputStream is = result.getInputStream()) {
                assertThat(is.readAllBytes()).isEqualTo("hello".getBytes());
            }
        }

        @Test
        void decryptsFromSpringFileStorage() throws IOException {
            byte[] encrypted = xorBytes("hello".getBytes());
            SpringFileStorage springStorage = mock(SpringFileStorage.class);
            Resource encryptedResource = new ByteArrayResource(encrypted);

            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(springStorage);
            when(springStorage.loadResource(metadata)).thenReturn(encryptedResource);

            Resource result = encryptedService.loadResource("file-key");

            assertThat(result).isInstanceOf(InputStreamResource.class);
            try (InputStream is = result.getInputStream()) {
                assertThat(is.readAllBytes()).isEqualTo("hello".getBytes());
            }
        }

        @Test
        void decryptedStream_closeCleansUpTempFile() throws IOException {
            byte[] encrypted = xorBytes("temp".getBytes());
            FileStorage plainStorage = mock(FileStorage.class);

            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(plainStorage);
            when(plainStorage.load(metadata)).thenReturn(new ByteArrayInputStream(encrypted));

            Resource result = encryptedService.loadResource("file-key");

            // Read and close — should clean up temp file without errors
            try (InputStream is = result.getInputStream()) {
                byte[] decrypted = is.readAllBytes();
                assertThat(decrypted).isEqualTo("temp".getBytes());
            }
        }

        @Test
        void tempDirectory_decryptionBufferCreatedThereAndRemovedOnClose(@TempDir Path dir) throws IOException {
            SpringDownloadService svc = SpringDownloadService.builder(metadataRepository, storageResolver)
                    .fileEncryptor(xorEncryptor).tempDirectory(dir).build();
            FileStorage plainStorage = mock(FileStorage.class);
            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(plainStorage);
            when(plainStorage.load(metadata)).thenReturn(new ByteArrayInputStream(xorBytes("hello".getBytes())));

            Resource result = svc.loadResource("file-key");
            try (InputStream is = result.getInputStream()) {
                assertThat(countFiles(dir)).isEqualTo(1);
                assertThat(is.readAllBytes()).isEqualTo("hello".getBytes());
            }

            assertThat(countFiles(dir)).isZero();
        }

        @Test
        void tempDirectory_decryptionFailure_leavesNoFile(@TempDir Path dir) {
            FileEncryptor failing = new FileEncryptor() {
                @Override public void encrypt(InputStream plainInput, OutputStream cipherOutput) {}
                @Override public void decrypt(InputStream cipherInput, OutputStream plainOutput) throws IOException {
                    plainOutput.write(1);
                    throw new IOException("bad key");
                }
            };
            SpringDownloadService svc = SpringDownloadService.builder(metadataRepository, storageResolver)
                    .fileEncryptor(failing).tempDirectory(dir).build();
            FileStorage plainStorage = mock(FileStorage.class);
            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(plainStorage);
            when(plainStorage.load(metadata)).thenReturn(new ByteArrayInputStream(new byte[]{1}));

            assertThatThrownBy(() -> svc.loadResource("file-key")).isInstanceOf(FileStorageException.class);
            assertThat(countFiles(dir)).isZero();
        }

        private long countFiles(Path dir) {
            try (Stream<Path> files = Files.list(dir)) {
                return files.count();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Test
        void emptyFile_decryptsCorrectly() throws IOException {
            byte[] encrypted = xorBytes(new byte[0]);
            FileStorage plainStorage = mock(FileStorage.class);

            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(plainStorage);
            when(plainStorage.load(metadata)).thenReturn(new ByteArrayInputStream(encrypted));

            Resource result = encryptedService.loadResource("file-key");

            try (InputStream is = result.getInputStream()) {
                assertThat(is.readAllBytes()).isEmpty();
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

            SpringDownloadService failingService = SpringDownloadService.builder(metadataRepository, storageResolver)
                    .fileEncryptor(failingEncryptor).build();

            FileStorage plainStorage = mock(FileStorage.class);
            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(plainStorage);
            when(plainStorage.load(metadata)).thenReturn(new ByteArrayInputStream("data".getBytes()));

            assertThatThrownBy(() -> failingService.loadResource("file-key"))
                    .isInstanceOf(FileStorageException.class)
                    .hasMessageContaining("Failed to decrypt file content");
        }

        @Test
        void springStorage_resourceReadFails_throwsDownloadFailed() throws IOException {
            SpringFileStorage springStorage = mock(SpringFileStorage.class);
            Resource badResource = mock(Resource.class);

            when(metadataRepository.getByKey("file-key")).thenReturn(metadata);
            when(storageResolver.resolve(StorageType.LOCAL)).thenReturn(springStorage);
            when(springStorage.loadResource(metadata)).thenReturn(badResource);
            when(badResource.getInputStream()).thenThrow(new IOException("stream broken"));

            assertThatThrownBy(() -> encryptedService.loadResource("file-key"))
                    .isInstanceOf(FileStorageException.class)
                    .hasMessageContaining("Failed to read resource stream");
        }

        private byte[] xorBytes(byte[] input) {
            byte[] result = new byte[input.length];
            for (int i = 0; i < input.length; i++) {
                result[i] = (byte) (input[i] ^ 0x42);
            }
            return result;
        }
    }

    // ── Constructor validation ──────────────────────────────────────

    @Nested
    class BuilderValidation {

        @Test
        void builder_defaultsWork() {
            SpringDownloadService svc = SpringDownloadService.builder(metadataRepository, storageResolver).build();
            assertThat(svc).isNotNull();
        }

        @Test
        void nullMetadataRepository_throws() {
            assertThatThrownBy(() -> SpringDownloadService.builder(null, storageResolver))
                    .isInstanceOf(NullPointerException.class);
        }

        @Test
        void nullStorageResolver_throws() {
            assertThatThrownBy(() -> SpringDownloadService.builder(metadataRepository, null))
                    .isInstanceOf(NullPointerException.class);
        }

        @Test
        void withEncryptor_valid() {
            SpringDownloadService svc = SpringDownloadService.builder(metadataRepository, storageResolver)
                    .fileEncryptor(new NoOpFileEncryptor()).build();
            assertThat(svc).isNotNull();
        }
    }
}
