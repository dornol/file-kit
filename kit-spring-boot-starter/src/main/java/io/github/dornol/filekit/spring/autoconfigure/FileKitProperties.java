package io.github.dornol.filekit.spring.autoconfigure;

import io.github.dornol.filekit.image.ImageIOLimits;
import io.github.dornol.filekit.orphan.OrphanScanner;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;
import java.time.Duration;

/**
 * Configuration properties for file-kit.
 *
 * <p>Example {@code application.yml}:</p>
 * <pre>{@code
 * file-kit:
 *   max-upload-size: 10485760     # 10MB, 0 = unlimited
 *   verify-checksum-on-download: false  # verify integrity on download
 *   max-presigned-expiration: 1h  # maximum pre-signed URL lifetime
 *   image-max-pixels: 100000000   # decode limit for image operations (width x height)
 * }</pre>
 */
@ConfigurationProperties(prefix = "file-kit")
public class FileKitProperties {

    /** Creates properties with the defaults; bound by Spring. */
    public FileKitProperties() {
    }

    /**
     * Maximum upload file size in bytes. {@code 0} means unlimited.
     */
    private long maxUploadSize = 0;

    /**
     * Whether to verify file checksum on download.
     * When enabled, downloaded content is checked against the stored checksum.
     */
    private boolean verifyChecksumOnDownload = false;

    /**
     * Maximum allowed expiration duration for pre-signed URLs.
     * {@code null} means no limit.
     */
    private @Nullable Duration maxPresignedExpiration;

    /** Whether the metrics bucket tag is enabled; disabled by default to avoid high cardinality. */
    private boolean metricsIncludeBucket = false;

    /** Whether startup must fail unless a real encryptor bean is supplied. */
    private boolean encryptionRequired = false;

    /**
     * Maximum pixel count (width x height) the image operations will decode.
     * Larger images are rejected from their header before decoding.
     */
    private long imageMaxPixels = ImageIOLimits.DEFAULT_MAX_PIXELS;

    /**
     * Whether uploads with the same content checksum reuse the existing file
     * and metadata. Disabled by default: with it enabled, uploaders of the same
     * content share one key (deleting it removes the file for all of them) and
     * receive the first uploader's filename and bucket. See
     * {@code FileUploadService.Builder#deduplication(boolean)}.
     */
    private boolean deduplicationEnabled = false;

    /**
     * Directory for temporary files (upload buffering, encryption, decryption,
     * copy/move, WebFlux parts). Unset uses the system temp directory. Use a
     * bounded, private filesystem in production. Must exist and be writable.
     */
    private @Nullable Path tempDirectory;

    /**
     * Minimum age of a stored object before {@code OrphanScanner} may report
     * it as an orphan. Keep it well above the longest upload, copy or
     * transaction. Default 24 hours.
     */
    private Duration orphanGracePeriod = OrphanScanner.DEFAULT_GRACE_PERIOD;

    /**
     * Returns the upload size limit.
     *
     * @return bytes; 0 means unlimited
     */
    public long getMaxUploadSize() {
        return maxUploadSize;
    }

    /**
     * Sets the upload size limit.
     *
     * @param maxUploadSize bytes; 0 means unlimited
     * @throws IllegalArgumentException if negative
     */
    public void setMaxUploadSize(long maxUploadSize) {
        if (maxUploadSize < 0) {
            throw new IllegalArgumentException("maxUploadSize must not be negative: " + maxUploadSize);
        }
        this.maxUploadSize = maxUploadSize;
    }

    /**
     * Returns whether downloads verify the stored checksum.
     *
     * @return {@code true} if enabled
     */
    public boolean isVerifyChecksumOnDownload() {
        return verifyChecksumOnDownload;
    }

    /**
     * Sets whether downloads verify the stored checksum.
     *
     * @param verifyChecksumOnDownload {@code true} to verify
     */
    public void setVerifyChecksumOnDownload(boolean verifyChecksumOnDownload) {
        this.verifyChecksumOnDownload = verifyChecksumOnDownload;
    }

    /**
     * Returns the orphan scan grace period.
     *
     * @return minimum object age before it can be an orphan
     * @since 0.2.4
     */
    public Duration getOrphanGracePeriod() {
        return orphanGracePeriod;
    }

    /**
     * Sets the orphan scan grace period.
     *
     * @param orphanGracePeriod minimum object age; zero or positive
     * @throws IllegalArgumentException if null or negative
     * @since 0.2.4
     */
    public void setOrphanGracePeriod(Duration orphanGracePeriod) {
        if (orphanGracePeriod == null || orphanGracePeriod.isNegative()) {
            throw new IllegalArgumentException("orphanGracePeriod must not be null or negative");
        }
        this.orphanGracePeriod = orphanGracePeriod;
    }

    /**
     * Returns the longest allowed pre-signed URL lifetime.
     *
     * @return the limit, or {@code null} for none
     */
    public @Nullable Duration getMaxPresignedExpiration() {
        return maxPresignedExpiration;
    }

    /**
     * Sets the longest allowed pre-signed URL lifetime.
     *
     * @param maxPresignedExpiration the limit, or {@code null} for none
     * @throws IllegalArgumentException if zero or negative
     */
    public void setMaxPresignedExpiration(@Nullable Duration maxPresignedExpiration) {
        if (maxPresignedExpiration != null
                && (maxPresignedExpiration.isZero() || maxPresignedExpiration.isNegative())) {
            throw new IllegalArgumentException("maxPresignedExpiration must be positive");
        }
        this.maxPresignedExpiration = maxPresignedExpiration;
    }

    /**
     * Returns whether metrics are tagged with the bucket.
     *
     * @return {@code true} if enabled
     */
    public boolean isMetricsIncludeBucket() { return metricsIncludeBucket; }

    /**
     * Sets whether metrics are tagged with the bucket.
     *
     * @param metricsIncludeBucket {@code true} to tag (adds cardinality)
     */
    public void setMetricsIncludeBucket(boolean metricsIncludeBucket) {
        this.metricsIncludeBucket = metricsIncludeBucket;
    }

    /**
     * Returns the largest image, in pixels, that image operations decode.
     *
     * @return width times height
     */
    public long getImageMaxPixels() {
        return imageMaxPixels;
    }

    /**
     * Sets the largest image, in pixels, that image operations decode.
     *
     * @param imageMaxPixels width times height; must be positive
     * @throws IllegalArgumentException if not positive
     */
    public void setImageMaxPixels(long imageMaxPixels) {
        this.imageMaxPixels = ImageIOLimits.requirePositive(imageMaxPixels);
    }

    /**
     * Returns the temp file directory.
     *
     * @return the directory, or {@code null} for the system temp directory
     */
    public @Nullable Path getTempDirectory() { return tempDirectory; }

    /**
     * Sets the temp file directory; it must exist and be writable.
     *
     * @param tempDirectory the directory, or {@code null} for the system temp directory
     */
    public void setTempDirectory(@Nullable Path tempDirectory) {
        this.tempDirectory = tempDirectory;
    }

    /**
     * Returns whether checksum deduplication is enabled.
     *
     * @return {@code true} if enabled
     */
    public boolean isDeduplicationEnabled() { return deduplicationEnabled; }

    /**
     * Sets whether checksum deduplication is enabled.
     *
     * @param deduplicationEnabled {@code true} to reuse files with the same checksum
     */
    public void setDeduplicationEnabled(boolean deduplicationEnabled) {
        this.deduplicationEnabled = deduplicationEnabled;
    }

    /**
     * Returns whether startup requires a real encryptor bean.
     *
     * @return {@code true} if required
     */
    public boolean isEncryptionRequired() { return encryptionRequired; }

    /**
     * Sets whether startup requires a real encryptor bean.
     *
     * @param encryptionRequired {@code true} to fail startup without one
     */
    public void setEncryptionRequired(boolean encryptionRequired) {
        this.encryptionRequired = encryptionRequired;
    }

}
