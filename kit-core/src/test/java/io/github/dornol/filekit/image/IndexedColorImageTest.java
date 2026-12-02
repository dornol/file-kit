package io.github.dornol.filekit.image;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Palette (indexed-color) images must not be re-quantized to Java's default
 * 256-color cube when an operation draws into a new image. Colors outside the
 * cube such as (10, 200, 30) would otherwise come back noticeably shifted.
 */
class IndexedColorImageTest {

    /** Not representable in the default TYPE_BYTE_INDEXED color cube (steps of 51). */
    private static final Color OFF_CUBE = new Color(10, 200, 30);
    private static final Color OTHER = new Color(250, 120, 5);

    private final ImageIOMetadataExtractor extractor = new ImageIOMetadataExtractor();

    /** Two-color palette image (left half OFF_CUBE, right half OTHER), optional transparent third entry. */
    private static BufferedImage paletteImage(int w, int h, boolean withTransparency) {
        byte[] r = {(byte) OFF_CUBE.getRed(), (byte) OTHER.getRed(), 0};
        byte[] g = {(byte) OFF_CUBE.getGreen(), (byte) OTHER.getGreen(), 0};
        byte[] b = {(byte) OFF_CUBE.getBlue(), (byte) OTHER.getBlue(), 0};
        IndexColorModel cm = withTransparency
                ? new IndexColorModel(2, 3, r, g, b, 2)
                : new IndexColorModel(2, 3, r, g, b);
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_INDEXED, cm);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int index = x < w / 2 ? 0 : 1;
                if (withTransparency && y == 0) {
                    index = 2; // transparent top row
                }
                img.getRaster().setSample(x, y, 0, index);
            }
        }
        return img;
    }

    private static byte[] encode(BufferedImage img, String format) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            assertTrue(ImageIO.write(img, format, out), "no writer for " + format);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static BufferedImage decode(byte[] bytes) {
        try {
            return ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void assertColor(Color expected, int argb) {
        Color actual = new Color(argb, true);
        assertEquals(expected.getRed(), actual.getRed(), 2, "red of " + actual);
        assertEquals(expected.getGreen(), actual.getGreen(), 2, "green of " + actual);
        assertEquals(expected.getBlue(), actual.getBlue(), 2, "blue of " + actual);
    }

    @Test
    void fixtureSanity_sourceIsIndexedAndKeepsExactColors() {
        BufferedImage decoded = decode(encode(paletteImage(20, 10, false), "png"));
        assertEquals(BufferedImage.TYPE_BYTE_INDEXED, decoded.getType());
        assertColor(OFF_CUBE, decoded.getRGB(2, 5));
    }

    @Nested
    class PngPalette {

        private final byte[] png = encode(paletteImage(20, 10, false), "png");

        @Test
        void rotate180_preservesColors() {
            RotateResult result = new ImageIORotator(extractor).rotate(png, RotateOption.of(RotateAngle.DEGREES_180));

            BufferedImage out = decode(result.data());
            // rotated: OFF_CUBE half is now on the right
            assertColor(OFF_CUBE, out.getRGB(17, 5));
            assertColor(OTHER, out.getRGB(2, 5));
        }

        @Test
        void rotate90_preservesColors() {
            RotateResult result = new ImageIORotator(extractor).rotate(png, RotateOption.of(RotateAngle.DEGREES_90));

            BufferedImage out = decode(result.data());
            assertEquals(10, out.getWidth());
            assertEquals(20, out.getHeight());
            assertColor(OFF_CUBE, out.getRGB(5, 2));
            assertColor(OTHER, out.getRGB(5, 17));
        }

        @Test
        void resizeExact_sameSize_preservesColors() {
            ResizeResult result = new ImageIOResizer(extractor).resize(png, ResizeOption.exact(20, 10));

            BufferedImage out = decode(result.data());
            assertColor(OFF_CUBE, out.getRGB(2, 5));
            assertColor(OTHER, out.getRGB(17, 5));
        }

        @Test
        void resizeFit_downscale_preservesColorsAwayFromEdge() {
            byte[] big = encode(paletteImage(200, 100, false), "png");

            ResizeResult result = new ImageIOResizer(extractor).resize(big, ResizeOption.fit(100, 100));

            BufferedImage out = decode(result.data());
            assertEquals(100, out.getWidth());
            assertColor(OFF_CUBE, out.getRGB(10, 25));
            assertColor(OTHER, out.getRGB(90, 25));
        }

        @Test
        void watermark_preservesBaseColorsOutsideMark() {
            byte[] big = encode(paletteImage(200, 100, false), "png");

            WatermarkResult result = new ImageIOWatermarker(extractor).apply(big,
                    WatermarkOption.text("x", WatermarkPosition.BOTTOM_RIGHT, 0.5f));

            BufferedImage out = decode(result.data());
            assertColor(OFF_CUBE, out.getRGB(5, 5));
        }

        @Test
        void watermark_overlayColorKeptExactly() {
            BufferedImage overlay = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < 10; y++) {
                for (int x = 0; x < 10; x++) {
                    overlay.setRGB(x, y, new Color(123, 45, 210).getRGB());
                }
            }
            byte[] big = encode(paletteImage(200, 100, false), "png");

            WatermarkResult result = new ImageIOWatermarker(extractor).apply(big,
                    WatermarkOption.image(encode(overlay, "png"), WatermarkPosition.TOP_LEFT, 1.0f));

            // A fixed palette could not hold this color; an RGB working image can.
            assertColor(new Color(123, 45, 210), decode(result.data()).getRGB(12, 12));
        }

        @Test
        void outputFormatStillPng() {
            RotateResult result = new ImageIORotator(extractor).rotate(png, RotateOption.of(RotateAngle.DEGREES_180));
            assertEquals("png", result.metadata().format());
        }
    }

    @Nested
    class Transparency {

        @Test
        void transparentPaletteEntry_survivesRotate() {
            byte[] png = encode(paletteImage(20, 10, true), "png");

            RotateResult result = new ImageIORotator(extractor).rotate(png, RotateOption.of(RotateAngle.DEGREES_180));

            BufferedImage out = decode(result.data());
            // top row was transparent → after 180° it is the bottom row
            assertEquals(0, new Color(out.getRGB(5, 9), true).getAlpha());
            assertEquals(255, new Color(out.getRGB(5, 4), true).getAlpha());
        }

        @Test
        void transparentPaletteEntry_survivesResize() {
            byte[] png = encode(paletteImage(20, 10, true), "png");

            ResizeResult result = new ImageIOResizer(extractor).resize(png, ResizeOption.exact(20, 10));

            assertEquals(0, new Color(decode(result.data()).getRGB(5, 0), true).getAlpha());
        }
    }

    @Nested
    class OtherFormats {

        @ParameterizedTest
        @ValueSource(strings = {"gif", "png", "jpeg", "bmp"})
        void indexedSource_rotatesToEachOutputFormat(String outputFormat) {
            byte[] png = encode(paletteImage(20, 10, false), "png");

            RotateResult result = new ImageIORotator(extractor).rotate(png,
                    new RotateOption(RotateAngle.DEGREES_180, outputFormat, 0.95f));

            BufferedImage out = decode(result.data());
            assertEquals(20, out.getWidth());
            // GIF re-palettizes and JPEG is lossy; colors still land near the original
            Color c = new Color(out.getRGB(17, 5));
            assertTrue(Math.abs(c.getGreen() - OFF_CUBE.getGreen()) < 30, "green " + c);
        }

        @Test
        void gifSource_rotate_preservesColors() {
            byte[] gif = encode(paletteImage(20, 10, false), "gif");

            RotateResult result = new ImageIORotator(extractor).rotate(gif, RotateOption.of(RotateAngle.DEGREES_180));

            assertEquals("gif", result.metadata().format());
            BufferedImage out = decode(result.data());
            assertColor(OFF_CUBE, out.getRGB(17, 5));
            assertColor(OTHER, out.getRGB(2, 5));
        }

        @Test
        void binaryImage_rotate_staysBlackAndWhite() {
            BufferedImage bw = new BufferedImage(20, 10, BufferedImage.TYPE_BYTE_BINARY);
            for (int y = 0; y < 10; y++) {
                for (int x = 10; x < 20; x++) {
                    bw.setRGB(x, y, Color.WHITE.getRGB());
                }
            }
            byte[] png = encode(bw, "png");

            RotateResult result = new ImageIORotator(extractor).rotate(png, RotateOption.of(RotateAngle.DEGREES_180));

            BufferedImage out = decode(result.data());
            assertColor(Color.WHITE, out.getRGB(2, 5));
            assertColor(Color.BLACK, out.getRGB(17, 5));
        }

        @Test
        void rgbSource_typeUnchanged_regression() {
            BufferedImage rgb = new BufferedImage(20, 10, BufferedImage.TYPE_INT_RGB);
            rgb.setRGB(2, 5, OFF_CUBE.getRGB());
            byte[] png = encode(rgb, "png");

            ResizeResult result = new ImageIOResizer(extractor).resize(png, ResizeOption.exact(20, 10));
            assertColor(OFF_CUBE, decode(result.data()).getRGB(2, 5));
        }
    }

    @Nested
    class WorkingImageType {

        @Test
        void indexedWithoutAlpha_becomesRgb() {
            assertEquals(BufferedImage.TYPE_INT_RGB,
                    ImageIOUtils.workingImageType(paletteImage(4, 4, false)));
        }

        @Test
        void indexedWithAlpha_becomesArgb() {
            assertEquals(BufferedImage.TYPE_INT_ARGB,
                    ImageIOUtils.workingImageType(paletteImage(4, 4, true)));
        }

        @Test
        void binary_becomesRgb() {
            assertEquals(BufferedImage.TYPE_INT_RGB,
                    ImageIOUtils.workingImageType(new BufferedImage(4, 4, BufferedImage.TYPE_BYTE_BINARY)));
        }

        @ParameterizedTest
        @ValueSource(ints = {BufferedImage.TYPE_INT_RGB, BufferedImage.TYPE_INT_ARGB,
                BufferedImage.TYPE_3BYTE_BGR, BufferedImage.TYPE_4BYTE_ABGR, BufferedImage.TYPE_BYTE_GRAY})
        void directColorTypes_kept(int type) {
            assertEquals(type, ImageIOUtils.workingImageType(new BufferedImage(4, 4, type)));
        }
    }
}
