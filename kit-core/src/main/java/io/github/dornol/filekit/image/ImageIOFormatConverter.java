package io.github.dornol.filekit.image;

import io.github.dornol.filekit.storage.FileStorageException;

import java.awt.image.BufferedImage;
import java.io.IOException;

/**
 * Default {@link ImageFormatConverter} implementation using ImageIO.
 */
public class ImageIOFormatConverter implements ImageFormatConverter {

    private final long maxPixels;

    /** Creates a format converter with {@link ImageIOLimits#DEFAULT_MAX_PIXELS}. */
    public ImageIOFormatConverter() {
        this(ImageIOLimits.DEFAULT_MAX_PIXELS);
    }

    /**
     * Creates a format converter with a custom decoding limit.
     *
     * @param maxPixels maximum width &times; height to decode; larger images are
     *                  rejected with {@link FileStorageException#IMAGE_TOO_LARGE}
     * @throws IllegalArgumentException if {@code maxPixels} is not positive
     * @since 0.2.4
     */
    public ImageIOFormatConverter(long maxPixels) {
        this.maxPixels = ImageIOLimits.requirePositive(maxPixels);
    }

    @Override
    public ConvertResult convert(byte[] imageBytes, ConvertOption option) {
        try {
            BufferedImage image = ImageIOUtils.readImage(imageBytes, maxPixels);

            byte[] outputBytes = ImageIOUtils.writeImage(image, option.outputFormat(), option.quality());
            ImageMetadata metadata = new ImageMetadata(image.getWidth(), image.getHeight(), option.outputFormat());

            return new ConvertResult(outputBytes, metadata);
        } catch (FileStorageException e) {
            throw e;
        } catch (IOException e) {
            throw new FileStorageException(FileStorageException.IMAGE_PROCESSING_FAILED,
                    "Failed to convert image format", e);
        }
    }
}
