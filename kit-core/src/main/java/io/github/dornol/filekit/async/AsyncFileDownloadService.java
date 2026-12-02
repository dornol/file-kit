package io.github.dornol.filekit.async;

import io.github.dornol.filekit.domain.DownloadResult;
import io.github.dornol.filekit.download.FileDownloadService;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;

/**
 * Async wrapper around {@link FileDownloadService}. See
 * {@linkplain io.github.dornol.filekit.async package docs} for executor
 * selection, exception propagation, and cancellation semantics.
 *
 * <p><b>Stream caveat:</b> the {@link DownloadResult#content()} stream is
 * consumed on the caller thread, not on the async executor. Reading to EOF
 * (required to finalize checksum verification) blocks the caller. Callers that
 * need fully-async consumption must wrap the read in another
 * {@code supplyAsync} or pipe the stream through an I/O framework of their
 * choice.</p>
 *
 * @since 0.1.16
 */
public final class AsyncFileDownloadService {

    private final FileDownloadService sync;
    private final Executor executor;

    /**
     * Starts building an async wrapper.
     *
     * @param sync the synchronous service to delegate to
     * @return a builder using {@link ForkJoinPool#commonPool()} unless an
     *         executor is set
     * @throws NullPointerException if {@code sync} is null
     */
    public static Builder builder(FileDownloadService sync) {
        return new Builder(sync);
    }

    private AsyncFileDownloadService(Builder b) {
        this.sync = Objects.requireNonNull(b.sync, "sync");
        this.executor = Objects.requireNonNull(b.executor, "executor");
    }

    /**
     * Asynchronously downloads a file. Mirrors {@link FileDownloadService#download}.
     *
     * @param fileKey key of the file
     * @return a future with the download result; the caller closes its stream
     */
    public CompletableFuture<DownloadResult> downloadAsync(String fileKey) {
        return CompletableFuture.supplyAsync(() -> sync.download(fileKey), executor);
    }

    /**
     * Asynchronously resolves a storage URI. Mirrors {@link FileDownloadService#resolveUri}.
     *
     * @param fileKey key of the file
     * @return a future with the URI from the storage backend
     */
    public CompletableFuture<String> resolveUriAsync(String fileKey) {
        return CompletableFuture.supplyAsync(() -> sync.resolveUri(fileKey), executor);
    }

    /**
     * Asynchronously generates a pre-signed URL. Mirrors {@link FileDownloadService#generatePresignedUrl}.
     *
     * @param fileKey    key of the file
     * @param expiration how long the URL stays valid
     * @return a future with the pre-signed URL
     */
    public CompletableFuture<String> generatePresignedUrlAsync(String fileKey, Duration expiration) {
        return CompletableFuture.supplyAsync(
                () -> sync.generatePresignedUrl(fileKey, expiration), executor);
    }

    /** Builder for {@link AsyncFileDownloadService}. */
    public static final class Builder {

        private final FileDownloadService sync;
        private Executor executor = ForkJoinPool.commonPool();

        private Builder(FileDownloadService sync) {
            this.sync = Objects.requireNonNull(sync, "sync");
        }

        /**
         * Sets the executor used to run async operations. See
         * {@linkplain io.github.dornol.filekit.async package docs} for
         * selection guidance.
         *
         * @param executor the executor that runs each operation
         * @return this builder
         * @throws NullPointerException if {@code executor} is null
         */
        public Builder executor(Executor executor) {
            this.executor = Objects.requireNonNull(executor, "executor");
            return this;
        }

        /**
         * Builds the async service.
         *
         * @return a new {@link AsyncFileDownloadService}
         */
        public AsyncFileDownloadService build() {
            return new AsyncFileDownloadService(this);
        }
    }
}
