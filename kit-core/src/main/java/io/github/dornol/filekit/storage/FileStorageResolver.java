package io.github.dornol.filekit.storage;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Resolves a {@link FileStorage} implementation by its {@link FileStorage#getStorageType() storageType}.
 *
 * <p>Constructed with a list of all available storages and builds
 * an internal lookup map for O(1) resolution.</p>
 */
public class FileStorageResolver {

    private final Map<Enum<?>, FileStorage> storageMap;

    /**
     * Creates a resolver over the given backends.
     *
     * @param storages available storage implementations; each must have a unique
     *                 {@link FileStorage#getStorageType() storageType}
     */
    public FileStorageResolver(List<FileStorage> storages) {
        this.storageMap = storages.stream()
                .collect(Collectors.toMap(
                        FileStorage::getStorageType,
                        s -> s,
                        (existing, duplicate) -> {
                            throw new IllegalArgumentException(
                                    "Duplicate storageType: " + existing.getStorageType()
                                            + " (classes: " + existing.getClass().getName()
                                            + ", " + duplicate.getClass().getName() + ")");
                        }));
    }

    /**
     * Returns the backend registered for a storage type.
     *
     * @param storageType the storage type
     * @return the backend
     * @throws FileStorageException with {@link FileStorageException#STORAGE_NOT_FOUND} if none is registered
     */
    public FileStorage resolve(Enum<?> storageType) {
        FileStorage storage = storageMap.get(storageType);
        if (storage == null) {
            throw new FileStorageException(FileStorageException.STORAGE_NOT_FOUND,
                    "No FileStorage registered for storage type: " + storageType);
        }
        return storage;
    }

}
