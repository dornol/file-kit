package io.github.dornol.filekit.download;

/**
 * What {@link ZipDownloadService#write} does when a file fails while the ZIP
 * is being streamed.
 *
 * <p>Whatever the policy, a failure in the <em>middle</em> of a file (a read
 * error, or a checksum mismatch detected at its end) always aborts: part of
 * that file is already written and cannot be taken back.</p>
 *
 * @since 0.2.4
 */
public enum ZipFailurePolicy {

    /**
     * Any failure aborts the ZIP: the exception propagates and the archive is
     * left without its central directory, so it cannot be opened as complete.
     * Over HTTP the client sees a failed download or an unreadable file, never
     * a valid ZIP with files silently missing. The default.
     */
    ABORT,

    /**
     * A file whose content cannot be opened (storage load or decryption fails
     * with a {@link io.github.dornol.filekit.storage.FileStorageException}) is
     * left out before any of its bytes are written, and listed in an error
     * report entry at the end of the ZIP
     * ({@link ZipDownloadOptions#errorReportName()}). Failures in the middle
     * of a file still abort.
     */
    SKIP_UNAVAILABLE
}
