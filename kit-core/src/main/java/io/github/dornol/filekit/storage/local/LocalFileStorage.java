package io.github.dornol.filekit.storage.local;

import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.storage.FileStorage;
import io.github.dornol.filekit.storage.FileStorageException;
import io.github.dornol.filekit.storage.FileUploadCommand;
import io.github.dornol.filekit.storage.StorageHealthCheck;
import io.github.dornol.filekit.storage.StoredObject;
import io.github.dornol.filekit.validator.BucketNameValidator;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * {@link FileStorage} implementation that stores files on the local filesystem.
 *
 * <p>Files are organized under {@code baseDir/bucket/objectKey} where the
 * object key is determined by the configured {@link ObjectKeyStrategy}.</p>
 *
 * <p>This class is not registered as a bean by default.
 * Users should instantiate and register it themselves:</p>
 * <pre>{@code
 * @Bean
 * public FileStorage localStorage() {
 *     return new LocalFileStorage(
 *             Path.of("/data/files"),
 *             StorageType.LOCAL,
 *             ObjectKeyStrategy.hashPrefixed(2));
 * }
 * }</pre>
 */
public class LocalFileStorage implements FileStorage, StorageHealthCheck {

    private static final Logger log = LoggerFactory.getLogger(LocalFileStorage.class);

    private final Path baseDir;
    private final Enum<?> storageType;
    private final ObjectKeyStrategy keyStrategy;

    /**
     * Creates a local file storage with the {@link ObjectKeyStrategy#flat() flat} strategy.
     *
     * @param baseDir     root directory for file storage
     * @param storageType enum constant identifying this storage
     */
    public LocalFileStorage(Path baseDir, Enum<?> storageType) {
        this(baseDir, storageType, ObjectKeyStrategy.flat());
    }

    /**
     * Creates a local file storage with a custom key strategy.
     *
     * @param baseDir     root directory for file storage
     * @param storageType enum constant identifying this storage
     * @param keyStrategy strategy for computing object keys
     */
    public LocalFileStorage(Path baseDir, Enum<?> storageType, ObjectKeyStrategy keyStrategy) {
        this.baseDir = baseDir.toAbsolutePath().normalize();
        this.storageType = storageType;
        this.keyStrategy = keyStrategy;
        try {
            Files.createDirectories(this.baseDir);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to create base directory", e);
        }
    }

    @Override
    public Enum<?> getStorageType() {
        return storageType;
    }

    /**
     * Returns the normalized root directory used by this storage.
     *
     * <p>This is useful for storage-specific maintenance jobs such as orphan
     * detection. Callers must not write outside the normal storage methods.</p>
     *
     * @return local storage root directory
     */
    public Path baseDirectory() {
        return baseDir;
    }

    @Override
    public void check() {
        if (!Files.isDirectory(baseDir) || !Files.isReadable(baseDir) || !Files.isWritable(baseDir)) {
            throw new IllegalStateException("Local storage directory is unavailable: " + baseDir);
        }
    }

    @Override
    public FileLocation upload(FileUploadCommand command) {
        String objectKey = keyStrategy.resolve(command.key(), command.extension());
        Path target = validatePath(baseDir.resolve(command.bucket()).resolve(objectKey),
                FileStorageException.UPLOAD_FAILED);
        try {
            Files.createDirectories(target.getParent());
            validateExistingParentPath(target.getParent());
            Path tmp = Files.createTempFile(target.getParent(), ".upload-", ".tmp");
            try {
                Files.copy(command.content(), tmp, StandardCopyOption.REPLACE_EXISTING);
                try {
                    Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    log.debug("ATOMIC_MOVE not supported, falling back to REPLACE_EXISTING");
                    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException e) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException deleteEx) {
                    e.addSuppressed(deleteEx);
                }
                throw e;
            }
        } catch (IOException e) {
            log.error("Failed to write file: {}", target, e);
            throw new FileStorageException(FileStorageException.UPLOAD_FAILED,
                    "Failed to write file", e);
        }
        return new FileLocation(command.bucket(), objectKey, storageType);
    }

    @Override
    public void delete(FileMetadata metadata) {
        Path filePath = resolveFilePath(metadata, FileStorageException.DELETE_FAILED);
        try {
            Files.deleteIfExists(filePath);
        } catch (IOException e) {
            log.error("Failed to delete file: {}", filePath, e);
            throw new FileStorageException(FileStorageException.DELETE_FAILED,
                    "Failed to delete file", e);
        }
    }

    @Override
    public InputStream load(FileMetadata metadata) {
        Path filePath = resolveFilePath(metadata, FileStorageException.DOWNLOAD_FAILED);
        validateExistingPath(filePath);
        try {
            return Files.newInputStream(filePath);
        } catch (IOException e) {
            log.error("Failed to read file: {}", filePath, e);
            throw new FileStorageException(FileStorageException.DOWNLOAD_FAILED,
                    "Failed to read file", e);
        }
    }

    /**
     * Copies the file within the base directory, without the caller's temp
     * file. The target is written like {@link #upload(FileUploadCommand)}
     * (temp file, atomic move, same path checks).
     *
     * @since 0.2.4
     */
    @Override
    public FileLocation copy(FileMetadata source, String targetKey, String targetBucket) {
        Path sourcePath = resolveFilePath(source, FileStorageException.COPY_FAILED);
        validateExistingPath(sourcePath);
        try (InputStream content = Files.newInputStream(sourcePath)) {
            return upload(new FileUploadCommand(targetKey, source.name(), content, Files.size(sourcePath),
                    source.format().mimeType(), source.format().extension(), targetBucket));
        } catch (IOException e) {
            log.error("Failed to copy file: {}", sourcePath, e);
            throw new FileStorageException(FileStorageException.COPY_FAILED,
                    "Failed to copy file", e);
        }
    }

    /**
     * Returns the file's size on disk.
     *
     * @since 0.2.4
     */
    @Override
    public long storedSize(FileMetadata metadata) {
        Path filePath = resolveFilePath(metadata, FileStorageException.DOWNLOAD_FAILED);
        validateExistingPath(filePath);
        try {
            return Files.size(filePath);
        } catch (IOException e) {
            throw new FileStorageException(FileStorageException.DOWNLOAD_FAILED,
                    "Failed to read file size", e);
        }
    }

    /**
     * Walks the bucket directory and lists its regular files, including temp
     * files a crashed upload left behind ({@code .upload-*.tmp}). Symbolic
     * links are neither followed nor listed.
     *
     * @since 0.2.4
     */
    @Override
    public Stream<StoredObject> listObjects(String bucket) {
        BucketNameValidator.validate(bucket);
        Path bucketDir = validatePath(baseDir.resolve(bucket), FileStorageException.LIST_FAILED);
        if (!Files.isDirectory(bucketDir, LinkOption.NOFOLLOW_LINKS)) {
            return Stream.empty();
        }
        Stream<Path> walk;
        try {
            walk = Files.walk(bucketDir);
        } catch (IOException e) {
            throw new FileStorageException(FileStorageException.LIST_FAILED,
                    "Failed to list bucket: " + bucket, e);
        }
        return walk
                .map(path -> toStoredObject(bucket, bucketDir, path))
                .filter(Objects::nonNull);
    }

    private @Nullable StoredObject toStoredObject(String bucket, Path bucketDir, Path path) {
        BasicFileAttributes attributes;
        try {
            attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException e) {
            // Deleted while listing.
            return null;
        }
        if (!attributes.isRegularFile()) {
            return null;
        }
        String objectKey = bucketDir.relativize(path).toString().replace(path.getFileSystem().getSeparator(), "/");
        try {
            return new StoredObject(new FileLocation(bucket, objectKey, storageType),
                    attributes.size(), attributes.lastModifiedTime().toInstant());
        } catch (IllegalArgumentException e) {
            // Not a key file-kit writes (e.g. a backslash in the name).
            return null;
        }
    }

    @Override
    public String resolveUri(FileMetadata metadata) {
        return resolveFilePath(metadata, FileStorageException.DOWNLOAD_FAILED).toUri().toString();
    }

    private Path resolveFilePath(FileMetadata metadata, String errorKey) {
        return validatePath(baseDir
                .resolve(metadata.location().bucket())
                .resolve(metadata.location().objectKey()), errorKey);
    }

    /**
     * Validates that the resolved path is within baseDir after normalization.
     *
     * @param errorKey message key of the operation (upload, download or delete failure)
     */
    private Path validatePath(Path path, String errorKey) {
        Path normalized = path.toAbsolutePath().normalize();
        if (!normalized.startsWith(baseDir)) {
            throw new FileStorageException(errorKey, "Path traversal detected");
        }
        return normalized;
    }

    /**
     * Validates that an existing file's real path (resolving symlinks) is within baseDir.
     *
     * @throws FileStorageException if the file does not exist or the resolved path escapes baseDir
     */
    private void validateExistingPath(Path path) {
        if (!Files.exists(path)) {
            throw new FileStorageException(FileStorageException.FILE_NOT_FOUND,
                    "File not found: " + path.getFileName());
        }
        try {
            Path realPath = path.toRealPath();
            if (!realPath.startsWith(baseDir.toRealPath())) {
                throw new FileStorageException(FileStorageException.DOWNLOAD_FAILED,
                        "Path traversal detected");
            }
        } catch (FileStorageException e) {
            throw e;
        } catch (IOException e) {
            throw new FileStorageException(FileStorageException.DOWNLOAD_FAILED,
                    "Failed to resolve file path", e);
        }
    }

    private void validateExistingParentPath(Path path) {
        try {
            Path realPath = path.toRealPath();
            if (!realPath.startsWith(baseDir.toRealPath())) {
                throw new FileStorageException(FileStorageException.UPLOAD_FAILED,
                        "Path traversal detected");
            }
        } catch (FileStorageException e) {
            throw e;
        } catch (IOException e) {
            throw new FileStorageException(FileStorageException.UPLOAD_FAILED,
                    "Failed to resolve upload path", e);
        }
    }

}
