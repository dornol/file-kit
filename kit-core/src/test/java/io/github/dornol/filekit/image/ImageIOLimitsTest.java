package io.github.dornol.filekit.image;

import io.github.dornol.filekit.storage.FileStorageException;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.zip.CRC32;

import static io.github.dornol.filekit.image.ImageIOMetadataExtractorTest.createTestImage;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Decompression-bomb protection: images whose header declares more pixels than
 * the limit must be rejected with {@link FileStorageException#IMAGE_TOO_LARGE}
 * before any pixel data is decoded.
 */
class ImageIOLimitsTest {

    /**
     * A tiny PNG (a few dozen bytes) whose IHDR claims {@code width x height}.
     * Decoding it for real would need gigabytes of heap; the pixel data is
     * actually just one pixel, so reaching the decoder would also fail.
     */
    static byte[] pngBomb(int width, int height) throws IOException {
        byte[] png = createTestImage(1, 1, "png");
        // Layout: 8-byte signature, IHDR length(4) @8, type(4) @12, data(13) @16, CRC(4) @29
        ByteBuffer buf = ByteBuffer.wrap(png);
        buf.putInt(16, width);
        buf.putInt(20, height);
        CRC32 crc = new CRC32();
        crc.update(png, 12, 4 + 13);
        buf.putInt(29, (int) crc.getValue());
        return png;
    }

    /** Every decoding operation, built with the given pixel limit. */
    static Stream<Function<Long, Function<byte[], Object>>> operations() {
        ImageIOMetadataExtractor ex = new ImageIOMetadataExtractor();
        return Stream.of(
                max -> img -> new ImageIOResizer(ex, max).resize(img, ResizeOption.fit(10, 10)),
                max -> img -> new ImageIOWatermarker(ex, max).apply(img,
                        WatermarkOption.text("wm", WatermarkPosition.CENTER, 0.5f)),
                max -> img -> new ImageIORotator(ex, max).rotate(img, RotateOption.of(RotateAngle.DEGREES_90)),
                max -> img -> new ImageIOCropper(ex, max).crop(img, CropOption.of(0, 0, 1, 1)),
                max -> img -> new ImageIOExifStripper(ex, max).strip(img),
                max -> img -> new ImageIOFormatConverter(max).convert(img, ConvertOption.of("png"))
        );
    }

    /** Same operations with their default (no-limit-argument) constructors. */
    static Stream<Function<byte[], Object>> defaultOperations() {
        return Stream.of(
                img -> new ImageIOResizer().resize(img, ResizeOption.fit(10, 10)),
                img -> new ImageIOWatermarker().apply(img,
                        WatermarkOption.text("wm", WatermarkPosition.CENTER, 0.5f)),
                img -> new ImageIORotator().rotate(img, RotateOption.of(RotateAngle.DEGREES_90)),
                img -> new ImageIOCropper().crop(img, CropOption.of(0, 0, 1, 1)),
                img -> new ImageIOExifStripper().strip(img),
                img -> new ImageIOFormatConverter().convert(img, ConvertOption.of("png")),
                img -> new DefaultThumbnailGenerator(new ImageIOResizer()).generate(img, ThumbnailOption.ofSize(10))
        );
    }

    @Nested
    class DecompressionBomb {

        @ParameterizedTest
        @MethodSource("io.github.dornol.filekit.image.ImageIOLimitsTest#defaultOperations")
        void defaultLimit_rejectsBombBeforeDecoding(Function<byte[], Object> op) throws IOException {
            // 50000 x 50000 = 2.5 gigapixels (~10 GB as ARGB), file is under 100 bytes
            byte[] bomb = pngBomb(50_000, 50_000);
            assertTrue(bomb.length < 200);

            FileStorageException ex = assertThrows(FileStorageException.class, () -> op.apply(bomb));
            assertEquals(FileStorageException.IMAGE_TOO_LARGE, ex.getMessageKey());
            assertTrue(ex.getMessage().contains("50000x50000"));
        }

        @Test
        void maxIntDimensions_noOverflow_rejected() throws IOException {
            byte[] bomb = pngBomb(Integer.MAX_VALUE, Integer.MAX_VALUE);

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> new ImageIOResizer().resize(bomb, ResizeOption.fit(10, 10)));
            assertEquals(FileStorageException.IMAGE_TOO_LARGE, ex.getMessageKey());
        }

        @Test
        void bombAsWatermarkOverlay_rejected() throws IOException {
            byte[] base = createTestImage(50, 50, "png");
            byte[] overlayBomb = pngBomb(50_000, 50_000);

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> new ImageIOWatermarker().apply(base,
                            WatermarkOption.image(overlayBomb, WatermarkPosition.CENTER, 0.5f)));
            assertEquals(FileStorageException.IMAGE_TOO_LARGE, ex.getMessageKey());
        }

        @Test
        void headerWithinLimitButCorruptData_isProcessingFailure_notRawException() throws IOException {
            // Claims 4x4 (within limit) but only carries data for 1 pixel.
            byte[] corrupt = pngBomb(4, 4);

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> new ImageIOResizer().resize(corrupt, ResizeOption.fit(2, 2)));
            assertEquals(FileStorageException.IMAGE_PROCESSING_FAILED, ex.getMessageKey());
        }
    }

    @Nested
    class CustomLimit {

        @ParameterizedTest
        @MethodSource("io.github.dornol.filekit.image.ImageIOLimitsTest#operations")
        void justAboveLimit_rejected(Function<Long, Function<byte[], Object>> op) throws IOException {
            byte[] image = createTestImage(100, 100, "png"); // 10,000 px

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> op.apply(9_999L).apply(image));
            assertEquals(FileStorageException.IMAGE_TOO_LARGE, ex.getMessageKey());
        }

        @ParameterizedTest
        @MethodSource("io.github.dornol.filekit.image.ImageIOLimitsTest#operations")
        void exactlyAtLimit_allowed(Function<Long, Function<byte[], Object>> op) throws IOException {
            byte[] image = createTestImage(100, 100, "png");

            assertNotNull(op.apply(10_000L).apply(image));
        }

        @Test
        void overlayAboveCustomLimit_rejected_evenIfBaseFits() throws IOException {
            byte[] base = createTestImage(10, 10, "png");       // 100 px
            byte[] overlay = createTestImage(20, 20, "png");    // 400 px

            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> new ImageIOWatermarker(new ImageIOMetadataExtractor(), 200)
                            .apply(base, WatermarkOption.image(overlay, WatermarkPosition.CENTER, 0.5f)));
            assertEquals(FileStorageException.IMAGE_TOO_LARGE, ex.getMessageKey());
        }

        @Test
        void regularImage_worksWithDefaultLimit() throws IOException {
            byte[] image = createTestImage(800, 600, "png");

            ResizeResult result = new ImageIOResizer().resize(image, ResizeOption.fit(400, 400));
            assertEquals(400, result.metadata().width());
        }
    }

    @Nested
    class Validation {

        @ParameterizedTest
        @ValueSource(longs = {0, -1, Long.MIN_VALUE})
        void nonPositiveLimit_rejectedByEveryConstructor(long max) {
            ImageIOMetadataExtractor ex = new ImageIOMetadataExtractor();
            for (Runnable ctor : Arrays.<Runnable>asList(
                    () -> new ImageIOResizer(ex, max),
                    () -> new ImageIOWatermarker(ex, max),
                    () -> new ImageIORotator(ex, max),
                    () -> new ImageIOCropper(ex, max),
                    () -> new ImageIOExifStripper(ex, max),
                    () -> new ImageIOFormatConverter(max))) {
                assertThrows(IllegalArgumentException.class, ctor::run);
            }
        }

        @Test
        void checkPixelLimit_boundaries() {
            ImageIOUtils.checkPixelLimit(10, 10, 100); // exactly at limit: ok
            FileStorageException over = assertThrows(FileStorageException.class,
                    () -> ImageIOUtils.checkPixelLimit(10, 11, 100));
            assertEquals(FileStorageException.IMAGE_TOO_LARGE, over.getMessageKey());
        }

        @ParameterizedTest
        @ValueSource(ints = {0, -1})
        void checkPixelLimit_nonPositiveDimensions_processingFailed(int dim) {
            FileStorageException ex = assertThrows(FileStorageException.class,
                    () -> ImageIOUtils.checkPixelLimit(dim, 10, 100));
            assertEquals(FileStorageException.IMAGE_PROCESSING_FAILED, ex.getMessageKey());
        }

        @Test
        void defaultLimit_is100Megapixels() {
            assertEquals(100_000_000L, ImageIOLimits.DEFAULT_MAX_PIXELS);
        }
    }
}
