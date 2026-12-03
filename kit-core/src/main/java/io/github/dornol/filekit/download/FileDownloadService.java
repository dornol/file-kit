package io.github.dornol.filekit.download;

import io.github.dornol.filekit.domain.DownloadResult;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.event.FileEventPublisher;
import io.github.dornol.filekit.io.ChecksumVerifyingInputStream;
import io.github.dornol.filekit.io.IoUtils;
import io.github.dornol.filekit.io.DecryptionHelper;
import io.github.dornol.filekit.spi.ChecksumCalculator;
import io.github.dornol.filekit.spi.FileEncryptor;
import io.github.dornol.filekit.spi.FileMetadataRepository;
import io.github.dornol.filekit.spi.NoOpFileEncryptor;
import io.github.dornol.filekit.storage.AbstractFileOperationService;
import io.github.dornol.filekit.storage.FileStorageException;
import io.github.dornol.filekit.storage.FileStorageResolver;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * Provides file download and URI resolution by file key.
 *
 * @see FileMetadataRepository
 */
public class FileDownloadService extends AbstractFileOperationService {

    private static final Logger log = LoggerFactory.getLogger(FileDownloadService.class);

    private final FileEncryptor fileEncryptor;
    private final FileEventPublisher eventPublisher;
    private final @Nullable ChecksumCalculator checksumCalculator;
    private final @Nullable Duration maxPresignedExpiration;
    private final @Nullable Path tempDirectory;

    /**
     * Creates a builder with the two required dependencies.
     *
     * @param metadataRepository repository for file metadata lookup
     * @param storageResolver    resolver to find storage backends
     * @return a new builder instance
     */
    public static Builder builder(FileMetadataRepository metadataRepository,
                                  FileStorageResolver storageResolver) {
        return new Builder(metadataRepository, storageResolver);
    }

    private FileDownloadService(Builder b) {
        super(b.metadataRepository, b.storageResolver);
        this.fileEncryptor = Objects.requireNonNull(b.fileEncryptor, "fileEncryptor");
        this.eventPublisher = Objects.requireNonNull(b.eventPublisher, "eventPublisher");
        this.checksumCalculator = b.checksumCalculator;
        this.maxPresignedExpiration = b.maxPresignedExpiration;
        this.tempDirectory = b.tempDirectory;
    }

    /** Builder for {@link FileDownloadService}. */
    public static final class Builder {

        private final FileMetadataRepository metadataRepository;
        private final FileStorageResolver storageResolver;
        private FileEncryptor fileEncryptor = new NoOpFileEncryptor();
        private FileEventPublisher eventPublisher = new FileEventPublisher(List.of());
        private @Nullable ChecksumCalculator checksumCalculator;
        private @Nullable Duration maxPresignedExpiration;
        private @Nullable Path tempDirectory;

        private Builder(FileMetadataRepository metadataRepository,
                        FileStorageResolver storageResolver) {
            this.metadataRepository = Objects.requireNonNull(metadataRepository, "metadataRepository");
            this.storageResolver = Objects.requireNonNull(storageResolver, "storageResolver");
        }

        /**
         * Sets the encryptor used to decrypt stored content (default: none).
         *
         * @param fileEncryptor encryptor for at-rest decryption
         * @return this builder
         */
        public Builder fileEncryptor(FileEncryptor fileEncryptor) {
            this.fileEncryptor = fileEncryptor;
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
         * Enables download integrity verification.
         *
         * <p>When set, {@link #download(String)} verifies the downloaded content's
         * checksum against the stored checksum. Throws {@link FileStorageException}
         * with {@link FileStorageException#CHECKSUM_MISMATCH} if they differ.</p>
         *
         * @param checksumCalculator the calculator to use for verification
         * @return this builder
         */
        public Builder checksumCalculator(ChecksumCalculator checksumCalculator) {
            this.checksumCalculator = checksumCalculator;
            return this;
        }

        /**
         * Sets the maximum allowed expiration for pre-signed URLs.
         *
         * <p>If a caller requests a longer expiration in
         * {@link FileDownloadService#generatePresignedUrl(String, Duration)},
         * a {@link FileStorageException} is thrown.</p>
         *
         * @param maxPresignedExpiration maximum expiration duration
         * @return this builder
         */
        public Builder maxPresignedExpiration(Duration maxPresignedExpiration) {
            if (maxPresignedExpiration.isNegative() || maxPresignedExpiration.isZero()) {
                throw new IllegalArgumentException("maxPresignedExpiration must be positive");
            }
            this.maxPresignedExpiration = maxPresignedExpiration;
            return this;
        }

        /**
         * Directory to create decryption temp files in (used only when a
         * custom {@link FileEncryptor} is configured). {@code null} (default)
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
         * @return a new {@link FileDownloadService}
         */
        public FileDownloadService build() {
            return new FileDownloadService(this);
        }
    }

    /**
     * Downloads a file by key.
     *
     * <p>If a {@link ChecksumCalculator} was configured via
     * {@link Builder#checksumCalculator(ChecksumCalculator)}, the returned
     * {@link InputStream} transparently verifies the checksum while being read.
     * Verification completes when the consumer reads to EOF; if the stored
     * checksum does not match the actual content, a
     * {@link FileStorageException} with
     * {@link FileStorageException#CHECKSUM_MISMATCH} is thrown from the
     * {@code read()} call that would otherwise return {@code -1}.
     *
     * <p>Closing the returned stream before EOF skips verification (a warning
     * is logged) — this accommodates partial reads such as preview or range
     * transfers. Callers that require strict end-to-end verification must
     * consume the stream to completion.</p>
     *
     * <p>Memory footprint is O(buffer), independent of file size.</p>
     *
     * @param fileKey key of the file
     * @return the metadata and content; the caller must close the content stream
     * @throws FileStorageException if the file or its storage is not found, or loading fails
     */
    public DownloadResult download(String fileKey) {
        Objects.requireNonNull(fileKey, "fileKey");
        return open(lookup(fileKey));
    }

    /** Looks up a file's metadata; used by {@link ZipDownloadService}. */
    FileMetadata lookup(String fileKey) {
        return metadataRepository.getByKey(fileKey);
    }

    /**
     * Opens the content of a file whose metadata is already known: loads,
     * decrypts and wraps it for checksum verification, then fires
     * {@code onDownloaded}. On failure fires {@code onDownloadFailed} and
     * rethrows.
     */
    DownloadResult open(FileMetadata metadata) {
        InputStream content = null;
        try {
            content = resolveStorage(metadata).load(metadata);
            if (fileEncryptor.isEnabled()) {
                content = decryptToStream(content);
            }

            if (checksumCalculator != null) {
                content = verifyChecksum(content, metadata);
            }
        } catch (RuntimeException e) {
            IoUtils.closeQuietly(content);
            eventPublisher.fireDownloadFailed(metadata, e);
            throw e;
        }
        log.info("File downloaded: key={}", metadata.key());
        eventPublisher.fireDownloaded(metadata);
        return new DownloadResult(metadata, content);
    }

    /** Notifies listeners that delivering a file failed; used by {@link ZipDownloadService}. */
    void fireDownloadFailed(FileMetadata metadata, Throwable cause) {
        eventPublisher.fireDownloadFailed(metadata, cause);
    }

    /**
     * Resolves the URI the file's storage backend reports for it.
     *
     * @param fileKey key of the file
     * @return the URI
     * @throws FileStorageException if the file or its storage is not found
     */
    public String resolveUri(String fileKey) {
        Objects.requireNonNull(fileKey, "fileKey");
        FileMetadata metadata = metadataRepository.getByKey(fileKey);
        return resolveStorage(metadata).resolveUri(metadata);
    }

    /**
     * Generates a pre-signed URL for direct file access.
     *
     * <p>If {@link Builder#maxPresignedExpiration(Duration)} was configured,
     * the requested expiration is validated against it.</p>
     *
     * @param fileKey    key of the file
     * @param expiration how long the URL stays valid; must be positive
     * @return the pre-signed URL
     * @throws FileStorageException with {@link FileStorageException#PRESIGNED_URL_FAILED}
     *         if {@code expiration} is not positive or exceeds the configured maximum
     */
    public String generatePresignedUrl(String fileKey, Duration expiration) {
        Objects.requireNonNull(fileKey, "fileKey");
        Objects.requireNonNull(expiration, "expiration");
        if (expiration.isNegative() || expiration.isZero()) {
            throw new FileStorageException(FileStorageException.PRESIGNED_URL_FAILED,
                    "Expiration must be positive: " + expiration);
        }
        if (maxPresignedExpiration != null && expiration.compareTo(maxPresignedExpiration) > 0) {
            throw new FileStorageException(FileStorageException.PRESIGNED_URL_FAILED,
                    "Requested expiration " + expiration + " exceeds maximum " + maxPresignedExpiration);
        }
        FileMetadata metadata = metadataRepository.getByKey(fileKey);
        return resolveStorage(metadata).generatePresignedUrl(metadata, expiration);
    }

    private InputStream verifyChecksum(InputStream content, FileMetadata metadata) {
        return new ChecksumVerifyingInputStream(
                content,
                checksumCalculator.newComputation(),
                metadata.checksum(),
                metadata.key()
        );
    }

    private InputStream decryptToStream(InputStream encryptedContent) {
        return DecryptionHelper.decryptToStream(encryptedContent, fileEncryptor, tempDirectory);
    }

}
