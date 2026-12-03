package io.github.dornol.filekit.image;

/**
 * Options for {@link ImagePlaceholderGenerator}.
 *
 * <p>The component counts set how much detail the BlurHash keeps along each
 * axis: more components give a more detailed blur and a longer string
 * ({@code 4 + 2 * componentsX * componentsY} characters). The BlurHash format
 * allows 1 to 9 per axis. Pick more components along the image's longer side
 * (e.g. 4 &times; 3 for landscape, 3 &times; 4 for portrait).</p>
 *
 * @param componentsX horizontal BlurHash components (1 - 9)
 * @param componentsY vertical BlurHash components (1 - 9)
 * @since 0.2.4
 */
public record PlaceholderOption(int componentsX, int componentsY) {

    private static final int DEFAULT_COMPONENTS_X = 4;
    private static final int DEFAULT_COMPONENTS_Y = 3;

    /**
     * Validates the components.
     *
     * @param componentsX horizontal BlurHash components (1 - 9)
     * @param componentsY vertical BlurHash components (1 - 9)
     * @throws IllegalArgumentException if a component count is outside 1 to 9
     */
    public PlaceholderOption {
        requireRange("componentsX", componentsX);
        requireRange("componentsY", componentsY);
    }

    /**
     * Returns the default option: 4 &times; 3 components, the BlurHash
     * reference default (a 28-character hash).
     *
     * @return the default option
     */
    public static PlaceholderOption defaults() {
        return new PlaceholderOption(DEFAULT_COMPONENTS_X, DEFAULT_COMPONENTS_Y);
    }

    private static void requireRange(String name, int value) {
        if (value < 1 || value > 9) {
            throw new IllegalArgumentException(name + " must be between 1 and 9: " + value);
        }
    }
}
