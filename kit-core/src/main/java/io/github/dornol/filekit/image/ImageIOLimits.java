package io.github.dornol.filekit.image;

/**
 * Decoding limits shared by the {@code ImageIO*} image operations.
 *
 * <p>Every operation decodes the whole image into a {@link java.awt.image.BufferedImage},
 * whose memory grows with pixel count (typically 3&ndash;4 bytes per pixel), not with
 * file size. A tiny, highly compressed file can declare enormous dimensions
 * (a "decompression bomb") and exhaust the heap. The operations therefore read
 * the width and height from the image header first and refuse to decode images
 * above a pixel limit, throwing
 * {@link io.github.dornol.filekit.storage.FileStorageException#IMAGE_TOO_LARGE}.</p>
 *
 * @since 0.2.4
 */
public final class ImageIOLimits {

    /**
     * Default maximum pixel count (width &times; height): 100 megapixels.
     *
     * <p>Large enough for current camera sensors (e.g. 61 MP), small enough to
     * stop decompression bombs. Note that one such image can still need about
     * 400 MB of heap while being processed; lower the limit (via the operations'
     * constructors, or {@code file-kit.image-max-pixels} in the Spring starter)
     * if your heap or concurrency demands it.</p>
     */
    public static final long DEFAULT_MAX_PIXELS = 100_000_000L;

    private ImageIOLimits() {
    }

    /**
     * Validates a configured pixel limit.
     *
     * @param maxPixels the limit to check
     * @return {@code maxPixels}
     * @throws IllegalArgumentException if {@code maxPixels} is not positive
     */
    public static long requirePositive(long maxPixels) {
        if (maxPixels <= 0) {
            throw new IllegalArgumentException("maxPixels must be positive: " + maxPixels);
        }
        return maxPixels;
    }
}
