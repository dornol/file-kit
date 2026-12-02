package io.github.dornol.filekit.image;

import org.jspecify.annotations.Nullable;

/**
 * Options for thumbnail generation.
 *
 * @param maxDimension maximum width or height in pixels
 * @param outputFormat output image format (null to keep original)
 * @param quality      output quality (0.0 - 1.0)
 */
public record ThumbnailOption(int maxDimension, @Nullable String outputFormat, float quality) {

    private static final float DEFAULT_QUALITY = 0.8f;
    private static final int DEFAULT_MAX_DIMENSION = 200;

    /**
     * Validates the components.
     *
     * @param maxDimension maximum width or height in pixels
     * @param outputFormat output image format (null to keep original)
     * @param quality      output quality (0.0 - 1.0)
     * @throws IllegalArgumentException if {@code maxDimension} is not positive or {@code quality} is outside 0.0 to 1.0
     */
    public ThumbnailOption {
        if (maxDimension <= 0) {
            throw new IllegalArgumentException("maxDimension must be positive: " + maxDimension);
        }
        if (quality < 0.0f || quality > 1.0f) {
            throw new IllegalArgumentException("quality must be between 0.0 and 1.0: " + quality);
        }
    }

    /**
     * Creates a default thumbnail option (200px, 0.8 quality).
     *
     * @return the default option
     */
    public static ThumbnailOption defaults() {
        return new ThumbnailOption(DEFAULT_MAX_DIMENSION, null, DEFAULT_QUALITY);
    }

    /**
     * Creates a thumbnail option with the specified max dimension.
     *
     * @param maxDimension maximum width or height in pixels
     * @return the option, with quality 0.8 and the original format
     */
    public static ThumbnailOption ofSize(int maxDimension) {
        return new ThumbnailOption(maxDimension, null, DEFAULT_QUALITY);
    }
}
