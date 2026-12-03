package io.github.dornol.filekit.pdf;

import io.github.dornol.filekit.image.ImageIOLimits;
import io.github.dornol.filekit.image.ImageMetadata;
import io.github.dornol.filekit.image.ResizeResult;
import io.github.dornol.filekit.image.ThumbnailOption;
import io.github.dornol.filekit.storage.FileStorageException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;

/**
 * {@link PdfThumbnailGenerator} implementation using Apache PDFBox.
 *
 * <p>The page's crop box (rotated by the page's {@code /Rotate}) is rendered
 * directly at the thumbnail size, on a white background, rather than at a
 * fixed DPI and then scaled down. Embedded images are subsampled while
 * rendering, which keeps memory low for scanned documents.</p>
 *
 * <p>The thumbnail's pixel count is checked against a limit before
 * rendering ({@link ImageIOLimits#DEFAULT_MAX_PIXELS} by default), so a large
 * {@link ThumbnailOption#maxDimension()} cannot exhaust the heap. Rendering
 * still parses the whole PDF and the page's content stream; bound PDF sizes
 * with your upload limits.</p>
 *
 * <p>Requires PDFBox on the classpath (an optional dependency of file-kit).
 * Instances are stateless and thread-safe.</p>
 *
 * @since 0.2.4
 */
public class PdfBoxThumbnailGenerator implements PdfThumbnailGenerator {

    private static final String DEFAULT_FORMAT = "png";

    private final long maxPixels;

    /** Creates a generator with the default pixel limit. */
    public PdfBoxThumbnailGenerator() {
        this(ImageIOLimits.DEFAULT_MAX_PIXELS);
    }

    /**
     * Creates a generator with a custom pixel limit.
     *
     * @param maxPixels maximum width &times; height of a thumbnail; larger requests are
     *                  rejected with {@link FileStorageException#IMAGE_TOO_LARGE}
     * @throws IllegalArgumentException if {@code maxPixels} is not positive
     */
    public PdfBoxThumbnailGenerator(long maxPixels) {
        this.maxPixels = ImageIOLimits.requirePositive(maxPixels);
    }

    @Override
    public ResizeResult generate(byte[] pdfBytes, int pageIndex, ThumbnailOption option) {
        if (pageIndex < 0) {
            throw new IllegalArgumentException("pageIndex must not be negative: " + pageIndex);
        }
        String format = option.outputFormat() != null ? option.outputFormat() : DEFAULT_FORMAT;
        try (PDDocument document = Loader.loadPDF(pdfBytes)) {
            int pageCount = document.getNumberOfPages();
            if (pageIndex >= pageCount) {
                throw new FileStorageException(FileStorageException.PDF_PROCESSING_FAILED,
                        "Page index " + pageIndex + " out of range; the PDF has " + pageCount + " page(s)");
            }
            float scale = scaleFor(document.getPage(pageIndex), option.maxDimension());

            PDFRenderer renderer = new PDFRenderer(document);
            renderer.setSubsamplingAllowed(true);
            BufferedImage image = renderer.renderImage(pageIndex, scale, ImageType.RGB);

            byte[] data = write(image, format, option.quality());
            return new ResizeResult(data, new ImageMetadata(image.getWidth(), image.getHeight(), format));
        } catch (FileStorageException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            // RuntimeException: PDFBox may throw e.g. IllegalArgumentException on malformed input.
            throw new FileStorageException(FileStorageException.PDF_PROCESSING_FAILED,
                    "Failed to render PDF thumbnail", e);
        }
    }

    /**
     * Returns the render scale that makes the page's longer side
     * {@code maxDimension} pixels, after checking the resulting size against
     * the pixel limit. Mirrors how {@link PDFRenderer} sizes its output.
     */
    private float scaleFor(PDPage page, int maxDimension) {
        PDRectangle box = page.getCropBox();
        float width = box.getWidth();
        float height = box.getHeight();
        if (!(width > 0) || !(height > 0)) {
            throw new FileStorageException(FileStorageException.PDF_PROCESSING_FAILED,
                    "Invalid page size: " + width + "x" + height);
        }
        int rotation = page.getRotation();
        if (rotation == 90 || rotation == 270) {
            float swap = width;
            width = height;
            height = swap;
        }
        float scale = maxDimension / Math.max(width, height);
        long pixelWidth = Math.max(1L, (long) Math.floor(width * scale));
        long pixelHeight = Math.max(1L, (long) Math.floor(height * scale));
        long pixels = pixelWidth * pixelHeight;
        if (pixels > maxPixels) {
            throw new FileStorageException(FileStorageException.IMAGE_TOO_LARGE,
                    "Thumbnail dimensions " + pixelWidth + "x" + pixelHeight + " (" + pixels
                            + " pixels) exceed the limit of " + maxPixels + " pixels");
        }
        return scale;
    }

    private static byte[] write(BufferedImage image, String format, float quality) throws IOException {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName(format);
        if (!writers.hasNext()) {
            throw new FileStorageException(FileStorageException.PDF_PROCESSING_FAILED,
                    "No image writer found for format: " + format);
        }
        ImageWriter writer = writers.next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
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
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }
}
