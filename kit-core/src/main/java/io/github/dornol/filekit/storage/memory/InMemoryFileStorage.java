package io.github.dornol.filekit.storage.memory;

import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.storage.FileStorage;
import io.github.dornol.filekit.storage.FileStorageException;
import io.github.dornol.filekit.storage.FileUploadCommand;
import io.github.dornol.filekit.storage.StoredObject;
import io.github.dornol.filekit.validator.BucketNameValidator;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory {@link FileStorage} implementation for testing and prototyping.
 *
 * <p><strong>Warning:</strong> This implementation is NOT suitable for production use.
 * All data is lost when the JVM shuts down, and there is no size limit on stored files,
 * which can lead to {@link OutOfMemoryError} under heavy load.</p>
 *
 * <p>Stores file content in a {@link ConcurrentHashMap}.</p>
 *
 * <pre>{@code
 * // In tests
 * FileStorage storage = new InMemoryFileStorage(StorageType.LOCAL);
 *
 * // Or as a Spring bean for prototyping
 * @Bean
 * public FileStorage fileStorage() {
 *     return new InMemoryFileStorage(StorageType.LOCAL);
 * }
 * }</pre>
 */
public class InMemoryFileStorage implements FileStorage {

    private final Enum<?> storageType;
    private final Clock clock;
    private final Map<String, Entry> store = new ConcurrentHashMap<>();

    private record Entry(String bucket, String objectKey, byte[] data, Instant lastModified) {
    }

    /**
     * Creates an empty in-memory storage.
     *
     * @param storageType enum constant identifying this storage backend
     */
    public InMemoryFileStorage(Enum<?> storageType) {
        this(storageType, Clock.systemUTC());
    }

    /**
     * Creates an empty in-memory storage whose objects get their
     * {@link StoredObject#lastModified() last-modified time} from the given
     * clock (for testing time-dependent code such as {@code OrphanScanner}).
     *
     * @param storageType enum constant identifying this storage backend
     * @param clock       clock for last-modified times
     * @since 0.2.4
     */
    public InMemoryFileStorage(Enum<?> storageType, Clock clock) {
        this.storageType = storageType;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public Enum<?> getStorageType() {
        return storageType;
    }

    @Override
    public FileLocation upload(FileUploadCommand command) {
        String objectKey = command.key() + "." + command.extension();
        try {
            store.put(buildStoreKey(command.bucket(), objectKey), new Entry(command.bucket(), objectKey,
                    command.content().readAllBytes(), clock.instant()));
        } catch (IOException e) {
            throw new FileStorageException(FileStorageException.UPLOAD_FAILED,
                    "Failed to read upload content", e);
        }
        return new FileLocation(command.bucket(), objectKey, storageType);
    }

    @Override
    public void delete(FileMetadata metadata) {
        store.remove(buildStoreKey(metadata));
    }

    @Override
    public InputStream load(FileMetadata metadata) {
        return new ByteArrayInputStream(stored(metadata));
    }

    /**
     * Copies the stored bytes to the target key and bucket.
     *
     * @since 0.2.4
     */
    @Override
    public FileLocation copy(FileMetadata source, String targetKey, String targetBucket) {
        byte[] data = stored(source);
        return upload(new FileUploadCommand(targetKey, source.name(), new ByteArrayInputStream(data),
                data.length, source.format().mimeType(), source.format().extension(), targetBucket));
    }

    /**
     * Returns the number of stored bytes.
     *
     * @since 0.2.4
     */
    @Override
    public long storedSize(FileMetadata metadata) {
        return stored(metadata).length;
    }

    private byte[] stored(FileMetadata metadata) {
        String storeKey = buildStoreKey(metadata);
        Entry entry = store.get(storeKey);
        if (entry == null) {
            // Same key as LocalFileStorage for a missing object
            throw new FileStorageException(FileStorageException.FILE_NOT_FOUND,
                    "File not found in memory store: " + storeKey);
        }
        return entry.data();
    }

    /**
     * Lists the objects stored under the bucket.
     *
     * @since 0.2.4
     */
    @Override
    public Stream<StoredObject> listObjects(String bucket) {
        BucketNameValidator.validate(bucket);
        List<StoredObject> objects = new ArrayList<>();
        for (Entry entry : store.values()) {
            if (entry.bucket().equals(bucket)) {
                objects.add(new StoredObject(new FileLocation(entry.bucket(), entry.objectKey(), storageType),
                        entry.data().length, entry.lastModified()));
            }
        }
        return objects.stream();
    }

    @Override
    public String resolveUri(FileMetadata metadata) {
        return "memory://" + metadata.location().bucket() + "/" + metadata.location().objectKey();
    }

    /**
     * Returns the number of files currently stored.
     *
     * @return the stored file count
     */
    public int size() {
        return store.size();
    }

    /**
     * Removes all stored files.
     */
    public void clear() {
        store.clear();
    }

    private static String buildStoreKey(FileMetadata metadata) {
        return buildStoreKey(metadata.location().bucket(), metadata.location().objectKey());
    }

    private static String buildStoreKey(String bucket, String objectKey) {
        return bucket + "/" + objectKey;
    }

}
