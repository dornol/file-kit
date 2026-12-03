package io.github.dornol.filekit.image;

import io.github.dornol.filekit.storage.FileStorageException;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ImageIOPlaceholderGeneratorTest {

    private final ImageIOPlaceholderGenerator generator = new ImageIOPlaceholderGenerator();

    private static byte[] encode(BufferedImage image, String format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(image, format, out)) {
            throw new IllegalStateException("no writer for " + format);
        }
        return out.toByteArray();
    }

    private static BufferedImage solid(int width, int height, Color color) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, width, height);
        g.dispose();
        return image;
    }

    @Nested
    class Placeholder {

        @Test
        void smallImage_blurHashMatchesReference() throws IOException {
            // Same pixels as BlurHashEncoderTest.gradient_4x3_matchesReference; images up to
            // SAMPLE_SIZE are not rescaled, so the hash must match the reference exactly.
            BufferedImage image = new BufferedImage(8, 6, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < 6; y++) {
                for (int x = 0; x < 8; x++) {
                    image.setRGB(x, y, (x * 32 << 16) | (y * 40 << 8) | ((x * y * 7) % 256));
                }
            }

            ImagePlaceholder placeholder = generator.generate(encode(image, "png"), PlaceholderOption.defaults());

            assertEquals("LjF=a431a{xtzDNNfQnPeof9fQf6", placeholder.blurHash());
            assertEquals(8, placeholder.width());
            assertEquals(6, placeholder.height());
        }

        @Test
        void solidImage_dominantColorIsThatColor() throws IOException {
            ImagePlaceholder placeholder = generator.generate(encode(solid(40, 30, new Color(200, 100, 50)), "png"));

            assertEquals("#c86432", placeholder.dominantColor());
            assertEquals(40, placeholder.width());
            assertEquals(30, placeholder.height());
            assertEquals(28, placeholder.blurHash().length(), "default 4x3 hash");
        }

        @Test
        void largeImage_reportsSourceDimensions_andIsSampled() throws IOException {
            ImagePlaceholder placeholder = generator.generate(encode(solid(1600, 900, Color.BLUE), "png"));

            assertEquals(1600, placeholder.width());
            assertEquals(900, placeholder.height());
            assertEquals("#0000ff", placeholder.dominantColor());
        }

        @Test
        void sampledHash_equalsHashOfSameImageAtSampleSize() throws IOException {
            // A solid image hashes identically at any size up to rounding; downsampling a
            // 640x480 image yields a 64x48 sample, so compare with a 64x48 original.
            Color color = new Color(10, 120, 230);
            String large = generator.generate(encode(solid(640, 480, color), "png")).blurHash();
            String atSampleSize = generator.generate(encode(solid(64, 48, color), "png")).blurHash();

            assertEquals(atSampleSize, large);
        }

        @Test
        void dominantColor_isTheLargestArea_notTheAverage() throws IOException {
            BufferedImage image = solid(100, 100, Color.RED);
            Graphics2D g = image.createGraphics();
            g.setColor(Color.BLUE);
            g.fillRect(70, 0, 30, 100); // 30% blue
            g.dispose();

            ImagePlaceholder placeholder = generator.generate(encode(image, "png"));

            assertEquals("#ff0000", placeholder.dominantColor());
        }

        @Test
        void transparentPixels_areIgnoredForDominantColor_andWhiteForBlurHash() throws IOException {
            BufferedImage image = new BufferedImage(20, 20, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = image.createGraphics();
            g.setColor(Color.GREEN);
            g.fillRect(0, 0, 5, 20); // 25% opaque green, the rest fully transparent
            g.dispose();

            ImagePlaceholder placeholder = generator.generate(encode(image, "png"));

            assertEquals("#00ff00", placeholder.dominantColor());
            // The transparent 75% is composited over white
            BufferedImage composited = solid(20, 20, Color.WHITE);
            Graphics2D cg = composited.createGraphics();
            cg.setColor(Color.GREEN);
            cg.fillRect(0, 0, 5, 20);
            cg.dispose();
            assertEquals(generator.generate(encode(composited, "png")).blurHash(), placeholder.blurHash());
        }

        @Test
        void fullyTransparentImage_isWhite() throws IOException {
            BufferedImage image = new BufferedImage(10, 10, BufferedImage.TYPE_INT_ARGB);

            ImagePlaceholder placeholder = generator.generate(encode(image, "png"));

            assertEquals("#ffffff", placeholder.dominantColor());
            assertEquals(generator.generate(encode(solid(10, 10, Color.WHITE), "png")).blurHash(),
                    placeholder.blurHash());
        }

        @Test
        void semiTransparentPixels_areBlendedOverWhite() throws IOException {
            BufferedImage image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
            image.setRGB(0, 0, 0x80000000); // black at alpha 128

            ImagePlaceholder placeholder = generator.generate(encode(image, "png"), new PlaceholderOption(1, 1));

            assertEquals("#000000", placeholder.dominantColor(), "alpha 128 counts as opaque enough");
            // 0 * 128 + 255 * 127 over 255 rounds to 127 per channel
            assertEquals(BlurHashEncoder.encode(new int[]{0x7F7F7F}, 1, 1, 1, 1), placeholder.blurHash());
        }

        @Test
        void componentsOption_setsHashLength() throws IOException {
            byte[] bytes = encode(solid(30, 30, Color.GRAY), "png");

            assertEquals(6, generator.generate(bytes, new PlaceholderOption(1, 1)).blurHash().length());
            assertEquals(4 + 2 * 3 * 4, generator.generate(bytes, new PlaceholderOption(3, 4)).blurHash().length());
            assertEquals(4 + 2 * 81, generator.generate(bytes, new PlaceholderOption(9, 9)).blurHash().length());
        }

        @Test
        void differentImages_differentHashes() throws IOException {
            String red = generator.generate(encode(solid(20, 20, Color.RED), "png")).blurHash();
            String blue = generator.generate(encode(solid(20, 20, Color.BLUE), "png")).blurHash();

            assertNotEquals(red, blue);
        }

        @Test
        void jpegInput_isSupported() throws IOException {
            ImagePlaceholder placeholder = generator.generate(encode(solid(50, 50, new Color(0, 128, 0)), "jpg"));

            // JPEG is lossy; the 4-bit bucket still averages to (close to) the source color
            int rgb = Integer.parseInt(placeholder.dominantColor().substring(1), 16);
            assertEquals(0, (rgb >> 16) & 0xFF, 3);
            assertEquals(128, (rgb >> 8) & 0xFF, 3);
            assertEquals(0, rgb & 0xFF, 3);
        }

        @Test
        void indexedGif_isSupported() throws IOException {
            BufferedImage indexed = new BufferedImage(16, 16, BufferedImage.TYPE_BYTE_INDEXED);
            Graphics2D g = indexed.createGraphics();
            g.setColor(Color.RED);
            g.fillRect(0, 0, 16, 16);
            g.dispose();

            assertEquals("#ff0000", generator.generate(encode(indexed, "gif")).dominantColor());
        }

        @Test
        void extremeAspectRatio_keepsAtLeastOnePixel() throws IOException {
            ImagePlaceholder placeholder = generator.generate(encode(solid(2000, 1, Color.RED), "png"));

            assertEquals(2000, placeholder.width());
            assertEquals("#ff0000", placeholder.dominantColor());
        }
    }

    @Nested
    class Errors {

        @Test
        void notAnImage_throwsImageProcessingFailed() {
            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> generator.generate("not an image".getBytes()));

            assertEquals(FileStorageException.IMAGE_PROCESSING_FAILED, e.getMessageKey());
        }

        @Test
        void overPixelLimit_throwsImageTooLarge() throws IOException {
            byte[] bytes = encode(solid(100, 100, Color.RED), "png");
            ImageIOPlaceholderGenerator limited = new ImageIOPlaceholderGenerator(100 * 100 - 1);

            FileStorageException e = assertThrows(FileStorageException.class, () -> limited.generate(bytes));

            assertEquals(FileStorageException.IMAGE_TOO_LARGE, e.getMessageKey());
        }

        @Test
        void atPixelLimit_isProcessed() throws IOException {
            byte[] bytes = encode(solid(100, 100, Color.RED), "png");

            assertEquals("#ff0000", new ImageIOPlaceholderGenerator(100 * 100).generate(bytes).dominantColor());
        }

        @Test
        void nonPositiveLimit_isRejected() {
            assertThrows(IllegalArgumentException.class, () -> new ImageIOPlaceholderGenerator(0));
            assertThrows(IllegalArgumentException.class, () -> new ImageIOPlaceholderGenerator(-1));
        }
    }

    @Nested
    class DominantColor {

        @Test
        void emptyInput_isWhite() {
            assertEquals("#ffffff", ImageIOPlaceholderGenerator.dominantColor(new int[0]));
        }

        @Test
        void averagesWithinTheWinningBucket() {
            // 0x10..0x1F share a bucket; the average of 0x10 and 0x1E is 0x17
            int[] pixels = {0xFF100000, 0xFF1E0000, 0xFF0000FF};

            assertEquals("#170000", ImageIOPlaceholderGenerator.dominantColor(pixels));
        }

        @Test
        void tie_goesToTheBucketThatReachedTheTopCountFirst() {
            // Both end with 2 pixels; red reaches 2 before green does.
            int[] pixels = {0xFF00FF00, 0xFFFF0000, 0xFFFF0000, 0xFF00FF00};

            assertEquals("#ff0000", ImageIOPlaceholderGenerator.dominantColor(pixels));
        }

        @Test
        void alphaThreshold_is128() {
            assertEquals("#ffffff", ImageIOPlaceholderGenerator.dominantColor(new int[]{0x7FFF0000}));
            assertEquals("#ff0000", ImageIOPlaceholderGenerator.dominantColor(new int[]{0x80FF0000}));
        }
    }
}
