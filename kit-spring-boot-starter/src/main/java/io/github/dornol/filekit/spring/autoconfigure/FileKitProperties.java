package io.github.dornol.filekit.spring.autoconfigure;

import io.github.dornol.filekit.image.ImageIOLimits;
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

    public long getMaxUploadSize() {
        return maxUploadSize;
    }

    public void setMaxUploadSize(long maxUploadSize) {
        if (maxUploadSize < 0) {
            throw new IllegalArgumentException("maxUploadSize must not be negative: " + maxUploadSize);
        }
        this.maxUploadSize = maxUploadSize;
    }

    public boolean isVerifyChecksumOnDownload() {
        return verifyChecksumOnDownload;
    }

    public void setVerifyChecksumOnDownload(boolean verifyChecksumOnDownload) {
        this.verifyChecksumOnDownload = verifyChecksumOnDownload;
    }

    public @Nullable Duration getMaxPresignedExpiration() {
        return maxPresignedExpiration;
    }

    public void setMaxPresignedExpiration(@Nullable Duration maxPresignedExpiration) {
        if (maxPresignedExpiration != null
                && (maxPresignedExpiration.isZero() || maxPresignedExpiration.isNegative())) {
            throw new IllegalArgumentException("maxPresignedExpiration must be positive");
        }
        this.maxPresignedExpiration = maxPresignedExpiration;
    }

    public boolean isMetricsIncludeBucket() { return metricsIncludeBucket; }

    public void setMetricsIncludeBucket(boolean metricsIncludeBucket) {
        this.metricsIncludeBucket = metricsIncludeBucket;
    }

    public long getImageMaxPixels() {
        return imageMaxPixels;
    }

    public void setImageMaxPixels(long imageMaxPixels) {
        this.imageMaxPixels = ImageIOLimits.requirePositive(imageMaxPixels);
    }

    public @Nullable Path getTempDirectory() { return tempDirectory; }

    public void setTempDirectory(@Nullable Path tempDirectory) {
        this.tempDirectory = tempDirectory;
    }

    public boolean isDeduplicationEnabled() { return deduplicationEnabled; }

    public void setDeduplicationEnabled(boolean deduplicationEnabled) {
        this.deduplicationEnabled = deduplicationEnabled;
    }

    public boolean isEncryptionRequired() { return encryptionRequired; }

    public void setEncryptionRequired(boolean encryptionRequired) {
        this.encryptionRequired = encryptionRequired;
    }

}
