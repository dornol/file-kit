package io.github.dornol.filekit.download;

import io.github.dornol.filekit.domain.FileMetadata;

import java.util.List;
import java.util.Objects;

/**
 * A checked ZIP download, ready to be written: every file was found, the
 * limits were met, and each file has a unique, safe entry name.
 *
 * <p>Created by {@link ZipDownloadService#prepare}; pass it to
 * {@link ZipDownloadService#write}. Immutable.</p>
 *
 * @since 0.2.4
 */
public final class ZipDownloadPlan {

    private final List<Entry> entries;
    private final long totalBytes;
    private final ZipDownloadOptions options;

    ZipDownloadPlan(List<Entry> entries, long totalBytes, ZipDownloadOptions options) {
        this.entries = List.copyOf(entries);
        this.totalBytes = totalBytes;
        this.options = options;
    }

    /**
     * Returns the files to write, in request order.
     *
     * @return the entries (unmodifiable)
     */
    public List<Entry> entries() {
        return entries;
    }

    /**
     * Returns the total size of the files, from their metadata. The ZIP itself
     * is smaller or slightly larger, depending on compression.
     *
     * @return total bytes
     */
    public long totalBytes() {
        return totalBytes;
    }

    /**
     * Returns the options the plan was prepared with.
     *
     * @return the options
     */
    public ZipDownloadOptions options() {
        return options;
    }

    /**
     * One file of the plan.
     *
     * @param metadata  the file's metadata
     * @param entryName its unique path inside the ZIP
     */
    public record Entry(FileMetadata metadata, String entryName) {

        /**
         * Validates the components.
         *
         * @param metadata  the file's metadata
         * @param entryName its path inside the ZIP
         * @throws NullPointerException if a component is null
         */
        public Entry {
            Objects.requireNonNull(metadata, "metadata");
            Objects.requireNonNull(entryName, "entryName");
        }
    }
}
