package io.github.dornol.filekit.image;

import io.github.dornol.filekit.storage.FileStorageException;

import java.awt.image.BufferedImage;
import java.io.IOException;

/**
 * Default {@link ImageCropper} implementation using {@link BufferedImage#getSubimage}
 * and ImageIO.
 *
 * @since 0.1.24
 */
public class ImageIOCropper implements ImageCropper {

    private final ImageMetadataExtractor metadataExtractor;
    private final long maxPixels;

    /** Creates a cropper with the default {@link ImageIOMetadataExtractor}. */
    public ImageIOCropper() {
        this(new ImageIOMetadataExtractor());
    }

    /**
     * Creates a cropper with a custom metadata extractor.
     *
     * @param metadataExtractor extractor used to read output image metadata
     */
    public ImageIOCropper(ImageMetadataExtractor metadataExtractor) {
        this(metadataExtractor, ImageIOLimits.DEFAULT_MAX_PIXELS);
    }

    /**
     * Creates the operation with a custom decoding limit.
     *
     * @param metadataExtractor extractor used to detect the source format
     * @param maxPixels         maximum width &times; height to decode; larger images are
     *                          rejected with {@link io.github.dornol.filekit.storage.FileStorageException#IMAGE_TOO_LARGE}
     * @throws IllegalArgumentException if {@code maxPixels} is not positive
     * @since 0.2.4
     * @see ImageIOLimits
     */
    public ImageIOCropper(ImageMetadataExtractor metadataExtractor, long maxPixels) {
        this.metadataExtractor = metadataExtractor;
        this.maxPixels = ImageIOLimits.requirePositive(maxPixels);
    }

    @Override
    public CropResult crop(byte[] imageBytes, CropOption option) {
        try {
            BufferedImage source = ImageIOUtils.readImage(imageBytes, maxPixels);
            validateRegionInsideBounds(source, option);
            String outputFormat = ImageIOUtils.resolveOutputFormat(
                    option.outputFormat(), metadataExtractor, imageBytes);

            BufferedImage cropped = source.getSubimage(
                    option.x(), option.y(), option.width(), option.height());

            byte[] outputBytes = ImageIOUtils.writeImage(cropped, outputFormat, option.quality());
            ImageMetadata resultMeta = new ImageMetadata(
                    cropped.getWidth(), cropped.getHeight(), outputFormat);

            return new CropResult(outputBytes, resultMeta);
        } catch (FileStorageException | IllegalArgumentException e) {
            throw e;
        } catch (IOException e) {
            throw new FileStorageException(FileStorageException.IMAGE_PROCESSING_FAILED,
                    "Failed to crop image", e);
        }
    }

    private static void validateRegionInsideBounds(BufferedImage source, CropOption option) {
        int imageW = source.getWidth();
        int imageH = source.getHeight();
        // long arithmetic: x + width can overflow int (e.g. x = Integer.MAX_VALUE),
        // which would wrap negative and slip past an int comparison.
        if ((long) option.x() + option.width() > imageW || (long) option.y() + option.height() > imageH) {
            throw new IllegalArgumentException(
                    "crop region exceeds image bounds: image=" + imageW + "x" + imageH
                            + ", region=(" + option.x() + "," + option.y() + ")+"
                            + option.width() + "x" + option.height());
        }
    }
}
