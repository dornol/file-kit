package io.github.dornol.filekit.image;

/**
 * SPI for computing an image's {@linkplain ImagePlaceholder placeholder}: its
 * dominant color and BlurHash.
 *
 * @see ImageIOPlaceholderGenerator
 * @since 0.2.4
 */
public interface ImagePlaceholderGenerator {

    /**
     * Computes the placeholder of the given image.
     *
     * @param imageBytes the raw image content
     * @param option     placeholder options
     * @return the placeholder
     * @throws io.github.dornol.filekit.storage.FileStorageException
     *         {@link io.github.dornol.filekit.storage.FileStorageException#IMAGE_PROCESSING_FAILED}
     *         if the image cannot be read, or
     *         {@link io.github.dornol.filekit.storage.FileStorageException#IMAGE_TOO_LARGE}
     *         if it exceeds the implementation's pixel limit
     */
    ImagePlaceholder generate(byte[] imageBytes, PlaceholderOption option);

    /**
     * Computes the placeholder with {@link PlaceholderOption#defaults()}.
     *
     * @param imageBytes the raw image content
     * @return the placeholder
     * @throws io.github.dornol.filekit.storage.FileStorageException as for
     *         {@link #generate(byte[], PlaceholderOption)}
     */
    default ImagePlaceholder generate(byte[] imageBytes) {
        return generate(imageBytes, PlaceholderOption.defaults());
    }
}
