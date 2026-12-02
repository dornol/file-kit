package io.github.dornol.filekit.storage;

import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.spi.FileMetadataRepository;

import java.util.Objects;

/**
 * Base class for services that operate on stored files (download, delete, etc.).
 *
 * <p>Provides shared infrastructure: metadata lookup by key and storage resolution.</p>
 */
public abstract class AbstractFileOperationService {

    /** Looks up metadata by key. */
    protected final FileMetadataRepository metadataRepository;
    /** Finds the storage backend for a storage type. */
    protected final FileStorageResolver storageResolver;

    /**
     * Creates the service.
     *
     * @param metadataRepository metadata lookup
     * @param storageResolver    storage backend lookup
     * @throws NullPointerException if an argument is null
     */
    protected AbstractFileOperationService(FileMetadataRepository metadataRepository,
                                           FileStorageResolver storageResolver) {
        this.metadataRepository = Objects.requireNonNull(metadataRepository, "metadataRepository");
        this.storageResolver = Objects.requireNonNull(storageResolver, "storageResolver");
    }

    /**
     * Resolves the {@link FileStorage} for the given metadata's storage type.
     *
     * @param metadata the file's metadata
     * @return the storage backend holding the file
     * @throws FileStorageException if no backend is registered for the storage type
     */
    protected FileStorage resolveStorage(FileMetadata metadata) {
        return storageResolver.resolve(metadata.location().storageType());
    }

}
