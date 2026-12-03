package io.github.dornol.filekit.image;

import io.github.dornol.filekit.storage.FileStorageException;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;

/**
 * Default {@link ImageWatermarker} implementation using Java Graphics2D and ImageIO.
 */
public class ImageIOWatermarker implements ImageWatermarker {

    private static final int TILE_SPACING = 50;
    private static final int PADDING = 10;

    private final ImageMetadataExtractor metadataExtractor;
    private final long maxPixels;

    /** Creates a watermarker with the default {@link ImageIOMetadataExtractor}. */
    public ImageIOWatermarker() {
        this(new ImageIOMetadataExtractor());
    }

    /**
     * Creates a watermarker with a custom metadata extractor.
     *
     * @param metadataExtractor extractor used to read output image metadata
     */
    public ImageIOWatermarker(ImageMetadataExtractor metadataExtractor) {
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
    public ImageIOWatermarker(ImageMetadataExtractor metadataExtractor, long maxPixels) {
        this.metadataExtractor = metadataExtractor;
        this.maxPixels = ImageIOLimits.requirePositive(maxPixels);
    }

    @Override
    public WatermarkResult apply(byte[] imageBytes, WatermarkOption option) {
        try {
            BufferedImage source = ImageIOUtils.readImage(imageBytes, maxPixels);
            String outputFormat = ImageIOUtils.resolveOutputFormat(option.outputFormat(), metadataExtractor, imageBytes);

            // Create a copy to draw on
            BufferedImage result = new BufferedImage(source.getWidth(), source.getHeight(),
                    ImageIOUtils.workingImageType(source));
            Graphics2D g2d = result.createGraphics();
            try {
                g2d.drawImage(source, 0, 0, null);
                g2d.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, option.opacity()));

                if (option.type() == WatermarkOption.WatermarkType.TEXT) {
                    applyTextWatermark(g2d, result.getWidth(), result.getHeight(), option);
                } else {
                    applyImageWatermark(g2d, result.getWidth(), result.getHeight(), option);
                }
            } finally {
                g2d.dispose();
            }

            byte[] outputBytes = ImageIOUtils.writeImage(result, outputFormat, option.quality());
            ImageMetadata resultMeta = new ImageMetadata(result.getWidth(), result.getHeight(), outputFormat);

            return new WatermarkResult(outputBytes, resultMeta);
        } catch (FileStorageException e) {
            throw e;
        } catch (IOException e) {
            throw new FileStorageException(FileStorageException.IMAGE_PROCESSING_FAILED,
                    "Failed to apply watermark", e);
        }
    }

    private void applyTextWatermark(Graphics2D g2d, int imgW, int imgH, WatermarkOption option) {
        String fontName = option.fontName() != null ? option.fontName() : "SansSerif";
        Font font = new Font(fontName, Font.BOLD, option.fontSize());
        g2d.setFont(font);
        g2d.setColor(Color.WHITE);
        g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        FontMetrics fm = g2d.getFontMetrics();
        int textW = fm.stringWidth(option.text());
        int textH = fm.getHeight();

        if (option.position() == WatermarkPosition.TILED) {
            for (int y = 0; y < imgH; y += textH + TILE_SPACING) {
                for (int x = 0; x < imgW; x += textW + TILE_SPACING) {
                    g2d.drawString(option.text(), x, y + fm.getAscent());
                }
            }
        } else {
            int[] pos = calculatePosition(option.position(), imgW, imgH, textW, textH);
            g2d.drawString(option.text(), pos[0], pos[1] + fm.getAscent());
        }
    }

    private void applyImageWatermark(Graphics2D g2d, int imgW, int imgH, WatermarkOption option) {
        // The overlay is decoded too, so it gets the same pixel limit.
        BufferedImage overlay = ImageIOUtils.readImage(option.overlayImage(), maxPixels);

        int overlayW = overlay.getWidth();
        int overlayH = overlay.getHeight();

        if (option.position() == WatermarkPosition.TILED) {
            for (int y = 0; y < imgH; y += overlayH + TILE_SPACING) {
                for (int x = 0; x < imgW; x += overlayW + TILE_SPACING) {
                    g2d.drawImage(overlay, x, y, null);
                }
            }
        } else {
            int[] pos = calculatePosition(option.position(), imgW, imgH, overlayW, overlayH);
            g2d.drawImage(overlay, pos[0], pos[1], null);
        }
    }

    private int[] calculatePosition(WatermarkPosition position, int imgW, int imgH, int wmW, int wmH) {
        return switch (position) {
            case CENTER -> new int[]{(imgW - wmW) / 2, (imgH - wmH) / 2};
            case TOP_LEFT -> new int[]{PADDING, PADDING};
            case TOP_RIGHT -> new int[]{imgW - wmW - PADDING, PADDING};
            case BOTTOM_LEFT -> new int[]{PADDING, imgH - wmH - PADDING};
            case BOTTOM_RIGHT -> new int[]{imgW - wmW - PADDING, imgH - wmH - PADDING};
            case TILED -> new int[]{0, 0}; // handled separately
        };
    }
}
