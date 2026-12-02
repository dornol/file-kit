package io.github.dornol.filekit.image;

import java.util.Objects;

/**
 * Options for image format conversion.
 *
 * @param outputFormat target image format (e.g. "png", "jpeg")
 * @param quality      output quality (0.0 - 1.0), applicable to lossy formats
 */
public record ConvertOption(String outputFormat, float quality) {

    private static final float DEFAULT_QUALITY = 0.85f;

    /**
     * Validates the components.
     *
     * @param outputFormat target image format (e.g. "png", "jpeg")
     * @param quality      output quality (0.0 - 1.0), applicable to lossy formats
     * @throws NullPointerException if {@code outputFormat} is null
     * @throws IllegalArgumentException if {@code quality} is outside 0.0 to 1.0
     */
    public ConvertOption {
        Objects.requireNonNull(outputFormat, "outputFormat");
        if (quality < 0.0f || quality > 1.0f) {
            throw new IllegalArgumentException("quality must be between 0.0 and 1.0: " + quality);
        }
    }

    /**
     * Creates a convert option with default quality.
     *
     * @param outputFormat target image format (e.g. "png", "jpeg")
     * @return the option, with quality 0.85
     */
    public static ConvertOption of(String outputFormat) {
        return new ConvertOption(outputFormat, DEFAULT_QUALITY);
    }

    /**
     * Creates a convert option with the specified quality.
     *
     * @param outputFormat target image format (e.g. "png", "jpeg")
     * @param quality      output quality (0.0 - 1.0), applicable to lossy formats
     * @return the option
     */
    public static ConvertOption of(String outputFormat, float quality) {
        return new ConvertOption(outputFormat, quality);
    }
}
