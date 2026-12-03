package io.github.dornol.filekit.storage;

import io.github.dornol.filekit.domain.FileLocation;

import java.time.Instant;
import java.util.Objects;

/**
 * An object found in a storage bucket by {@link FileStorage#listObjects(String)},
 * whether or not file metadata refers to it.
 *
 * @param location     where the object is stored
 * @param size         stored size in bytes (encrypted size when encryption is on)
 * @param lastModified when the object was last written
 * @since 0.2.4
 */
public record StoredObject(FileLocation location, long size, Instant lastModified) {

    /**
     * Validates the components.
     *
     * @param location     where the object is stored
     * @param size         stored size in bytes
     * @param lastModified when the object was last written
     * @throws NullPointerException     if location or lastModified is null
     * @throws IllegalArgumentException if size is negative
     */
    public StoredObject {
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(lastModified, "lastModified");
        if (size < 0) {
            throw new IllegalArgumentException("size must not be negative: " + size);
        }
    }
}
