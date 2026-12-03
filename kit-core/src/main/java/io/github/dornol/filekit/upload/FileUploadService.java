package io.github.dornol.filekit.upload;

import io.github.dornol.filekit.domain.FileFormat;
import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.domain.FileSource;
import io.github.dornol.filekit.event.FileEventPublisher;
import io.github.dornol.filekit.io.MagicByteBuffer;
import io.github.dornol.filekit.io.TempFileBuffer;
import io.github.dornol.filekit.quota.QuotaChecker;
import io.github.dornol.filekit.scan.ScanResult;
import io.github.dornol.filekit.scan.VirusScanner;
import io.github.dornol.filekit.spi.ChecksumCalculator;
import io.github.dornol.filekit.spi.ChecksumComputation;
import io.github.dornol.filekit.spi.FileEncryptor;
import io.github.dornol.filekit.spi.FileFormatExtractor;
import io.github.dornol.filekit.spi.FileMetadataRepository;
import io.github.dornol.filekit.spi.NoOpFileEncryptor;
import io.github.dornol.filekit.storage.FileStorage;
import io.github.dornol.filekit.storage.FileStorageException;
import io.github.dornol.filekit.storage.FileStorageResolver;
import io.github.dornol.filekit.storage.FileUploadCommand;
import io.github.dornol.filekit.validator.FilenameValidator;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Orchestrates the file upload flow: format detection, optional checksum
 * deduplication, storage delegation, and metadata persistence.
 *
 * <p>File content is buffered to a temporary file on disk so that arbitrarily
 * large uploads can be processed without loading the entire content into memory.</p>
 *
 * <p><strong>Deduplication is disabled by default</strong> (since 0.2.4). Every
 * upload then gets its own key, metadata record and stored object, so deleting
 * one upload never affects another. Enable it with
 * {@link Builder#deduplication(boolean)} only if all uploads may share content;
 * see that method for the consequences.</p>
 *
 * <p><strong>Thread safety / TOCTOU note (deduplication enabled):</strong> the
 * checksum lookup and metadata save ({@code findByChecksum → save}) are not
 * atomic, so concurrent uploads of the same content may both be stored. A
 * unique constraint on the checksum column prevents this; when the save then
 * fails, the service re-reads the existing entry and returns it. Do not add
 * that constraint while deduplication is disabled: identical uploads would be
 * rejected.</p>
 *
 * @see FileStorage
 * @see FileMetadataRepository
 */
public class FileUploadService {

    private static final Logger log = LoggerFactory.getLogger(FileUploadService.class);

    static final String TEMP_UPLOAD_PREFIX = "file-kit-upload-";
    static final String TEMP_ENCRYPTED_PREFIX = "file-kit-encrypted-";

    private final ChecksumCalculator checksumCalculator;
    private final FileMetadataRepository metadataRepository;
    private final FileFormatExtractor formatExtractor;
    private final FileStorageResolver storageResolver;
    private final long maxUploadSize;
    private final @Nullable VirusScanner virusScanner;
    private final FileEncryptor fileEncryptor;
    private final @Nullable QuotaChecker quotaChecker;
    private final FileEventPublisher eventPublisher;
    private final int formatHeaderBufferSize;
    private final @Nullable Path tempDirectory;
    private final boolean deduplication;

    /**
     * Creates a builder with the four required dependencies.
     *
     * @param checksumCalculator calculator for file checksums
     * @param metadataRepository repository for file metadata persistence
     * @param formatExtractor    extractor for detecting file format
     * @param storageResolver    resolver for mapping storage type to storage backend
     * @return a new builder instance
     */
    public static Builder builder(ChecksumCalculator checksumCalculator,
                                  FileMetadataRepository metadataRepository,
                                  FileFormatExtractor formatExtractor,
                                  FileStorageResolver storageResolver) {
        return new Builder(checksumCalculator, metadataRepository, formatExtractor, storageResolver);
    }

    private FileUploadService(Builder b) {
        this.checksumCalculator = Objects.requireNonNull(b.checksumCalculator, "checksumCalculator");
        this.metadataRepository = Objects.requireNonNull(b.metadataRepository, "metadataRepository");
        this.formatExtractor = Objects.requireNonNull(b.formatExtractor, "formatExtractor");
        this.storageResolver = Objects.requireNonNull(b.storageResolver, "storageResolver");
        this.maxUploadSize = b.maxUploadSize;
        this.virusScanner = b.virusScanner;
        this.fileEncryptor = Objects.requireNonNull(b.fileEncryptor, "fileEncryptor");
        this.quotaChecker = b.quotaChecker;
        this.eventPublisher = Objects.requireNonNull(b.eventPublisher, "eventPublisher");
        this.formatHeaderBufferSize = b.formatHeaderBufferSize;
        this.tempDirectory = b.tempDirectory;
        this.deduplication = b.deduplication;
    }

    /** Builder for {@link FileUploadService}. */
    public static final class Builder {

        private final ChecksumCalculator checksumCalculator;
        private final FileMetadataRepository metadataRepository;
        private final FileFormatExtractor formatExtractor;
        private final FileStorageResolver storageResolver;

        private long maxUploadSize;
        private @Nullable VirusScanner virusScanner;
        private FileEncryptor fileEncryptor = new NoOpFileEncryptor();
        private @Nullable QuotaChecker quotaChecker;
        private FileEventPublisher eventPublisher = new FileEventPublisher(List.of());
        private int formatHeaderBufferSize = MagicByteBuffer.DEFAULT_SIZE;
        private @Nullable Path tempDirectory;
        private boolean deduplication = false;

        private Builder(ChecksumCalculator checksumCalculator,
                        FileMetadataRepository metadataRepository,
                        FileFormatExtractor formatExtractor,
                        FileStorageResolver storageResolver) {
            this.checksumCalculator = checksumCalculator;
            this.metadataRepository = metadataRepository;
            this.formatExtractor = formatExtractor;
            this.storageResolver = storageResolver;
        }

        /**
         * Sets the size limit.
         *
         * @param maxUploadSize maximum file size in bytes (0 = unlimited)
         * @return this builder
         */
        public Builder maxUploadSize(long maxUploadSize) {
            if (maxUploadSize < 0) {
                throw new IllegalArgumentException("maxUploadSize must not be negative: " + maxUploadSize);
            }
            this.maxUploadSize = maxUploadSize;
            return this;
        }

        /**
         * Sets the virus scanner (default: none).
         *
         * @param virusScanner optional virus scanner; files are scanned before upload
         * @return this builder
         */
        public Builder virusScanner(@Nullable VirusScanner virusScanner) {
            this.virusScanner = virusScanner;
            return this;
        }

        /**
         * Sets the encryptor for stored content (default: none).
         *
         * @param fileEncryptor encryptor for at-rest encryption
         * @return this builder
         */
        public Builder fileEncryptor(FileEncryptor fileEncryptor) {
            this.fileEncryptor = fileEncryptor;
            return this;
        }

        /**
         * Sets the quota checker (default: none).
         *
         * @param quotaChecker optional quota checker; quota is verified before upload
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
         * Sets the size of the header buffer used for format detection during ingest.
         * A larger buffer improves detection for formats that require a longer
         * magic-byte prefix (e.g. some XML wrappers) at the cost of per-upload
         * memory. Default: {@link MagicByteBuffer#DEFAULT_SIZE} (16 KiB).
         *
         * @param bytes buffer size in bytes
         * @return this builder
         * @throws IllegalArgumentException if {@code bytes < MagicByteBuffer.MIN_SIZE}
         * @since 0.1.12
         */
        public Builder formatHeaderBufferSize(int bytes) {
            if (bytes < MagicByteBuffer.MIN_SIZE) {
                throw new IllegalArgumentException(
                        "formatHeaderBufferSize must be at least "
                                + MagicByteBuffer.MIN_SIZE + ", got " + bytes);
            }
            this.formatHeaderBufferSize = bytes;
            return this;
        }

        /**
         * Directory to create ingest/encrypted temp files in. {@code null}
         * (default) uses the system temp directory. The directory must exist;
         * a missing directory raises {@link java.nio.file.NoSuchFileException}
         * at upload time.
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
         * Enables checksum-based deduplication (default: {@code false}).
         *
         * <p>When enabled, an upload whose content checksum matches an existing
         * record returns <b>that existing metadata</b> instead of storing a new
         * copy. Consequences you must accept:</p>
         * <ul>
         *   <li><b>Shared key:</b> all uploaders of the same content get the
         *       same key. {@link io.github.dornol.filekit.delete.FileDeleteService#delete(String)}
         *       by any of them removes the file for everyone.</li>
         *   <li><b>Information disclosure:</b> the returned metadata carries the
         *       first uploader's original filename, bucket and storage type, and
         *       reveals that this content was uploaded before. Do not enable it
         *       across users or tenants that must not see each other's files.</li>
         *   <li>The requested storage type and bucket are ignored for duplicates;
         *       the callback and {@code onUploaded} event do not run for them.</li>
         *   <li>{@link io.github.dornol.filekit.transfer.FileTransferService#copy}
         *       creates a second record with the same checksum; a unique checksum
         *       constraint makes copy/move fail.</li>
         * </ul>
         *
         * @param deduplication {@code true} to reuse existing files with the same checksum
         * @return this builder
         * @since 0.2.4
         */
        public Builder deduplication(boolean deduplication) {
            this.deduplication = deduplication;
            return this;
        }

        /**
         * Builds the service.
         *
         * @return a new {@link FileUploadService}
         */
        public FileUploadService build() {
            return new FileUploadService(this);
        }
    }

    /**
     * Uploads a file: format detection, storage, metadata save.
     *
     * <p><strong>Deduplication</strong> (only if enabled via
     * {@link Builder#deduplication(boolean)}): if a file with the same checksum
     * already exists, the existing metadata is returned immediately without
     * storing a new copy. In this case, the {@code callback} (if provided) is
     * <em>not</em> executed, no upload event is fired, and the
     * {@code storageType}/{@code bucket} parameters are ignored (the original
     * file's location is preserved).</p>
     *
     * @param fileSource  the file to upload
     * @param storageType storage backend to use
     * @param bucket      target bucket
     * @return the saved metadata, or the existing metadata for a deduplicated upload
     * @throws IOException if reading the source or a temp file fails
     */
    public FileMetadata upload(FileSource fileSource, Enum<?> storageType, String bucket) throws IOException {
        return doUpload(fileSource, storageType, bucket, null);
    }

    /**
     * Uploads a file and runs a callback before persisting metadata.
     *
     * <p>If the callback throws, the uploaded file is deleted from storage
     * and the exception is wrapped in a
     * {@link FileStorageException#CALLBACK_FAILED}. If metadata persistence
     * fails, the uploaded file is also deleted from storage and the
     * repository's exception is re-thrown as-is.</p>
     *
     * <p><strong>Failure handling:</strong> On either callback failure or
     * metadata persistence failure, {@link io.github.dornol.filekit.spi.FileEventListener#onUploadFailed}
     * fires after storage cleanup. For external bookkeeping (quota counters,
     * audit logs, metrics) the recommended pattern is to subscribe to that
     * event rather than catching {@link FileStorageException#CALLBACK_FAILED}
     * around the upload call — a single listener path handles both failure
     * modes. The {@code metadata} delivered to the listener is the in-memory
     * instance and has <em>not</em> been persisted; its key will not be
     * retrievable via {@link io.github.dornol.filekit.spi.FileMetadataRepository#getByKey}.</p>
     *
     * <p>If the {@link io.github.dornol.filekit.quota.QuotaChecker} was configured
     * with a counter-based
     * {@link io.github.dornol.filekit.spi.QuotaUsageProvider} (one that tracks
     * usage independently rather than deriving from storage/metadata),
     * decrement the counter inside {@code onUploadFailed}.</p>
     *
     * @param fileSource  the file to upload
     * @param storageType storage backend to use
     * @param bucket      target bucket
     * @param callback    business logic to run after upload, before metadata save
     * @return the saved metadata, or the existing metadata for a deduplicated upload
     * @throws IOException if reading the source or a temp file fails
     */
    public FileMetadata upload(FileSource fileSource, Enum<?> storageType, String bucket,
                               UploadCallback callback) throws IOException {
        return doUpload(fileSource, storageType, bucket, callback);
    }

    /**
     * Uploads multiple files using a best-effort strategy.
     *
     * <p>Attempts to upload every file and collects results. Does not stop on first failure.</p>
     *
     * @param fileSources collection of files to upload
     * @param storageType storage backend to use
     * @param bucket      target bucket
     * @return result indicating which uploads succeeded and which failed
     */
    public BatchUploadResult uploadAll(Collection<? extends FileSource> fileSources,
                                       Enum<?> storageType, String bucket) {
        Objects.requireNonNull(fileSources, "fileSources");
        Objects.requireNonNull(storageType, "storageType");
        Objects.requireNonNull(bucket, "bucket");

        List<FileMetadata> succeeded = new ArrayList<>();
        Map<String, String> failed = new LinkedHashMap<>();

        for (FileSource fileSource : fileSources) {
            String name = fileSource.getOriginalFilename() != null
                    ? fileSource.getOriginalFilename() : "(unnamed)";
            try {
                FileMetadata meta = upload(fileSource, storageType, bucket);
                succeeded.add(meta);
            } catch (Exception e) {
                log.warn("Failed to upload file: name={}", name, e);
                failed.put(name, e.getMessage());
            }
        }

        log.info("Batch upload completed: {} succeeded, {} failed out of {} requested",
                succeeded.size(), failed.size(), fileSources.size());
        return new BatchUploadResult(succeeded, failed);
    }

    private FileMetadata doUpload(FileSource fileSource, Enum<?> storageType, String bucket,
                                  @Nullable UploadCallback callback) throws IOException {
        Objects.requireNonNull(fileSource, "fileSource");
        Objects.requireNonNull(storageType, "storageType");
        Objects.requireNonNull(bucket, "bucket");

        validateFileSize(fileSource);
        validateFilename(fileSource.getOriginalFilename());

        try (TempFileBuffer tempFile = TempFileBuffer.create(tempDirectory, TEMP_UPLOAD_PREFIX)) {
            MagicByteBuffer header = new MagicByteBuffer(formatHeaderBufferSize);
            ChecksumComputation computation = checksumCalculator.newComputation();
            long bytesWritten = teeIngest(fileSource, tempFile.path(), computation, header, maxUploadSize);
            String checksum = computation.finish();

            // Virus scan runs on every upload (including would-be duplicates) to
            // defend against signature-DB updates since a prior ingest.
            scanForVirus(tempFile.path());

            if (deduplication) {
                FileMetadata existing = metadataRepository.findByChecksum(checksum);
                if (existing != null) {
                    log.info("Duplicate file detected (checksum={}), returning existing metadata: {}",
                            checksum, existing.key());
                    return existing;
                }
            }

            FileFormat format = formatExtractor.extract(header.asInputStream());

            String key = UUID.randomUUID().toString();
            String name = fileSource.getOriginalFilename() != null
                    ? fileSource.getOriginalFilename()
                    : key + "." + format.extension();

            try (TempFileBuffer encryptedFile = TempFileBuffer.create(tempDirectory, TEMP_ENCRYPTED_PREFIX)) {
                encryptFile(tempFile.path(), encryptedFile.path());
                long encryptedSize = Files.size(encryptedFile.path());

                // Quota check uses the encrypted size (actual storage consumption)
                if (quotaChecker != null) {
                    quotaChecker.check(storageType, bucket, encryptedSize);
                }

                FileStorage storage = storageResolver.resolve(storageType);
                FileLocation location;
                try (InputStream is = Files.newInputStream(encryptedFile.path())) {
                    location = storage.upload(new FileUploadCommand(
                            key, fileSource.getOriginalFilename(), is, encryptedSize,
                            format.mimeType(), format.extension(), bucket));
                }

                FileMetadata metadata = new FileMetadata(key, name, bytesWritten, checksum, format, location);

                try {
                    executeCallback(callback, metadata, storage);
                } catch (FileStorageException cbFailure) {
                    // executeCallback already attempted storage.delete (see its impl).
                    eventPublisher.fireUploadFailed(metadata, cbFailure);
                    throw cbFailure;
                }

                FileMetadata saved;
                try {
                    saved = metadataRepository.save(metadata);
                } catch (RuntimeException saveFailure) {
                    // With deduplication, a unique checksum constraint may mean another
                    // concurrent upload committed the same content between
                    // findByChecksum and save. Reuse that metadata after deleting our
                    // object. Without deduplication, identical content is never reused.
                    FileMetadata concurrent = deduplication
                            ? findConcurrentDuplicate(checksum, saveFailure)
                            : null;
                    if (concurrent != null) {
                        cleanupStorageBestEffort(storage, metadata, saveFailure);
                        log.info("Concurrent duplicate upload detected (checksum={}), "
                                        + "returning existing metadata: {}",
                                checksum, concurrent.key());
                        return concurrent;
                    }
                    cleanupStorageBestEffort(storage, metadata, saveFailure);
                    eventPublisher.fireUploadFailed(metadata, saveFailure);
                    throw saveFailure;
                }

                log.info("File uploaded: key={}, size={}, bucket={}, storageType={}",
                        saved.key(), saved.size(), bucket, storageType);
                eventPublisher.fireUploaded(saved);
                return saved;
            }
        }
    }

    /**
     * Looks up the record a concurrent upload may have saved. If the lookup
     * fails too (the repository is down, say), the save failure stands, with
     * the lookup failure attached, so the caller still cleans up storage.
     */
    private @Nullable FileMetadata findConcurrentDuplicate(String checksum, RuntimeException saveFailure) {
        try {
            return metadataRepository.findByChecksum(checksum);
        } catch (RuntimeException lookupFailure) {
            saveFailure.addSuppressed(lookupFailure);
            return null;
        }
    }

    /**
     * Copies the source stream to {@code tempFile} while simultaneously updating
     * the incremental checksum computation and capturing the leading bytes into
     * {@code header} for later format detection.
     *
     * @return total bytes written
     */
    private static long teeIngest(FileSource fileSource, Path tempFile,
                                  ChecksumComputation computation,
                                  MagicByteBuffer header,
                                  long maxUploadSize) throws IOException {
        byte[] buf = new byte[8192];
        long total = 0;
        try (InputStream is = fileSource.getInputStream();
             OutputStream out = Files.newOutputStream(tempFile)) {
            int n;
            while ((n = is.read(buf)) != -1) {
                if (maxUploadSize > 0 && total > maxUploadSize - n) {
                    throw new FileStorageException(FileStorageException.FILE_TOO_LARGE,
                            "File size exceeds maximum allowed size " + maxUploadSize);
                }
                out.write(buf, 0, n);
                computation.update(buf, 0, n);
                header.observe(buf, 0, n);
                total += n;
            }
        }
        return total;
    }

    private void validateFileSize(FileSource fileSource) {
        if (maxUploadSize > 0 && fileSource.getSize() > maxUploadSize) {
            throw new FileStorageException(FileStorageException.FILE_TOO_LARGE,
                    "File size " + fileSource.getSize() + " exceeds maximum allowed size " + maxUploadSize);
        }
    }

    private static void validateFilename(@Nullable String filename) {
        if (filename == null) {
            return;
        }
        if (!FilenameValidator.isSafe(filename)) {
            throw new FileStorageException(FileStorageException.INVALID_FILENAME,
                    "Filename is blank, too long, or contains illegal characters");
        }
    }

    private void scanForVirus(Path tempFile) throws IOException {
        if (virusScanner == null) {
            return;
        }
        ScanResult result;
        try (InputStream is = Files.newInputStream(tempFile)) {
            result = virusScanner.scan(is);
        }
        switch (result.status()) {
            case CLEAN -> log.debug("Virus scan passed");
            case INFECTED -> {
                log.warn("Virus detected: {}", result.message());
                throw new FileStorageException(FileStorageException.VIRUS_DETECTED,
                        "Virus detected: " + result.message());
            }
            case ERROR -> {
                log.error("Virus scan error: {}", result.message());
                throw new FileStorageException(FileStorageException.VIRUS_SCAN_ERROR,
                        "Virus scan error: " + result.message());
            }
        }
    }

    private void encryptFile(Path plainFile, Path encryptedFile) {
        try (InputStream in = Files.newInputStream(plainFile);
             OutputStream out = Files.newOutputStream(encryptedFile)) {
            fileEncryptor.encrypt(in, out);
        } catch (IOException e) {
            throw new FileStorageException(FileStorageException.ENCRYPTION_FAILED,
                    "Failed to encrypt file content", e);
        }
    }

    private static void executeCallback(@Nullable UploadCallback callback,
                                        FileMetadata metadata, FileStorage storage) {
        if (callback == null) {
            return;
        }
        try {
            callback.onUploaded(metadata);
        } catch (Exception e) {
            FileStorageException wrapped = new FileStorageException(FileStorageException.CALLBACK_FAILED,
                    "Upload callback failed, file has been deleted: " + metadata.key(), e);
            cleanupStorageBestEffort(storage, metadata, wrapped);
            throw wrapped;
        }
    }

    private static void cleanupStorageBestEffort(FileStorage storage,
                                                 FileMetadata metadata,
                                                 Throwable primary) {
        try {
            storage.delete(metadata);
        } catch (RuntimeException cleanupEx) {
            log.warn("Storage cleanup failed after upload failure for key={}: {}",
                    metadata.key(), cleanupEx.getMessage());
            primary.addSuppressed(cleanupEx);
        }
    }

}
