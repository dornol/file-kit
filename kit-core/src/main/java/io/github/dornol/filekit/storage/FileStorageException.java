package io.github.dornol.filekit.storage;

/**
 * Base exception for file storage operations.
 *
 * <p>Each instance carries a {@link #getMessageKey() messageKey} for i18n support.
 * Applications can map these keys to localized messages, similar to
 * {@code file-kit.validation.*} keys.</p>
 */
public class FileStorageException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** The i18n message key; part of the serialized form. */
    private final String messageKey;

    /**
     * Creates an exception.
     *
     * @param messageKey i18n message key, typically one of the constants in this class
     * @param message    detail message for logs
     */
    public FileStorageException(String messageKey, String message) {
        super(message);
        this.messageKey = messageKey;
    }

    /**
     * Creates an exception with a cause.
     *
     * @param messageKey i18n message key, typically one of the constants in this class
     * @param message    detail message for logs
     * @param cause      the underlying failure
     */
    public FileStorageException(String messageKey, String message, Throwable cause) {
        super(message, cause);
        this.messageKey = messageKey;
    }

    /**
     * Returns the message key for i18n lookup.
     *
     * @return message key (e.g. {@code "file-kit.storage.file-not-found"})
     */
    public String getMessageKey() {
        return messageKey;
    }

    /** File metadata not found by key or checksum. */
    public static final String FILE_NOT_FOUND = "file-kit.storage.file-not-found";

    /** No {@link FileStorage} registered for the requested storage type. */
    public static final String STORAGE_NOT_FOUND = "file-kit.storage.storage-not-found";

    /** Failed to write file to storage. */
    public static final String UPLOAD_FAILED = "file-kit.storage.upload-failed";

    /** Failed to read file from storage. */
    public static final String DOWNLOAD_FAILED = "file-kit.storage.download-failed";

    /** Failed to delete file from storage. */
    public static final String DELETE_FAILED = "file-kit.storage.delete-failed";

    /** Business callback failed after upload; file has been rolled back. */
    public static final String CALLBACK_FAILED = "file-kit.storage.callback-failed";

    /** File exceeds the configured maximum upload size. */
    public static final String FILE_TOO_LARGE = "file-kit.storage.file-too-large";

    /** Filename is invalid (too long, contains path traversal characters, etc.). */
    public static final String INVALID_FILENAME = "file-kit.storage.invalid-filename";

    /** Virus detected in uploaded file. */
    public static final String VIRUS_DETECTED = "file-kit.storage.virus-detected";

    /** Virus scan failed with an error. */
    public static final String VIRUS_SCAN_ERROR = "file-kit.storage.virus-scan-error";

    /** Image processing (metadata extraction or resize) failed. */
    public static final String IMAGE_PROCESSING_FAILED = "file-kit.image.processing-failed";

    /**
     * Image dimensions exceed the configured pixel limit; the image was rejected
     * before decoding. See {@link io.github.dornol.filekit.image.ImageIOLimits}.
     *
     * @since 0.2.4
     */
    public static final String IMAGE_TOO_LARGE = "file-kit.image.too-large";

    /** Pre-signed URL generation failed. */
    public static final String PRESIGNED_URL_FAILED = "file-kit.storage.presigned-url-failed";

    /** PDF processing failed. */
    public static final String PDF_PROCESSING_FAILED = "file-kit.pdf.processing-failed";

    /** Range request failed (e.g. invalid range). */
    public static final String RANGE_NOT_SATISFIABLE = "file-kit.storage.range-not-satisfiable";

    /** Archive processing (listing, extraction) failed. */
    public static final String ARCHIVE_PROCESSING_FAILED = "file-kit.archive.processing-failed";

    /** File copy operation failed. */
    public static final String COPY_FAILED = "file-kit.storage.copy-failed";

    /**
     * Listing the objects of a bucket failed.
     *
     * @since 0.2.4
     */
    public static final String LIST_FAILED = "file-kit.storage.list-failed";

    /** File move operation failed. */
    public static final String MOVE_FAILED = "file-kit.storage.move-failed";

    /** File encryption failed. */
    public static final String ENCRYPTION_FAILED = "file-kit.storage.encryption-failed";

    /** File decryption failed. */
    public static final String DECRYPTION_FAILED = "file-kit.storage.decryption-failed";

    /** Upload would exceed the configured quota for the target bucket. */
    public static final String QUOTA_EXCEEDED = "file-kit.storage.quota-exceeded";

    /** Downloaded file's checksum does not match the stored checksum. */
    public static final String CHECKSUM_MISMATCH = "file-kit.storage.checksum-mismatch";

    /**
     * A ZIP download request exceeds the configured file count or total size.
     *
     * @since 0.2.4
     */
    public static final String ZIP_LIMIT_EXCEEDED = "file-kit.storage.zip-limit-exceeded";

}
