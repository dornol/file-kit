package io.github.dornol.filekit.spring.upload;

import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.spring.validator.FilePartSource;
import io.github.dornol.filekit.upload.FileUploadService;
import org.jspecify.annotations.Nullable;
import org.springframework.http.codec.multipart.FilePart;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Reactive adapter for the blocking core upload service.
 * Blocking file I/O is scheduled on Reactor's bounded-elastic scheduler and
 * the temporary {@link FilePartSource} is cleaned up on success, failure, or cancellation.
 */
public final class ReactiveFileUploadService {

    private final FileUploadService delegate;
    private final long maxUploadSize;
    private final @Nullable Path tempDirectory;

    /**
     * Creates the service, buffering parts in the system temp directory.
     *
     * @param delegate      the blocking upload service
     * @param maxUploadSize size limit in bytes; 0 means unlimited
     * @throws IllegalArgumentException if {@code maxUploadSize} is negative
     */
    public ReactiveFileUploadService(FileUploadService delegate, long maxUploadSize) {
        this(delegate, maxUploadSize, null);
    }

    /**
     * Creates the service.
     *
     * @param tempDirectory directory for buffering parts ({@code null}: system default)
     * @param delegate      the blocking upload service
     * @param maxUploadSize size limit in bytes; 0 means unlimited
     * @since 0.2.4
     */
    public ReactiveFileUploadService(FileUploadService delegate, long maxUploadSize,
                                     @Nullable Path tempDirectory) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        if (maxUploadSize < 0) {
            throw new IllegalArgumentException("maxUploadSize must not be negative");
        }
        this.maxUploadSize = maxUploadSize;
        this.tempDirectory = tempDirectory;
    }

    /**
     * Uploads a WebFlux file part and cleans its temporary buffer afterward.
     *
     * @param filePart    the uploaded part
     * @param storageType storage backend to use
     * @param bucket      target bucket
     * @return the saved metadata; errors if the part is too large or the upload fails
     */
    public Mono<FileMetadata> upload(FilePart filePart, Enum<?> storageType, String bucket) {
        Objects.requireNonNull(filePart, "filePart");
        return FilePartSource.from(filePart, maxUploadSize, tempDirectory)
                .flatMap(source -> Mono.using(
                        () -> source,
                        value -> Mono.fromCallable(() -> delegate.upload(value, storageType, bucket))
                                .subscribeOn(Schedulers.boundedElastic()),
                        value -> closeQuietly(value)
                ));
    }

    private static void closeQuietly(FilePartSource source) {
        try {
            source.close();
        } catch (IOException ignored) {
            // best-effort cleanup; the upload result is already determined
        }
    }
}
