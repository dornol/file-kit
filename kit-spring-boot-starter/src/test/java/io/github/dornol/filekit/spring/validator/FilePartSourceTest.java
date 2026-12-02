package io.github.dornol.filekit.spring.validator;

import io.github.dornol.filekit.storage.FileStorageException;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import org.springframework.http.codec.multipart.FilePart;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FilePartSourceTest {

    private FilePart mockFilePart(String filename, byte[] content) {
        FilePart filePart = mock(FilePart.class);
        when(filePart.filename()).thenReturn(filename);
        when(filePart.content()).thenReturn(content.length == 0
                ? Flux.empty()
                : Flux.defer(() -> Flux.just(DefaultDataBufferFactory.sharedInstance.wrap(content.clone()))));
        return filePart;
    }

    // ── Factory method ──────────────────────────────────────────────

    @Nested
    class From {

        @Test
        void createsSourceWithCorrectFilenameAndSize() throws IOException {
            byte[] content = "hello world".getBytes(StandardCharsets.UTF_8);
            FilePart filePart = mockFilePart("test.txt", content);

            try (FilePartSource source = FilePartSource.from(filePart).block()) {
                assertThat(source).isNotNull();
                assertThat(source.getOriginalFilename()).isEqualTo("test.txt");
                assertThat(source.getSize()).isEqualTo(content.length);
                assertThat(source.isEmpty()).isFalse();
            }
        }

        @Test
        void emptyFile() throws IOException {
            FilePart filePart = mockFilePart("empty.txt", new byte[0]);

            try (FilePartSource source = FilePartSource.from(filePart).block()) {
                assertThat(source).isNotNull();
                assertThat(source.isEmpty()).isTrue();
                assertThat(source.getSize()).isZero();
            }
        }

        @Test
        void koreanFilename() throws IOException {
            byte[] content = "data".getBytes(StandardCharsets.UTF_8);
            FilePart filePart = mockFilePart("보고서.pdf", content);

            try (FilePartSource source = FilePartSource.from(filePart).block()) {
                assertThat(source).isNotNull();
                assertThat(source.getOriginalFilename()).isEqualTo("보고서.pdf");
            }
        }

        @Test
        void filenameWithSpaces() throws IOException {
            byte[] content = "data".getBytes(StandardCharsets.UTF_8);
            FilePart filePart = mockFilePart("my report.pdf", content);

            try (FilePartSource source = FilePartSource.from(filePart).block()) {
                assertThat(source).isNotNull();
                assertThat(source.getOriginalFilename()).isEqualTo("my report.pdf");
            }
        }

        @Test
        void largeContent() throws IOException {
            byte[] content = new byte[1024 * 1024]; // 1MB
            java.util.Arrays.fill(content, (byte) 'A');
            FilePart filePart = mockFilePart("large.bin", content);

            try (FilePartSource source = FilePartSource.from(filePart).block()) {
                assertThat(source).isNotNull();
                assertThat(source.getSize()).isEqualTo(1024 * 1024);
                assertThat(source.isEmpty()).isFalse();
            }
        }
    }

    // ── getInputStream ──────────────────────────────────────────────

    @Nested
    class GetInputStream {

        @Test
        void returnsCorrectContent() throws IOException {
            byte[] content = "file content".getBytes(StandardCharsets.UTF_8);
            FilePart filePart = mockFilePart("data.bin", content);

            try (FilePartSource source = FilePartSource.from(filePart).block()) {
                assertThat(source).isNotNull();
                try (InputStream is = source.getInputStream()) {
                    assertThat(is.readAllBytes()).isEqualTo(content);
                }
            }
        }

        @Test
        void replayable_multipleCallsReturnSameContent() throws IOException {
            byte[] content = "replayable".getBytes(StandardCharsets.UTF_8);
            FilePart filePart = mockFilePart("replay.txt", content);

            try (FilePartSource source = FilePartSource.from(filePart).block()) {
                assertThat(source).isNotNull();

                try (InputStream is1 = source.getInputStream()) {
                    assertThat(is1.readAllBytes()).isEqualTo(content);
                }
                try (InputStream is2 = source.getInputStream()) {
                    assertThat(is2.readAllBytes()).isEqualTo(content);
                }
                try (InputStream is3 = source.getInputStream()) {
                    assertThat(is3.readAllBytes()).isEqualTo(content);
                }
            }
        }

        @Test
        void emptyFileReturnsEmptyStream() throws IOException {
            FilePart filePart = mockFilePart("empty.txt", new byte[0]);

            try (FilePartSource source = FilePartSource.from(filePart).block()) {
                assertThat(source).isNotNull();
                try (InputStream is = source.getInputStream()) {
                    assertThat(is.readAllBytes()).isEmpty();
                }
            }
        }
    }

    // ── close ───────────────────────────────────────────────────────

    @Nested
    class Close {

        @Test
        void deletesTempFile() throws IOException {
            byte[] content = "temporary".getBytes(StandardCharsets.UTF_8);
            FilePart filePart = mockFilePart("temp.txt", content);

            FilePartSource source = FilePartSource.from(filePart).block();
            assertThat(source).isNotNull();

            // verify file exists and is readable
            try (InputStream is = source.getInputStream()) {
                assertThat(is.readAllBytes()).isEqualTo(content);
            }

            source.close();

            // after close, temp file is deleted — getInputStream should throw
            assertThatThrownBy(source::getInputStream)
                    .isInstanceOf(java.nio.file.NoSuchFileException.class);
        }

        @Test
        void idempotent_multipleClosesDoNotThrow() throws IOException {
            FilePart filePart = mockFilePart("idem.txt", "data".getBytes(StandardCharsets.UTF_8));

            FilePartSource source = FilePartSource.from(filePart).block();
            assertThat(source).isNotNull();

            source.close();
            source.close();
            source.close();
        }
    }

    // ── Error cleanup ────────────────────────────────────────────────

    @Nested
    class ErrorCleanup {

        @Test
        void contentFailure_propagates() {
            FilePart filePart = mock(FilePart.class);
            when(filePart.filename()).thenReturn("fail.txt");
            when(filePart.content()).thenReturn(Flux.error(new RuntimeException("transfer failed")));

            assertThatThrownBy(() -> FilePartSource.from(filePart).block())
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("transfer failed");
        }
    }

    // ── Streaming size limit, temp directory, cancellation (0.2.4) ──

    @Nested
    class StreamingLimitAndCleanup {

        @TempDir
        Path tempDir;

        private static final int CHUNK = 1024;

        /** A part whose content is {@code chunks} lazily generated 1 KiB buffers; counts emitted chunks. */
        private FilePart streamingPart(int chunks, AtomicInteger emitted) {
            FilePart filePart = mock(FilePart.class);
            when(filePart.filename()).thenReturn("big.bin");
            when(filePart.headers()).thenReturn(new HttpHeaders());
            when(filePart.content()).thenReturn(Flux.range(0, chunks).map(i -> {
                emitted.incrementAndGet();
                byte[] bytes = new byte[CHUNK];
                Arrays.fill(bytes, i.byteValue());
                return DefaultDataBufferFactory.sharedInstance.wrap(bytes);
            }));
            return filePart;
        }

        private long filesIn(Path dir) throws IOException {
            try (Stream<Path> files = Files.list(dir)) {
                return files.count();
            }
        }

        private void awaitEmpty(Path dir) throws Exception {
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (filesIn(dir) > 0 && System.nanoTime() < deadline) {
                Thread.sleep(20);
            }
            assertThat(filesIn(dir)).as("temp files left in " + dir).isZero();
        }

        @Test
        void oversizedStream_rejectedWhileStreaming_notAfterFullTransfer() throws IOException {
            AtomicInteger emitted = new AtomicInteger();
            FilePart part = streamingPart(1000, emitted); // ~1 MiB offered

            assertThatThrownBy(() -> FilePartSource.from(part, 3 * CHUNK, tempDir).block())
                    .isInstanceOfSatisfying(FileStorageException.class,
                            e -> assertThat(e.getMessageKey()).isEqualTo(FileStorageException.FILE_TOO_LARGE));

            // Stopped right after crossing the limit instead of writing all 1000 chunks
            assertThat(emitted.get()).isLessThan(10);
            assertThat(filesIn(tempDir)).isZero();
        }

        @Test
        void exactlyAtLimit_accepted_allBytesWritten() throws IOException {
            AtomicInteger emitted = new AtomicInteger();
            FilePart part = streamingPart(4, emitted);

            try (FilePartSource source = FilePartSource.from(part, 4 * CHUNK, tempDir).block()) {
                assertThat(source).isNotNull();
                assertThat(source.getSize()).isEqualTo(4L * CHUNK);
                try (InputStream in = source.getInputStream()) {
                    byte[] all = in.readAllBytes();
                    assertThat(all).hasSize(4 * CHUNK);
                    assertThat(all[0]).isZero();
                    assertThat((int) all[4 * CHUNK - 1]).isEqualTo(3);
                }
            }
            assertThat(filesIn(tempDir)).isZero();
        }

        @Test
        void oneByteOverLimit_rejected() throws IOException {
            FilePart part = streamingPart(4, new AtomicInteger());

            assertThatThrownBy(() -> FilePartSource.from(part, 4L * CHUNK - 1, tempDir).block())
                    .isInstanceOf(FileStorageException.class);
            assertThat(filesIn(tempDir)).isZero();
        }

        @Test
        void declaredContentLengthOverLimit_rejectedWithoutReading() throws IOException {
            FilePart part = mock(FilePart.class);
            HttpHeaders headers = new HttpHeaders();
            headers.setContentLength(10_000);
            when(part.headers()).thenReturn(headers);
            when(part.filename()).thenReturn("declared.bin");

            assertThatThrownBy(() -> FilePartSource.from(part, 1000, tempDir).block())
                    .isInstanceOfSatisfying(FileStorageException.class,
                            e -> assertThat(e.getMessageKey()).isEqualTo(FileStorageException.FILE_TOO_LARGE));
            verify(part, never()).content();
            verify(part, never()).transferTo(any(Path.class));
            assertThat(filesIn(tempDir)).isZero();
        }

        @Test
        void unlimited_acceptsLargeContent() throws IOException {
            AtomicInteger emitted = new AtomicInteger();
            FilePart part = streamingPart(200, emitted);

            try (FilePartSource source = FilePartSource.from(part, 0, tempDir).block()) {
                assertThat(source.getSize()).isEqualTo(200L * CHUNK);
            }
            assertThat(emitted.get()).isEqualTo(200);
            assertThat(filesIn(tempDir)).isZero();
        }

        @Test
        void neverCallsTransferTo() throws IOException {
            FilePart part = mockFilePart("u.txt", "hello".getBytes(StandardCharsets.UTF_8));

            try (FilePartSource source = FilePartSource.from(part, 0, tempDir).block()) {
                assertThat(source.getSize()).isEqualTo(5);
            }
            verify(part, never()).transferTo(any(Path.class));
        }

        @Test
        void tempFileCreatedInGivenDirectory() throws IOException {
            FilePart part = mockFilePart("d.txt", "hello".getBytes(StandardCharsets.UTF_8));

            try (FilePartSource source = FilePartSource.from(part, 0, tempDir).block()) {
                assertThat(source).isNotNull();
                assertThat(filesIn(tempDir)).isEqualTo(1);
            }
            assertThat(filesIn(tempDir)).isZero();
        }

        @Test
        void cancelDuringLimitedTransfer_deletesTempFile() throws Exception {
            FilePart part = mock(FilePart.class);
            when(part.filename()).thenReturn("stuck.bin");
            when(part.headers()).thenReturn(new HttpHeaders());
            // One chunk, then the client stalls forever
            when(part.content()).thenReturn(Flux.concat(
                    Flux.just(DefaultDataBufferFactory.sharedInstance.wrap(new byte[CHUNK])),
                    Flux.never()));

            Disposable subscription = FilePartSource.from(part, 10L * CHUNK, tempDir).subscribe();
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (filesIn(tempDir) == 0 && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertThat(filesIn(tempDir)).isEqualTo(1);

            subscription.dispose(); // client disconnected

            awaitEmpty(tempDir);
        }

        @Test
        void cancelAtAnyPoint_neverLeaksTempFile_stress() throws Exception {
            // Cancels at varying moments, including between temp-file creation
            // and the transfer starting.
            for (int i = 0; i < 300; i++) {
                FilePart part = mock(FilePart.class);
                when(part.filename()).thenReturn("race.bin");
                when(part.headers()).thenReturn(new HttpHeaders());
                when(part.content()).thenReturn(Flux.never());

                Disposable subscription = FilePartSource.from(part, 10L * CHUNK, tempDir).subscribe();
                if (i % 3 == 1) {
                    Thread.onSpinWait();
                } else if (i % 3 == 2) {
                    while (filesIn(tempDir) == 0) {
                        Thread.onSpinWait();
                    }
                }
                subscription.dispose();
            }

            awaitEmpty(tempDir);
        }

        @Test
        void cancelDuringUnlimitedTransfer_deletesTempFile() throws Exception {
            FilePart part = mock(FilePart.class);
            when(part.filename()).thenReturn("stuck.bin");
            CountDownLatch firstChunkWritten = new CountDownLatch(1);
            when(part.content()).thenReturn(Flux.concat(
                    Flux.just(DefaultDataBufferFactory.sharedInstance.wrap(new byte[]{1, 2, 3})),
                    Flux.<DataBuffer>never().doOnSubscribe(sub -> firstChunkWritten.countDown())));

            Disposable subscription = FilePartSource.from(part, 0, tempDir).subscribe();
            assertThat(firstChunkWritten.await(5, TimeUnit.SECONDS)).isTrue();

            subscription.dispose();

            awaitEmpty(tempDir);
        }

        @Test
        void streamError_deletesTempFile() throws Exception {
            FilePart part = mock(FilePart.class);
            when(part.filename()).thenReturn("broken.bin");
            when(part.headers()).thenReturn(new HttpHeaders());
            when(part.content()).thenReturn(Flux.concat(
                    Flux.just(DefaultDataBufferFactory.sharedInstance.wrap(new byte[CHUNK])),
                    Flux.error(new IllegalStateException("connection reset"))));

            assertThatThrownBy(() -> FilePartSource.from(part, 10L * CHUNK, tempDir).block())
                    .hasMessageContaining("connection reset");
            awaitEmpty(tempDir);
        }

        @Test
        void negativeMaxSize_rejected() {
            FilePart part = mock(FilePart.class);
            assertThatThrownBy(() -> FilePartSource.from(part, -1, tempDir).block())
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    // ── FileSource contract ─────────────────────────────────────────

    @Nested
    class FileSourceContract {

        @Test
        void implementsFileSource() {
            byte[] content = "check".getBytes(StandardCharsets.UTF_8);
            FilePart filePart = mockFilePart("contract.txt", content);

            try (FilePartSource source = FilePartSource.from(filePart).block()) {
                assertThat(source).isNotNull();
                assertThat(source).isInstanceOf(io.github.dornol.filekit.domain.FileSource.class);
                assertThat(source).isInstanceOf(java.io.Closeable.class);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }

        @Test
        void getOriginalFilename_returnsExactFilename() throws IOException {
            FilePart filePart = mockFilePart("photo.jpg", new byte[]{1, 2, 3});

            try (FilePartSource source = FilePartSource.from(filePart).block()) {
                assertThat(source).isNotNull();
                assertThat(source.getOriginalFilename()).isEqualTo("photo.jpg");
            }
        }

        @Test
        void getSize_matchesActualContentLength() throws IOException {
            byte[] content = "exactly 26 bytes of data!!".getBytes(StandardCharsets.UTF_8);
            FilePart filePart = mockFilePart("sized.txt", content);

            try (FilePartSource source = FilePartSource.from(filePart).block()) {
                assertThat(source).isNotNull();
                assertThat(source.getSize()).isEqualTo(26);
            }
        }

        @Test
        void isEmpty_falseForNonEmptyFile() throws IOException {
            FilePart filePart = mockFilePart("notempty.txt", new byte[]{1});

            try (FilePartSource source = FilePartSource.from(filePart).block()) {
                assertThat(source).isNotNull();
                assertThat(source.isEmpty()).isFalse();
            }
        }

        @Test
        void isEmpty_trueForEmptyFile() throws IOException {
            FilePart filePart = mockFilePart("empty.txt", new byte[0]);

            try (FilePartSource source = FilePartSource.from(filePart).block()) {
                assertThat(source).isNotNull();
                assertThat(source.isEmpty()).isTrue();
            }
        }
    }

}
