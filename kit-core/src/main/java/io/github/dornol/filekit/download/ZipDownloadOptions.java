package io.github.dornol.filekit.download;

import java.util.Objects;
import java.util.zip.Deflater;

/**
 * Limits and settings for a ZIP download.
 *
 * <p>Start from {@link #defaults()} and adjust with the {@code with*} methods:</p>
 *
 * <pre>{@code
 * ZipDownloadOptions options = ZipDownloadOptions.defaults()
 *         .withMaxFiles(200)
 *         .withCompressionLevel(0)            // photos and videos are already compressed
 *         .withFailurePolicy(ZipFailurePolicy.SKIP_UNAVAILABLE);
 * }</pre>
 *
 * @param maxFiles         most files one ZIP may contain
 * @param maxTotalBytes    most bytes the files may total (by their metadata size)
 * @param compressionLevel DEFLATE level, 0 (none, fastest) to 9 (smallest), or
 *                         {@link Deflater#DEFAULT_COMPRESSION} (-1)
 * @param failurePolicy    what to do when a file fails while streaming
 * @param errorReportName  name of the entry listing skipped files, used with
 *                         {@link ZipFailurePolicy#SKIP_UNAVAILABLE}
 * @since 0.2.4
 */
public record ZipDownloadOptions(int maxFiles,
                                 long maxTotalBytes,
                                 int compressionLevel,
                                 ZipFailurePolicy failurePolicy,
                                 String errorReportName) {

    /** Default {@link #maxFiles()}: 1000. */
    public static final int DEFAULT_MAX_FILES = 1000;

    /** Default {@link #maxTotalBytes()}: 4 GiB. */
    public static final long DEFAULT_MAX_TOTAL_BYTES = 4L * 1024 * 1024 * 1024;

    /** Default {@link #errorReportName()}. */
    public static final String DEFAULT_ERROR_REPORT_NAME = "_errors.txt";

    /**
     * Validates the components.
     *
     * @param maxFiles         most files one ZIP may contain
     * @param maxTotalBytes    most bytes the files may total
     * @param compressionLevel DEFLATE level, -1 to 9
     * @param failurePolicy    what to do when a file fails while streaming
     * @param errorReportName  name of the error report entry
     * @throws NullPointerException     if {@code failurePolicy} or {@code errorReportName} is null
     * @throws IllegalArgumentException if a limit is not positive, the level is
     *                                  outside -1 to 9, or the report name is not a
     *                                  safe entry name
     */
    public ZipDownloadOptions {
        if (maxFiles <= 0) {
            throw new IllegalArgumentException("maxFiles must be positive: " + maxFiles);
        }
        if (maxTotalBytes <= 0) {
            throw new IllegalArgumentException("maxTotalBytes must be positive: " + maxTotalBytes);
        }
        if (compressionLevel < Deflater.DEFAULT_COMPRESSION || compressionLevel > Deflater.BEST_COMPRESSION) {
            throw new IllegalArgumentException("compressionLevel must be between -1 and 9: " + compressionLevel);
        }
        Objects.requireNonNull(failurePolicy, "failurePolicy");
        Objects.requireNonNull(errorReportName, "errorReportName");
        ZipEntryNames.requireSafe(errorReportName);
    }

    /**
     * Returns the defaults: at most {@value #DEFAULT_MAX_FILES} files and 4 GiB,
     * the JDK's default compression level, {@link ZipFailurePolicy#ABORT}, and
     * {@value #DEFAULT_ERROR_REPORT_NAME} as the error report name.
     *
     * @return the default options
     */
    public static ZipDownloadOptions defaults() {
        return new ZipDownloadOptions(DEFAULT_MAX_FILES, DEFAULT_MAX_TOTAL_BYTES,
                Deflater.DEFAULT_COMPRESSION, ZipFailurePolicy.ABORT, DEFAULT_ERROR_REPORT_NAME);
    }

    /**
     * Returns a copy with another file count limit.
     *
     * @param maxFiles most files one ZIP may contain
     * @return the new options
     */
    public ZipDownloadOptions withMaxFiles(int maxFiles) {
        return new ZipDownloadOptions(maxFiles, maxTotalBytes, compressionLevel, failurePolicy, errorReportName);
    }

    /**
     * Returns a copy with another total size limit.
     *
     * @param maxTotalBytes most bytes the files may total
     * @return the new options
     */
    public ZipDownloadOptions withMaxTotalBytes(long maxTotalBytes) {
        return new ZipDownloadOptions(maxFiles, maxTotalBytes, compressionLevel, failurePolicy, errorReportName);
    }

    /**
     * Returns a copy with another compression level.
     *
     * @param compressionLevel DEFLATE level, -1 to 9
     * @return the new options
     */
    public ZipDownloadOptions withCompressionLevel(int compressionLevel) {
        return new ZipDownloadOptions(maxFiles, maxTotalBytes, compressionLevel, failurePolicy, errorReportName);
    }

    /**
     * Returns a copy with another failure policy.
     *
     * @param failurePolicy what to do when a file fails while streaming
     * @return the new options
     */
    public ZipDownloadOptions withFailurePolicy(ZipFailurePolicy failurePolicy) {
        return new ZipDownloadOptions(maxFiles, maxTotalBytes, compressionLevel, failurePolicy, errorReportName);
    }

    /**
     * Returns a copy with another error report entry name.
     *
     * @param errorReportName name of the error report entry
     * @return the new options
     */
    public ZipDownloadOptions withErrorReportName(String errorReportName) {
        return new ZipDownloadOptions(maxFiles, maxTotalBytes, compressionLevel, failurePolicy, errorReportName);
    }
}
