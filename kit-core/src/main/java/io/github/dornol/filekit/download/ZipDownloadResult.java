package io.github.dornol.filekit.download;

import io.github.dornol.filekit.storage.FileStorageException;

import java.util.List;
import java.util.Objects;

/**
 * Outcome of a completed {@link ZipDownloadService#write}.
 *
 * @param writtenCount number of files written to the ZIP
 * @param skipped      files left out under {@link ZipFailurePolicy#SKIP_UNAVAILABLE};
 *                     always empty under {@link ZipFailurePolicy#ABORT}
 * @since 0.2.4
 */
public record ZipDownloadResult(int writtenCount, List<Skipped> skipped) {

    /**
     * Validates the components.
     *
     * @param writtenCount number of files written to the ZIP
     * @param skipped      files left out
     * @throws NullPointerException     if {@code skipped} is null
     * @throws IllegalArgumentException if {@code writtenCount} is negative
     */
    public ZipDownloadResult {
        if (writtenCount < 0) {
            throw new IllegalArgumentException("writtenCount must not be negative: " + writtenCount);
        }
        skipped = List.copyOf(Objects.requireNonNull(skipped, "skipped"));
    }

    /**
     * Returns whether every file was written.
     *
     * @return true if nothing was skipped
     */
    public boolean isComplete() {
        return skipped.isEmpty();
    }

    /**
     * A file left out of the ZIP.
     *
     * @param fileKey   key of the file
     * @param entryName the entry name it would have had
     * @param cause     why its content could not be opened
     */
    public record Skipped(String fileKey, String entryName, FileStorageException cause) {

        /**
         * Validates the components.
         *
         * @param fileKey   key of the file
         * @param entryName the entry name it would have had
         * @param cause     why its content could not be opened
         * @throws NullPointerException if a component is null
         */
        public Skipped {
            Objects.requireNonNull(fileKey, "fileKey");
            Objects.requireNonNull(entryName, "entryName");
            Objects.requireNonNull(cause, "cause");
        }
    }
}
