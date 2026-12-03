package io.github.dornol.filekit.image;

import java.util.Objects;

/**
 * Lightweight stand-ins for an image, shown while the real image loads.
 *
 * <p>Store these with the file's metadata at upload time and send them with
 * file listings: a client paints {@code dominantColor} (or the decoded
 * {@code blurHash}) into a box of the image's aspect ratio, then swaps in the
 * image once it arrives.</p>
 *
 * @param width         width of the source image in pixels
 * @param height        height of the source image in pixels
 * @param dominantColor the most common color, as a CSS hex color ({@code #rrggbb}, lowercase)
 * @param blurHash      the <a href="https://blurha.sh">BlurHash</a> of the image;
 *                      decode it client-side at the aspect ratio {@code width:height}
 * @since 0.2.4
 */
public record ImagePlaceholder(int width, int height, String dominantColor, String blurHash) {

    /**
     * Validates the components.
     *
     * @param width         width of the source image in pixels
     * @param height        height of the source image in pixels
     * @param dominantColor the most common color, as {@code #rrggbb}
     * @param blurHash      the BlurHash of the image
     * @throws NullPointerException     if {@code dominantColor} or {@code blurHash} is null
     * @throws IllegalArgumentException if a dimension is not positive or
     *                                  {@code dominantColor} is not {@code #rrggbb}
     */
    public ImagePlaceholder {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Dimensions must be positive: " + width + "x" + height);
        }
        Objects.requireNonNull(dominantColor, "dominantColor");
        Objects.requireNonNull(blurHash, "blurHash");
        if (!dominantColor.matches("#[0-9a-f]{6}")) {
            throw new IllegalArgumentException("dominantColor must be #rrggbb: " + dominantColor);
        }
    }
}
