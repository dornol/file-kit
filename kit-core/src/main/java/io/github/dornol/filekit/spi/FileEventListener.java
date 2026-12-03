package io.github.dornol.filekit.spi;

import io.github.dornol.filekit.domain.FileMetadata;

/**
 * SPI for receiving file lifecycle events.
 *
 * <p>All methods have default no-op implementations so listeners
 * can override only the events they care about.</p>
 */
public interface FileEventListener {

    /**
     * Called after an upload has been stored and its metadata saved.
     *
     * @param metadata the saved metadata
     */
    default void onUploaded(FileMetadata metadata) {}

    /**
     * Called when a download's content stream has been opened and is returned to the caller.
     *
     * @param metadata the downloaded file's metadata
     */
    default void onDownloaded(FileMetadata metadata) {}

    /**
     * Called after a file has been deleted.
     *
     * @param metadata the metadata the file had before deletion
     */
    default void onDeleted(FileMetadata metadata) {}

    /**
     * Called after a file has been copied.
     *
     * @param source the original file
     * @param copy   the new copy
     */
    default void onCopied(FileMetadata source, FileMetadata copy) {}

    /**
     * Called after a file has been moved.
     *
     * @param source the file before the move
     * @param moved  the file after the move
     */
    default void onMoved(FileMetadata source, FileMetadata moved) {}

    /**
     * Called after a file has been renamed.
     *
     * @param before the metadata before the rename
     * @param after  the metadata after the rename
     */
    default void onRenamed(FileMetadata before, FileMetadata after) {}

    /**
     * Called when an upload fails <b>after</b> the file content was successfully
     * written to storage. By the time this fires, file-kit has already attempted
     * to delete the file from storage.
     *
     * <p>Common triggers:
     * <ul>
     *   <li>The {@link io.github.dornol.filekit.upload.UploadCallback} threw —
     *       {@code cause} will be a
     *       {@link io.github.dornol.filekit.storage.FileStorageException}
     *       with {@link io.github.dornol.filekit.storage.FileStorageException#CALLBACK_FAILED}.
     *       Its {@link Throwable#getCause()} is the original callback exception.</li>
     *   <li>{@link FileMetadataRepository#save} threw — {@code cause} is the
     *       repository exception as-is (e.g. {@code SQLException},
     *       {@code DataAccessException}). Not wrapped by file-kit.</li>
     * </ul>
     *
     * <p>If storage cleanup itself failed, {@code cause.getSuppressed()}
     * contains the cleanup exception.
     *
     * <p><b>Not called</b> for failures before content reached storage:
     * validation, virus scan, quota rejection, or
     * {@link io.github.dornol.filekit.storage.FileStorage#upload} itself
     * throwing. Nothing was stored and no metadata exists, so those failures
     * reach the caller only as the thrown exception; a listener that undoes
     * bookkeeping here never sees an upload it did not count.
     *
     * <p><b>metadata is NOT persisted.</b> It is the in-memory instance that
     * would have been saved. Calling {@link FileMetadataRepository#getByKey}
     * with {@code metadata.key()} will throw not-found.
     *
     * <p><b>Do NOT delete storage again.</b> file-kit has already attempted it;
     * a second delete is at best a no-op. Typical uses: decrement external
     * quota counter, record audit log, emit failure metric.
     *
     * <p>Exceptions thrown from this method are swallowed and logged at WARN.
     *
     * @param metadata the metadata that would have been saved (not persisted)
     * @param cause    why the upload failed
     * @since 0.1.14
     */
    default void onUploadFailed(FileMetadata metadata, Throwable cause) {}

    /**
     * Called when a file's content could not be delivered.
     *
     * <p>Fired when {@code FileDownloadService.download} finds the metadata
     * but cannot open the content (storage load or decryption failed), and
     * when a file in a ZIP download fails, whether it was skipped or aborted
     * the ZIP. Failures that occur later, while the caller reads a stream
     * returned by {@code download} (for example a checksum mismatch at the
     * end of the stream), are not reported here.</p>
     *
     * <p>Exceptions thrown from this method are swallowed and logged at WARN.</p>
     *
     * @param metadata metadata of the file that could not be delivered
     * @param cause    why delivery failed
     * @since 0.2.4
     */
    default void onDownloadFailed(FileMetadata metadata, Throwable cause) {}
}
