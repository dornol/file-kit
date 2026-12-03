package io.github.dornol.filekit.orphan;

import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.spi.FileMetadataRepository;
import io.github.dornol.filekit.storage.FileStorage;
import io.github.dornol.filekit.storage.FileStorageResolver;
import io.github.dornol.filekit.storage.StoredObject;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Finds stored objects that no file metadata refers to (orphans).
 *
 * <p>Orphans are expected: deletion removes metadata before the stored object
 * (a failed storage delete leaves the object behind), a crash between
 * storing an object and saving its metadata leaves it unreferenced, and so
 * does an application transaction that rolls back the metadata of a
 * completed upload. They cannot be downloaded, but they take space.</p>
 *
 * <p>The scanner lists a bucket with {@link FileStorage#listObjects(String)}
 * and looks each object up by the file key its object key carries (see
 * {@link Builder#keyExtractor(Function)}). An object is <b>referenced</b> when
 * metadata with that key exists and points at exactly this location.
 * Objects younger than the {@linkplain Builder#gracePeriod(Duration) grace
 * period} are skipped, since an upload or copy in progress stores its object
 * before saving metadata.</p>
 *
 * <p>Scanning never deletes. Whether and when to delete orphans is the
 * application's decision: review the report, then call
 * {@link #deleteIfOrphan(StoredObject)}, which checks the object again before
 * deleting it. Schedule scans yourself (for example with {@code @Scheduled})
 * and, with several application instances, make sure only one runs them.</p>
 *
 * <pre>{@code
 * OrphanScanner scanner = OrphanScanner.builder(metadataRepository, storageResolver)
 *         .gracePeriod(Duration.ofHours(24))
 *         .build();
 *
 * OrphanScanSummary summary = scanner.scan(StorageType.S3, "uploads", orphan -> {
 *     log.info("Orphan: {} ({} bytes)", orphan.location().objectKey(), orphan.size());
 *     scanner.deleteIfOrphan(orphan);   // only if you decided to delete
 * });
 * }</pre>
 *
 * <p><strong>Key layout:</strong> the default key extractor expects the
 * object keys file-kit's storages write ({@code [prefix/]<fileKey>.<ext>}).
 * If your storage lays keys out differently, set a matching
 * {@link Builder#keyExtractor(Function) key extractor}, or every object is
 * reported as an orphan.</p>
 *
 * @since 0.2.4
 */
public class OrphanScanner {

    private static final Logger log = LoggerFactory.getLogger(OrphanScanner.class);

    /** Default grace period: 24 hours. */
    public static final Duration DEFAULT_GRACE_PERIOD = Duration.ofHours(24);

    private final FileMetadataRepository metadataRepository;
    private final FileStorageResolver storageResolver;
    private final Duration gracePeriod;
    private final Function<String, @Nullable String> keyExtractor;
    private final Clock clock;

    private OrphanScanner(Builder b) {
        this.metadataRepository = b.metadataRepository;
        this.storageResolver = b.storageResolver;
        this.gracePeriod = b.gracePeriod;
        this.keyExtractor = b.keyExtractor;
        this.clock = b.clock;
    }

    /**
     * Creates a builder with the two required dependencies.
     *
     * @param metadataRepository repository to look up metadata by file key
     * @param storageResolver    resolver to find storage backends by type
     * @return a new builder
     */
    public static Builder builder(FileMetadataRepository metadataRepository,
                                  FileStorageResolver storageResolver) {
        return new Builder(metadataRepository, storageResolver);
    }

    /**
     * Builder for {@link OrphanScanner}.
     */
    public static final class Builder {
        private final FileMetadataRepository metadataRepository;
        private final FileStorageResolver storageResolver;
        private Duration gracePeriod = DEFAULT_GRACE_PERIOD;
        private Function<String, @Nullable String> keyExtractor = OrphanScanner::defaultKey;
        private Clock clock = Clock.systemUTC();

        private Builder(FileMetadataRepository metadataRepository, FileStorageResolver storageResolver) {
            this.metadataRepository = Objects.requireNonNull(metadataRepository, "metadataRepository");
            this.storageResolver = Objects.requireNonNull(storageResolver, "storageResolver");
        }

        /**
         * Sets how old an object must be before it can be reported as an
         * orphan. Keep it well above your longest upload, copy or transaction.
         * Default {@link #DEFAULT_GRACE_PERIOD} (24 hours).
         *
         * @param gracePeriod minimum object age; zero or positive
         * @return this builder
         * @throws IllegalArgumentException if negative
         */
        public Builder gracePeriod(Duration gracePeriod) {
            Objects.requireNonNull(gracePeriod, "gracePeriod");
            if (gracePeriod.isNegative()) {
                throw new IllegalArgumentException("gracePeriod must not be negative: " + gracePeriod);
            }
            this.gracePeriod = gracePeriod;
            return this;
        }

        /**
         * Sets how to read the file key from an object key. The function
         * returns {@code null} when the object key carries no file key; such
         * objects are orphans.
         *
         * <p>The default takes the last path segment and strips the extension
         * after its last dot: {@code 2026/01/02/<key>.png} and
         * {@code ab/cd/<key>.png} give {@code <key>}, matching
         * {@code LocalFileStorage}'s {@code ObjectKeyStrategy} layouts,
         * {@code InMemoryFileStorage} and the S3 example.</p>
         *
         * @param keyExtractor maps an object key to a file key, or null
         * @return this builder
         */
        public Builder keyExtractor(Function<String, @Nullable String> keyExtractor) {
            this.keyExtractor = Objects.requireNonNull(keyExtractor, "keyExtractor");
            return this;
        }

        /**
         * Sets the clock used to judge object age (for tests).
         *
         * @param clock the clock
         * @return this builder
         */
        public Builder clock(Clock clock) {
            this.clock = Objects.requireNonNull(clock, "clock");
            return this;
        }

        /**
         * Builds the scanner.
         *
         * @return a new scanner
         */
        public OrphanScanner build() {
            return new OrphanScanner(this);
        }
    }

    /**
     * Scans a bucket and reports each orphan to the consumer as it is found,
     * so buckets of any size can be scanned. Nothing is deleted.
     *
     * <p>The consumer may call {@link #deleteIfOrphan(StoredObject)}; deleting
     * other objects of the bucket while scanning depends on the storage's
     * listing and is best avoided.</p>
     *
     * @param storageType the storage backend to scan
     * @param bucket      the bucket to scan
     * @param onOrphan    receives each orphan
     * @return the counts of this scan
     * @throws UnsupportedOperationException if the storage cannot list objects
     * @throws io.github.dornol.filekit.storage.FileStorageException if listing fails
     */
    public OrphanScanSummary scan(Enum<?> storageType, String bucket, Consumer<StoredObject> onOrphan) {
        Objects.requireNonNull(storageType, "storageType");
        Objects.requireNonNull(bucket, "bucket");
        Objects.requireNonNull(onOrphan, "onOrphan");

        FileStorage storage = storageResolver.resolve(storageType);
        Instant cutoff = cutoff();
        long scanned = 0;
        long referenced = 0;
        long recent = 0;
        long orphans = 0;
        try (Stream<StoredObject> objects = storage.listObjects(bucket)) {
            Iterator<StoredObject> it = objects.iterator();
            while (it.hasNext()) {
                StoredObject object = it.next();
                scanned++;
                if (object.lastModified().isAfter(cutoff)) {
                    recent++;
                } else if (isReferenced(object.location())) {
                    referenced++;
                } else {
                    orphans++;
                    onOrphan.accept(object);
                }
            }
        }
        OrphanScanSummary summary = new OrphanScanSummary(scanned, referenced, recent, orphans);
        log.info("Orphan scan: storageType={}, bucket={}, scanned={}, referenced={}, recent={}, orphans={}",
                storageType, bucket, scanned, referenced, recent, orphans);
        return summary;
    }

    /**
     * Scans a bucket and returns up to {@code limit} orphans, stopping as soon
     * as that many are found. Nothing is deleted.
     *
     * @param storageType the storage backend to scan
     * @param bucket      the bucket to scan
     * @param limit       the most orphans to return; positive
     * @return the orphans found, at most {@code limit}
     * @throws IllegalArgumentException if limit is not positive
     * @throws UnsupportedOperationException if the storage cannot list objects
     * @throws io.github.dornol.filekit.storage.FileStorageException if listing fails
     */
    public List<StoredObject> findOrphans(Enum<?> storageType, String bucket, int limit) {
        Objects.requireNonNull(storageType, "storageType");
        Objects.requireNonNull(bucket, "bucket");
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive: " + limit);
        }
        FileStorage storage = storageResolver.resolve(storageType);
        Instant cutoff = cutoff();
        List<StoredObject> orphans = new ArrayList<>();
        try (Stream<StoredObject> objects = storage.listObjects(bucket)) {
            Iterator<StoredObject> it = objects.iterator();
            while (it.hasNext() && orphans.size() < limit) {
                StoredObject object = it.next();
                if (!object.lastModified().isAfter(cutoff) && !isReferenced(object.location())) {
                    orphans.add(object);
                }
            }
        }
        return orphans;
    }

    /**
     * Returns whether the object is an orphan now: older than the grace
     * period and not referred to by metadata (looked up again).
     *
     * @param object an object listed by {@link FileStorage#listObjects(String)}
     * @return true if it is an orphan
     */
    public boolean isOrphan(StoredObject object) {
        Objects.requireNonNull(object, "object");
        return !object.lastModified().isAfter(cutoff()) && !isReferenced(object.location());
    }

    /**
     * Deletes the object if it is still an orphan ({@link #isOrphan}), with
     * {@link FileStorage#deleteObject(FileLocation)}. The check is repeated
     * here because metadata may have been saved since the scan.
     *
     * @param object an object reported by a scan
     * @return true if the object was deleted, false if it is not an orphan
     * @throws io.github.dornol.filekit.storage.FileStorageException if deletion fails
     */
    public boolean deleteIfOrphan(StoredObject object) {
        if (!isOrphan(object)) {
            log.info("Not deleting {}/{}: no longer an orphan",
                    object.location().bucket(), object.location().objectKey());
            return false;
        }
        FileLocation location = object.location();
        storageResolver.resolve(location.storageType()).deleteObject(location);
        log.info("Orphan deleted: storageType={}, bucket={}, objectKey={}, size={}",
                location.storageType(), location.bucket(), location.objectKey(), object.size());
        return true;
    }

    /**
     * Returns the grace period: objects younger than this are never orphans.
     *
     * @return the grace period
     */
    public Duration gracePeriod() {
        return gracePeriod;
    }

    private Instant cutoff() {
        return clock.instant().minus(gracePeriod);
    }

    private boolean isReferenced(FileLocation location) {
        String key = keyExtractor.apply(location.objectKey());
        if (key == null || key.isBlank()) {
            return false;
        }
        FileMetadata metadata = metadataRepository.findByKey(key);
        return metadata != null && metadata.location().equals(location);
    }

    /** {@code [prefix/]<key>.<ext>} gives {@code <key>}. */
    static @Nullable String defaultKey(String objectKey) {
        String name = objectKey.substring(objectKey.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        String key = dot > 0 ? name.substring(0, dot) : name;
        return key.isEmpty() ? null : key;
    }
}
