package io.github.dornol.filekit.image;

/**
 * Position of the watermark on the image.
 */
public enum WatermarkPosition {
    /** Centered. */
    CENTER,
    /** Top-left corner. */
    TOP_LEFT,
    /** Top-right corner. */
    TOP_RIGHT,
    /** Bottom-left corner. */
    BOTTOM_LEFT,
    /** Bottom-right corner. */
    BOTTOM_RIGHT,
    /** Repeated across the whole image. */
    TILED
}
