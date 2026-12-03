package io.github.dornol.filekit.storage;

import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.io.BoundedInputStream;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;

/**
 * Abstraction for a file storage backend (e.g. local filesystem, S3, GCS).
 *
 * <p>Register one or more implementations as beans; they are resolved at
 * runtime by {@link FileStorageResolver} using the {@link #getStorageType() storageType} key.</p>
 */
public interface FileStorage {

    /**
     * Returns the enum constant identifying this storage backend.
     *
     * @return the storage type; unique among registered backends
     */
    Enum<?> getStorageType();

    /**
     * Uploads a file and returns its storage location.
     *
     * @param command upload details (key, content, bucket, etc.)
     * @return the resulting storage location
     */
    FileLocation upload(FileUploadCommand command);

    /**
     * Loads the file content as an input stream.
     *
     * @param metadata metadata of the file to load
     * @return input stream of the file content
     */
    InputStream load(FileMetadata metadata);

    /**
     * Deletes a file from storage.
     *
     * @param metadata metadata of the file to delete
     */
    void delete(FileMetadata metadata);

    /**
     * Resolves a URI for accessing the file (e.g. a download URL).
     *
     * @param metadata metadata of the file
     * @return URI string
     */
    String resolveUri(FileMetadata metadata);

    /**
     * Generates a pre-signed URL for direct file access.
     *
     * @param metadata   metadata of the file
     * @param expiration URL expiration duration
     * @return pre-signed URL string
     * @throws UnsupportedOperationException if this storage does not support pre-signed URLs
     */
    default String generatePresignedUrl(FileMetadata metadata, Duration expiration) {
        throw new UnsupportedOperationException(
                "Pre-signed URL generation is not supported by " + getClass().getSimpleName());
    }

    /**
     * Loads a byte range of the file content as an input stream.
     *
     * @param metadata metadata of the file to load
     * @param start    start byte offset (inclusive)
     * @param end      end byte offset (inclusive)
     * @return input stream of the requested byte range
     */
    default InputStream loadRange(FileMetadata metadata, long start, long end) {
        InputStream is = load(metadata);
        try {
            is.skipNBytes(start);
        } catch (IOException e) {
            try {
                is.close();
            } catch (IOException closeEx) {
                e.addSuppressed(closeEx);
            }
            throw new FileStorageException(FileStorageException.DOWNLOAD_FAILED,
                    "Failed to skip to byte offset " + start, e);
        }
        return new BoundedInputStream(is, end - start + 1);
    }

    /**
     * Copies a stored object to a new key and bucket within this storage,
     * so the caller does not have to stream the content through the
     * application (for example S3 {@code CopyObject}).
     *
     * <p>{@code FileTransferService} calls this for a copy or move whose
     * source and target are this same storage instance, and falls back to
     * {@link #load(FileMetadata) load} + {@link #upload(FileUploadCommand)
     * upload} when it returns {@code null}. The copy must hold the same bytes
     * as the stored source (encrypted content stays encrypted) and its object
     * key must derive from {@code targetKey} and the source's extension, as
     * {@link #upload(FileUploadCommand)} would derive it.</p>
     *
     * <p>The default returns {@code null}: copying is not supported. An
     * implementation may also return {@code null} for objects it cannot copy
     * natively (for example above a size limit).</p>
     *
     * @param source       metadata of the stored object to copy
     * @param targetKey    file key of the copy
     * @param targetBucket bucket of the copy
     * @return the location of the copy, or {@code null} if this storage does
     *         not copy the object itself
     * @throws FileStorageException if the copy fails
     * @since 0.2.4
     */
    default @Nullable FileLocation copy(FileMetadata source, String targetKey, String targetBucket) {
        return null;
    }

    /**
     * Returns the size in bytes of the stored object. With encryption this is
     * larger than {@link FileMetadata#size()}, the plaintext size.
     *
     * <p>{@code FileTransferService} uses it to check the target quota before
     * a {@link #copy(FileMetadata, String, String) storage-side copy}; when it
     * returns {@code -1} and a quota checker is configured, the copy is
     * streamed instead. The default returns {@code -1} (unknown).</p>
     *
     * @param metadata metadata of the stored object
     * @return the stored size in bytes, or {@code -1} if unknown
     * @throws FileStorageException if the object cannot be inspected
     * @since 0.2.4
     */
    default long storedSize(FileMetadata metadata) {
        return -1;
    }

}
