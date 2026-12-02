package io.github.dornol.filekit.domain;

import java.util.Objects;
import io.github.dornol.filekit.validator.FilenameValidator;

/**
 * Metadata describing a stored file.
 *
 * @param key      unique identifier for the file
 * @param name     original filename as provided by the client
 * @param size     file size in bytes
 * @param checksum content checksum (algorithm determined by {@link io.github.dornol.filekit.spi.ChecksumCalculator})
 * @param format   detected file format
 * @param location physical storage location
 */
public record FileMetadata(
        String key,
        String name,
        long size,
        String checksum,
        FileFormat format,
        FileLocation location
) {
    /**
     * Validates the components.
     *
     * @param key      unique identifier for the file
     * @param name     original filename as provided by the client
     * @param size     file size in bytes
     * @param checksum content checksum (algorithm determined by {@link io.github.dornol.filekit.spi.ChecksumCalculator})
     * @param format   detected file format
     * @param location physical storage location
     * @throws NullPointerException if a component is null
     * @throws IllegalArgumentException if the size is negative, the name is unsafe, or the key or checksum is blank or contains control characters
     */
    public FileMetadata {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(name, "name");
        if (size < 0) {
            throw new IllegalArgumentException("size must not be negative: " + size);
        }
        Objects.requireNonNull(checksum, "checksum");
        Objects.requireNonNull(format, "format");
        Objects.requireNonNull(location, "location");
        if (!FilenameValidator.isSafe(name)) {
            throw new IllegalArgumentException("Invalid metadata filename");
        }
        if (key.isBlank() || checksum.isBlank()
                || key.chars().anyMatch(Character::isISOControl)
                || checksum.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Metadata key and checksum must be non-blank and printable");
        }
    }

    /**
     * Returns a copy of this metadata with a different filename.
     *
     * @param newName the new filename
     * @return new metadata instance with the updated name
     */
    public FileMetadata withName(String newName) {
        Objects.requireNonNull(newName, "newName");
        return new FileMetadata(key, newName, size, checksum, format, location);
    }
}
