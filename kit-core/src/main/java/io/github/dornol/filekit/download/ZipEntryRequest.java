package io.github.dornol.filekit.download;

import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * One file to put in a ZIP download, optionally under a chosen entry name.
 *
 * @param fileKey   key of the file
 * @param entryName path of the entry inside the ZIP (e.g. {@code photos/2024/a.jpg}),
 *                  or {@code null} to use the file's name; segments are separated by
 *                  {@code /} and must be safe file names
 * @since 0.2.4
 */
public record ZipEntryRequest(String fileKey, @Nullable String entryName) {

    /**
     * Validates the components.
     *
     * @param fileKey   key of the file
     * @param entryName path of the entry inside the ZIP, or {@code null}
     * @throws NullPointerException     if {@code fileKey} is null
     * @throws IllegalArgumentException if {@code entryName} is absolute, contains
     *                                  {@code .}/{@code ..} or empty segments,
     *                                  backslashes or control characters
     */
    public ZipEntryRequest {
        Objects.requireNonNull(fileKey, "fileKey");
        if (entryName != null) {
            ZipEntryNames.requireSafe(entryName);
        }
    }

    /**
     * Requests a file under its own name.
     *
     * @param fileKey key of the file
     * @return the request
     */
    public static ZipEntryRequest of(String fileKey) {
        return new ZipEntryRequest(fileKey, null);
    }

    /**
     * Requests a file under the given entry name.
     *
     * @param fileKey   key of the file
     * @param entryName path of the entry inside the ZIP
     * @return the request
     */
    public static ZipEntryRequest of(String fileKey, String entryName) {
        return new ZipEntryRequest(fileKey, Objects.requireNonNull(entryName, "entryName"));
    }
}
