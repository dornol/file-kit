package io.github.dornol.filekit.spring.validator;

import io.github.dornol.filekit.domain.FileSource;
import io.github.dornol.filekit.storage.FileStorageException;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.codec.multipart.FilePart;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.channels.AsynchronousFileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Adapter that wraps a Spring WebFlux {@link FilePart} as a {@link FileSource}.
 *
 * <p>Because {@code FilePart.content()} returns a {@code Flux<DataBuffer>} that can only
 * be consumed once, this adapter streams the content to a temporary file. The resulting {@code FilePartSource} supports
 * multiple calls to {@link #getInputStream()}.</p>
 *
 * <p>Implements {@link Closeable} to clean up the temporary file. Use with
 * try-with-resources:</p>
 * <pre>{@code
 * FilePartSource.from(filePart)
 *     .flatMap(source -> Mono.fromCallable(() -> {
 *         try (source) {
 *             return uploadService.upload(source, storageType, bucket);
 *         }
 *     }).subscribeOn(Schedulers.boundedElastic()));
 * }</pre>
 */
public class FilePartSource implements FileSource, Closeable {

    private static final Object CANCELLED = new Object();

    private final String filename;
    private final Path tempFile;
    private final long size;

    private FilePartSource(String filename, Path tempFile, long size) {
        this.filename = filename;
        this.tempFile = tempFile;
        this.size = size;
    }

    /**
     * Creates a {@code FilePartSource} by buffering the {@link FilePart} content
     * to a temporary file.
     *
     * <p><strong>Threading:</strong> blocking file operations (creating,
     * closing and deleting the temp file) are scheduled on
     * {@code Schedulers.boundedElastic()}; content is written asynchronously.</p>
     *
     * @param filePart the WebFlux file part to wrap
     * @return a {@code Mono} that emits the buffered {@code FilePartSource}
     */
    public static Mono<FilePartSource> from(FilePart filePart) {
        return from(filePart, 0);
    }

    /**
     * Creates a source and rejects it when the content exceeds the limit.
     * A value of {@code 0} means unlimited.
     *
     * <p>With a limit, bytes are counted while streaming and the transfer stops
     * as soon as the limit is crossed (since 0.2.4; before, the whole part was
     * written to disk first). A declared part {@code Content-Length} above the
     * limit is rejected without reading. The temporary file is deleted if the
     * transfer fails or the subscription is cancelled, e.g. by a client
     * disconnect.</p>
     *
     * @param filePart the WebFlux file part to wrap
     * @param maxSize  size limit in bytes; 0 means unlimited
     * @return a {@code Mono} that emits the buffered source
     */
    public static Mono<FilePartSource> from(FilePart filePart, long maxSize) {
        return from(filePart, maxSize, null);
    }

    /**
     * Like {@link #from(FilePart, long)}, buffering into {@code tempDirectory}
     * ({@code null} for the system default). Use a bounded, private filesystem
     * in production.
     *
     * @param filePart      the WebFlux file part to wrap
     * @param maxSize       size limit in bytes; 0 means unlimited
     * @param tempDirectory an existing directory, or {@code null} for the system temp directory
     * @return a {@code Mono} that emits the buffered source
     * @since 0.2.4
     */
    public static Mono<FilePartSource> from(FilePart filePart, long maxSize, @Nullable Path tempDirectory) {
        if (maxSize < 0) {
            return Mono.error(new IllegalArgumentException("maxSize must not be negative"));
        }
        if (maxSize > 0 && declaredLength(filePart) > maxSize) {
            return Mono.error(tooLarge(maxSize));
        }
        return Mono.defer(() -> {
            AtomicLong written = new AtomicLong();
            // Holds the opened target, or CANCELLED once the subscriber cancels.
            // Closes the gap where cancellation arrives while the target is being
            // opened and it would never reach usingWhen's cleanup.
            AtomicReference<Object> slot = new AtomicReference<>();
            Mono<TempTarget> open = Mono.fromCallable(() -> {
                TempTarget target = TempTarget.open(tempDirectory);
                if (!slot.compareAndSet(null, target)) {
                    target.release(); // already cancelled; value is dropped downstream
                }
                return target;
            }).subscribeOn(Schedulers.boundedElastic());

            return Mono.usingWhen(
                            open,
                            target -> DataBufferUtils.write(limit(filePart.content(), maxSize, written), target.channel())
                                    .map(DataBufferUtils::release)
                                    .then(Mono.fromCallable(() -> {
                                        target.channel().close();
                                        return new FilePartSource(filePart.filename(), target.path(), written.get());
                                    }).subscribeOn(Schedulers.boundedElastic())),
                            // Success: the emitted source owns the file and deletes it on close()
                            target -> Mono.empty(),
                            (target, error) -> releaseAsync(target),
                            FilePartSource::releaseAsync)
                    .doOnCancel(() -> {
                        Object previous = slot.getAndSet(CANCELLED);
                        if (previous instanceof TempTarget target) {
                            target.release(); // idempotent with usingWhen's own cleanup
                        }
                    })
                    .doOnDiscard(FilePartSource.class, FilePartSource::closeQuietly);
        });
    }

    /**
     * The temp file together with its open channel. The channel is opened here,
     * before the target is handed out, so no later step re-creates a file that
     * cleanup already deleted.
     */
    private record TempTarget(Path path, AsynchronousFileChannel channel) {

        static TempTarget open(@Nullable Path tempDirectory) throws IOException {
            Path path = tempDirectory != null
                    ? Files.createTempFile(tempDirectory, "file-kit-", ".tmp")
                    : Files.createTempFile("file-kit-", ".tmp");
            try {
                return new TempTarget(path, AsynchronousFileChannel.open(path, StandardOpenOption.WRITE));
            } catch (IOException | RuntimeException e) {
                deleteSilently(path);
                throw e;
            }
        }

        void release() {
            try {
                channel.close();
            } catch (IOException ignored) {
                // best-effort cleanup
            }
            deleteSilently(path);
        }
    }

    private static Flux<DataBuffer> limit(Flux<DataBuffer> content, long maxSize, AtomicLong written) {
        return content.map(buffer -> {
            long total = written.addAndGet(buffer.readableByteCount());
            if (maxSize > 0 && total > maxSize) {
                DataBufferUtils.release(buffer);
                throw tooLarge(maxSize);
            }
            return buffer;
        });
    }

    private static long declaredLength(FilePart filePart) {
        HttpHeaders headers = filePart.headers();
        return headers != null ? headers.getContentLength() : -1;
    }

    private static FileStorageException tooLarge(long maxSize) {
        return new FileStorageException(FileStorageException.FILE_TOO_LARGE,
                "File size exceeds maximum allowed size " + maxSize);
    }

    private static Mono<Void> releaseAsync(TempTarget target) {
        return Mono.<Void>fromRunnable(target::release).subscribeOn(Schedulers.boundedElastic());
    }

    private static void closeQuietly(FilePartSource source) {
        try {
            source.close();
        } catch (IOException ignored) {
            // best-effort cleanup
        }
    }

    private static void deleteSilently(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // best-effort cleanup
        }
    }

    @Override
    public @Nullable String getOriginalFilename() {
        return filename;
    }

    @Override
    public InputStream getInputStream() throws IOException {
        return Files.newInputStream(tempFile);
    }

    @Override
    public long getSize() {
        return size;
    }

    @Override
    public boolean isEmpty() {
        return size == 0;
    }

    /**
     * Deletes the temporary file. Safe to call multiple times.
     */
    @Override
    public void close() throws IOException {
        Files.deleteIfExists(tempFile);
    }

}
