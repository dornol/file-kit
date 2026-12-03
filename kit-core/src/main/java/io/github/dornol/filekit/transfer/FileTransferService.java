package io.github.dornol.filekit.transfer;

import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.event.FileEventPublisher;
import io.github.dornol.filekit.io.TempFileBuffer;
import io.github.dornol.filekit.quota.QuotaChecker;
import io.github.dornol.filekit.spi.FileMetadataRepository;
import io.github.dornol.filekit.storage.AbstractFileOperationService;
import io.github.dornol.filekit.storage.FileStorage;
import io.github.dornol.filekit.storage.FileStorageException;
import io.github.dornol.filekit.storage.FileStorageResolver;
import io.github.dornol.filekit.storage.FileUploadCommand;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Provides file copy and move operations between storage backends.
 *
 * <p>Content is normally streamed through a temp file: loaded from the source
 * storage, then uploaded to the target. When source and target are the same
 * storage instance, the storage is first asked to copy the object itself via
 * {@link FileStorage#copy(FileMetadata, String, String)} (for example S3
 * {@code CopyObject}), and the content is streamed only if it declines. With a
 * {@link QuotaChecker}, a storage-side copy also needs
 * {@link FileStorage#storedSize(FileMetadata)} to check the quota first.</p>
 */
public class FileTransferService extends AbstractFileOperationService {

    private static final Logger log = LoggerFactory.getLogger(FileTransferService.class);

    private static final String TEMP_TRANSFER_PREFIX = "file-kit-transfer-";

    private final @Nullable QuotaChecker quotaChecker;
    private final FileEventPublisher eventPublisher;
    private final @Nullable Path tempDirectory;

    /**
     * Creates a builder with the two required dependencies.
     *
     * @param metadataRepository repository for file metadata lookup and persistence
     * @param storageResolver    resolver to find storage backends by type
     * @return a new builder instance
     */
    public static Builder builder(FileMetadataRepository metadataRepository,
                                  FileStorageResolver storageResolver) {
        return new Builder(metadataRepository, storageResolver);
    }

    private FileTransferService(Builder b) {
        super(b.metadataRepository, b.storageResolver);
        this.quotaChecker = b.quotaChecker;
        this.eventPublisher = Objects.requireNonNull(b.eventPublisher, "eventPublisher");
        this.tempDirectory = b.tempDirectory;
    }

    /** Builder for {@link FileTransferService}. */
    public static final class Builder {

        private final FileMetadataRepository metadataRepository;
        private final FileStorageResolver storageResolver;
        private @Nullable QuotaChecker quotaChecker;
        private FileEventPublisher eventPublisher = new FileEventPublisher(List.of());
        private @Nullable Path tempDirectory;

        private Builder(FileMetadataRepository metadataRepository,
                        FileStorageResolver storageResolver) {
            this.metadataRepository = Objects.requireNonNull(metadataRepository, "metadataRepository");
            this.storageResolver = Objects.requireNonNull(storageResolver, "storageResolver");
        }

        /**
         * Sets the quota checker applied to the target bucket (default: none).
         *
         * @param quotaChecker optional quota checker for target bucket
         * @return this builder
         */
        public Builder quotaChecker(@Nullable QuotaChecker quotaChecker) {
            this.quotaChecker = quotaChecker;
            return this;
        }

        /**
         * Sets the event publisher (default: no listeners).
         *
         * @param eventPublisher publisher for file lifecycle events
         * @return this builder
         */
        public Builder eventPublisher(FileEventPublisher eventPublisher) {
            this.eventPublisher = eventPublisher;
            return this;
        }

        /**
         * Directory to create transfer temp files in. {@code null} (default)
         * uses the system temp directory.
         *
         * @param tempDirectory an existing directory, or {@code null} for the system temp directory
         * @return this builder
         * @since 0.1.25
         */
        public Builder tempDirectory(@Nullable Path tempDirectory) {
            this.tempDirectory = tempDirectory;
            return this;
        }

        /**
         * Builds the service.
         *
         * @return a new {@link FileTransferService}
         */
        public FileTransferService build() {
            return new FileTransferService(this);
        }
    }

    /**
     * Copies a file to a target storage backend and bucket.
     *
     * <p>Creates a new file with a new UUID key while preserving the original
     * filename, checksum, and format.</p>
     *
     * <p>The copy is saved as a <em>second</em> metadata record with the same
     * checksum as the source. A unique constraint on the checksum column
     * (an option only with upload deduplication enabled) therefore makes copy
     * (and {@link #move}) fail; scope such a constraint so that copies are
     * allowed if you use this service. If metadata persistence fails for any reason,
     * the object already written to the target storage is deleted best-effort
     * and the repository's exception is propagated.</p>
     *
     * @param fileKey           key of the source file
     * @param targetStorageType target storage backend
     * @param targetBucket      target bucket name
     * @return metadata of the copied file
     */
    public FileMetadata copy(String fileKey, Enum<?> targetStorageType, String targetBucket) {
        Objects.requireNonNull(fileKey, "fileKey");
        Objects.requireNonNull(targetStorageType, "targetStorageType");
        Objects.requireNonNull(targetBucket, "targetBucket");

        FileMetadata source = metadataRepository.getByKey(fileKey);
        FileMetadata copied = doCopy(source, targetStorageType, targetBucket);
        log.info("File copied: sourceKey={}, newKey={}, targetBucket={}",
                fileKey, copied.key(), targetBucket);
        eventPublisher.fireCopied(source, copied);
        return copied;
    }

    /**
     * Moves a file to a target storage backend and bucket.
     *
     * <p>Copies the file to the target, then deletes the source file and its metadata.</p>
     *
     * <p><strong>Partial failure:</strong> If the copy succeeds but source deletion fails,
     * a {@link FileStorageException} with code {@link FileStorageException#MOVE_FAILED}
     * is thrown. In this case the copied file and its metadata already exist in the target.
     * The exception message contains the source file key. To clean up the orphaned copy,
     * query metadata by checksum ({@link FileMetadataRepository#findByChecksum})
     * or search the target bucket directly.</p>
     *
     * @param fileKey           key of the source file
     * @param targetStorageType target storage backend
     * @param targetBucket      target bucket name
     * @return metadata of the moved file
     */
    public FileMetadata move(String fileKey, Enum<?> targetStorageType, String targetBucket) {
        Objects.requireNonNull(fileKey, "fileKey");
        Objects.requireNonNull(targetStorageType, "targetStorageType");
        Objects.requireNonNull(targetBucket, "targetBucket");

        FileMetadata source = metadataRepository.getByKey(fileKey);
        FileMetadata copied = doCopy(source, targetStorageType, targetBucket);

        try {
            metadataRepository.deleteByKey(fileKey);
            resolveStorage(source).delete(source);
            log.info("File moved: sourceKey={}, newKey={}", fileKey, copied.key());
        } catch (Exception e) {
            log.warn("Source deletion failed after copy (newKey={}): {}", copied.key(), e.getMessage());
            throw new FileStorageException(FileStorageException.MOVE_FAILED,
                    "File copied but source deletion failed: " + fileKey, e);
        }

        eventPublisher.fireMoved(source, copied);
        return copied;
    }

    /**
     * Copies multiple files to a target storage backend and bucket using a best-effort strategy.
     *
     * <p>Attempts to copy every file and collects results. Does not stop on first failure.</p>
     *
     * @param fileKeys          collection of source file keys
     * @param targetStorageType target storage backend
     * @param targetBucket      target bucket name
     * @return result indicating which copies succeeded and which failed
     */
    public BatchTransferResult copyAll(Collection<String> fileKeys,
                                       Enum<?> targetStorageType, String targetBucket) {
        Objects.requireNonNull(fileKeys, "fileKeys");
        Objects.requireNonNull(targetStorageType, "targetStorageType");
        Objects.requireNonNull(targetBucket, "targetBucket");

        List<FileMetadata> succeeded = new ArrayList<>();
        Map<String, String> failed = new LinkedHashMap<>();

        for (String fileKey : fileKeys) {
            try {
                FileMetadata copied = copy(fileKey, targetStorageType, targetBucket);
                succeeded.add(copied);
            } catch (Exception e) {
                log.warn("Failed to copy file: key={}", fileKey, e);
                failed.put(fileKey, e.getMessage());
            }
        }

        log.info("Batch copy completed: {} succeeded, {} failed out of {} requested",
                succeeded.size(), failed.size(), fileKeys.size());
        return new BatchTransferResult(succeeded, failed);
    }

    /**
     * Moves multiple files to a target storage backend and bucket using a best-effort strategy.
     *
     * <p>Attempts to move every file and collects results. Does not stop on first failure.</p>
     *
     * @param fileKeys          collection of source file keys
     * @param targetStorageType target storage backend
     * @param targetBucket      target bucket name
     * @return result indicating which moves succeeded and which failed
     */
    public BatchTransferResult moveAll(Collection<String> fileKeys,
                                       Enum<?> targetStorageType, String targetBucket) {
        Objects.requireNonNull(fileKeys, "fileKeys");
        Objects.requireNonNull(targetStorageType, "targetStorageType");
        Objects.requireNonNull(targetBucket, "targetBucket");

        List<FileMetadata> succeeded = new ArrayList<>();
        Map<String, String> failed = new LinkedHashMap<>();

        for (String fileKey : fileKeys) {
            try {
                FileMetadata moved = move(fileKey, targetStorageType, targetBucket);
                succeeded.add(moved);
            } catch (Exception e) {
                log.warn("Failed to move file: key={}", fileKey, e);
                failed.put(fileKey, e.getMessage());
            }
        }

        log.info("Batch move completed: {} succeeded, {} failed out of {} requested",
                succeeded.size(), failed.size(), fileKeys.size());
        return new BatchTransferResult(succeeded, failed);
    }

    private FileMetadata doCopy(FileMetadata source, Enum<?> targetStorageType, String targetBucket) {
        FileStorage sourceStorage = resolveStorage(source);
        FileStorage targetStorage = storageResolver.resolve(targetStorageType);

        String newKey = UUID.randomUUID().toString();

        try {
            FileLocation newLocation = sourceStorage == targetStorage
                    ? copyWithinStorage(targetStorage, source, newKey, targetStorageType, targetBucket)
                    : null;
            if (newLocation == null) {
                newLocation = streamCopy(sourceStorage, targetStorage, source, newKey,
                        targetStorageType, targetBucket);
            }
            FileMetadata copied = new FileMetadata(
                    newKey, source.name(), source.size(), source.checksum(),
                    source.format(), newLocation
            );

            try {
                return metadataRepository.save(copied);
            } catch (RuntimeException saveFailure) {
                // The object is already in the target storage; without
                // metadata nobody can reach it, so remove it.
                cleanupTargetBestEffort(targetStorage, copied, saveFailure);
                throw saveFailure;
            }
        } catch (FileStorageException e) {
            throw e;
        } catch (Exception e) {
            throw new FileStorageException(FileStorageException.COPY_FAILED,
                    "Failed to copy file: " + source.key(), e);
        }
    }

    /**
     * Lets the storage copy the object itself ({@link FileStorage#copy}).
     * Returns null when it does not, or when a quota must be checked and the
     * storage cannot report the stored size: the caller then streams.
     */
    private @Nullable FileLocation copyWithinStorage(FileStorage storage, FileMetadata source, String newKey,
                                                     Enum<?> targetStorageType, String targetBucket) {
        if (quotaChecker != null) {
            long storedSize = storage.storedSize(source);
            if (storedSize < 0) {
                return null;
            }
            quotaChecker.check(targetStorageType, targetBucket, storedSize);
        }
        FileLocation location = storage.copy(source, newKey, targetBucket);
        if (location != null) {
            log.debug("Storage-side copy: sourceKey={}, newKey={}", source.key(), newKey);
        }
        return location;
    }

    private FileLocation streamCopy(FileStorage sourceStorage, FileStorage targetStorage, FileMetadata source,
                                    String newKey, Enum<?> targetStorageType, String targetBucket)
            throws IOException {
        // Buffer to temp file to get the actual stored size (may differ from
        // metadata.size() when encryption is active).
        try (TempFileBuffer tempFile = TempFileBuffer.create(tempDirectory, TEMP_TRANSFER_PREFIX)) {
            try (InputStream content = sourceStorage.load(source)) {
                Files.copy(content, tempFile.path(), StandardCopyOption.REPLACE_EXISTING);
            }
            long actualSize = Files.size(tempFile.path());

            // Quota uses the stored size, as upload does: with encryption the
            // stored object is larger than the plaintext size in metadata.
            if (quotaChecker != null) {
                quotaChecker.check(targetStorageType, targetBucket, actualSize);
            }

            try (InputStream buffered = Files.newInputStream(tempFile.path())) {
                FileUploadCommand command = new FileUploadCommand(
                        newKey,
                        source.name(),
                        buffered,
                        actualSize,
                        source.format().mimeType(),
                        source.format().extension(),
                        targetBucket
                );
                return targetStorage.upload(command);
            }
        }
    }

    private static void cleanupTargetBestEffort(FileStorage targetStorage,
                                                FileMetadata copied,
                                                Throwable primary) {
        try {
            targetStorage.delete(copied);
        } catch (RuntimeException cleanupEx) {
            log.warn("Target storage cleanup failed after metadata save failure for key={}: {}",
                    copied.key(), cleanupEx.getMessage());
            primary.addSuppressed(cleanupEx);
        }
    }
}
