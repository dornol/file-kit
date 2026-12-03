package io.github.dornol.filekit.image;

import io.github.dornol.filekit.storage.FileStorageException;
import org.jspecify.annotations.Nullable;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;

/**
 * Shared ImageIO helpers for reading image bytes, resolving the output
 * format, and writing with optional quality control. Used by every
 * {@code ImageIO*} operation in this package.
 */
final class ImageIOUtils {

    private ImageIOUtils() {}

    /**
     * Reads image bytes into a {@link BufferedImage}, refusing images whose
     * header declares more than {@code maxPixels} pixels <em>before</em>
     * decoding them (decompression-bomb protection).
     *
     * @param imageBytes raw image bytes
     * @param maxPixels  maximum allowed width &times; height
     * @return decoded image, never {@code null}
     * @throws FileStorageException {@link FileStorageException#IMAGE_TOO_LARGE} if the
     *                              image exceeds the limit, otherwise
     *                              {@link FileStorageException#IMAGE_PROCESSING_FAILED}
     *                              if it cannot be read
     */
    static BufferedImage readImage(byte[] imageBytes, long maxPixels) {
        try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(imageBytes))) {
            if (iis == null) {
                throw new FileStorageException(FileStorageException.IMAGE_PROCESSING_FAILED,
                        "Unable to read image");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                throw new FileStorageException(FileStorageException.IMAGE_PROCESSING_FAILED,
                        "Unable to read image");
            }
            ImageReader reader = readers.next();
            try {
                // Same reader setup as ImageIO.read(...), but with a size check in between.
                reader.setInput(iis, true, true);
                checkPixelLimit(reader.getWidth(0), reader.getHeight(0), maxPixels);
                BufferedImage image = reader.read(0, reader.getDefaultReadParam());
                if (image == null) {
                    throw new FileStorageException(FileStorageException.IMAGE_PROCESSING_FAILED,
                            "Unable to read image");
                }
                return image;
            } finally {
                reader.dispose();
            }
        } catch (FileStorageException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            // RuntimeException: some readers throw e.g. IllegalArgumentException
            // or IndexOutOfBoundsException on malformed input.
            throw new FileStorageException(FileStorageException.IMAGE_PROCESSING_FAILED,
                    "Failed to read image", e);
        }
    }

    /**
     * Chooses the type of a new image that an operation draws {@code source} into.
     *
     * <p>Direct-color types are kept. Palette-based types
     * ({@code TYPE_BYTE_INDEXED}, {@code TYPE_BYTE_BINARY}) and custom types are
     * mapped to {@code TYPE_INT_ARGB} (if the source has alpha) or
     * {@code TYPE_INT_RGB}: creating a new {@code TYPE_BYTE_INDEXED} image would
     * use Java's fixed default palette instead of the source's, shifting colors
     * and dropping transparency. Writers re-palettize as needed (e.g. GIF).</p>
     */
    static int workingImageType(BufferedImage source) {
        int type = source.getType();
        return switch (type) {
            case BufferedImage.TYPE_BYTE_INDEXED,
                 BufferedImage.TYPE_BYTE_BINARY,
                 BufferedImage.TYPE_CUSTOM -> source.getColorModel().hasAlpha()
                    ? BufferedImage.TYPE_INT_ARGB
                    : BufferedImage.TYPE_INT_RGB;
            default -> type;
        };
    }

    /**
     * Throws {@link FileStorageException#IMAGE_TOO_LARGE} if {@code width * height}
     * exceeds {@code maxPixels} (computed in {@code long}, no overflow).
     */
    static void checkPixelLimit(int width, int height, long maxPixels) {
        if (width <= 0 || height <= 0) {
            throw new FileStorageException(FileStorageException.IMAGE_PROCESSING_FAILED,
                    "Invalid image dimensions: " + width + "x" + height);
        }
        long pixels = (long) width * height;
        if (pixels > maxPixels) {
            throw new FileStorageException(FileStorageException.IMAGE_TOO_LARGE,
                    "Image dimensions " + width + "x" + height + " (" + pixels
                            + " pixels) exceed the limit of " + maxPixels + " pixels");
        }
    }

    /**
     * Resolves the output format: uses the requested format if non-null,
     * otherwise extracts the original format from the image bytes.
     *
     * @param requestedFormat explicit format, or {@code null} to detect from source
     * @param extractor       metadata extractor for format detection
     * @param imageBytes      source image bytes (used when requestedFormat is null)
     * @return resolved format name (e.g. "png", "jpeg")
     */
    static String resolveOutputFormat(@Nullable String requestedFormat,
                                      ImageMetadataExtractor extractor, byte[] imageBytes) {
        if (requestedFormat != null) {
            return requestedFormat;
        }
        return extractor.extract(imageBytes).format();
    }

    /**
     * Writes a {@link BufferedImage} to a byte array in the specified format and quality.
     *
     * <p>For JPEG output, the image is converted to RGB (no alpha channel) with a white background
     * to avoid rendering artifacts.</p>
     *
     * @param image   the image to write
     * @param format  target format name (e.g. "png", "jpeg")
     * @param quality compression quality between 0.0 (lowest) and 1.0 (highest);
     *                ignored if the format does not support compression
     * @return the encoded image bytes
     * @throws IOException           if an I/O error occurs during writing
     * @throws FileStorageException  if no {@link javax.imageio.ImageWriter} is available for the format
     */
    static byte[] writeImage(BufferedImage image, String format, float quality) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();

        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName(format);
        if (!writers.hasNext()) {
            throw new FileStorageException(FileStorageException.IMAGE_PROCESSING_FAILED,
                    "No image writer found for format: " + format);
        }

        ImageWriter writer = writers.next();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(baos)) {
            if (ios == null) {
                throw new FileStorageException(FileStorageException.IMAGE_PROCESSING_FAILED,
                        "Unable to create image output stream");
            }
            writer.setOutput(ios);

            ImageWriteParam param = writer.getDefaultWriteParam();
            if (param.canWriteCompressed()) {
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                String[] types = param.getCompressionTypes();
                if (types != null && types.length > 0) {
                    param.setCompressionType(types[0]);
                }
                param.setCompressionQuality(quality);
            }

            // For JPEG, ensure we use RGB (no alpha channel)
            BufferedImage output = image;
            if ("jpeg".equalsIgnoreCase(format) || "jpg".equalsIgnoreCase(format)) {
                if (image.getType() != BufferedImage.TYPE_INT_RGB) {
                    output = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
                    Graphics2D g = output.createGraphics();
                    try {
                        g.setColor(Color.WHITE);
                        g.fillRect(0, 0, image.getWidth(), image.getHeight());
                        g.drawImage(image, 0, 0, null);
                    } finally {
                        g.dispose();
                    }
                }
            }

            writer.write(null, new IIOImage(output, null, null), param);
        } finally {
            writer.dispose();
        }

        return baos.toByteArray();
    }
}
