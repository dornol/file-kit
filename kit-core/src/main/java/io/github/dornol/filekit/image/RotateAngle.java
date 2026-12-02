package io.github.dornol.filekit.image;

/**
 * Discrete rotation angles supported by {@link ImageRotator}. Limited to 90°
 * multiples so the output image has the same pixel grid alignment as the
 * source (no anti-aliasing artifacts, no empty corners).
 *
 * @since 0.1.24
 */
public enum RotateAngle {

    /** 90 degrees clockwise. */
    DEGREES_90(90),
    /** 180 degrees. */
    DEGREES_180(180),
    /** 270 degrees clockwise (90 counter-clockwise). */
    DEGREES_270(270);

    private final int degrees;

    RotateAngle(int degrees) {
        this.degrees = degrees;
    }

    /**
     * Returns the angle in degrees.
     *
     * @return 90, 180 or 270
     */
    public int degrees() {
        return degrees;
    }
}
