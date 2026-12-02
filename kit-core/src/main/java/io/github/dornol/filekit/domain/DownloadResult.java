package io.github.dornol.filekit.domain;

import java.io.InputStream;
import java.util.Objects;

/**
 * Result of a file download containing metadata and the content stream.
 *
 * @param metadata file metadata
 * @param content  input stream to read the file content
 */
public record DownloadResult(
        FileMetadata metadata,
        InputStream content
) {
    /**
     * Validates the components.
     *
     * @param metadata file metadata
     * @param content  input stream to read the file content
     * @throws NullPointerException if a component is null
     */
    public DownloadResult {
        Objects.requireNonNull(metadata, "metadata");
        Objects.requireNonNull(content, "content");
    }
}
