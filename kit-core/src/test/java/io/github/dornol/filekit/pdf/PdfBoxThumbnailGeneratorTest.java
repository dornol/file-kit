package io.github.dornol.filekit.pdf;

import io.github.dornol.filekit.image.ResizeResult;
import io.github.dornol.filekit.image.ThumbnailOption;
import io.github.dornol.filekit.storage.FileStorageException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PdfBoxThumbnailGeneratorTest {

    private final PdfBoxThumbnailGenerator generator = new PdfBoxThumbnailGenerator();

    /** A page whose whole area is filled with one color. */
    private record PageSpec(PDRectangle size, Color fill, int rotation) {
        PageSpec(PDRectangle size, Color fill) {
            this(size, fill, 0);
        }
    }

    private static byte[] pdf(PageSpec... pages) throws IOException {
        try (PDDocument document = new PDDocument()) {
            for (PageSpec spec : pages) {
                PDPage page = new PDPage(spec.size());
                page.setRotation(spec.rotation());
                document.addPage(page);
                if (spec.fill() != null) {
                    try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                        content.setNonStrokingColor(spec.fill());
                        content.addRect(0, 0, spec.size().getWidth(), spec.size().getHeight());
                        content.fill();
                    }
                }
            }
            return save(document);
        }
    }

    private static byte[] save(PDDocument document) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        document.save(out);
        return out.toByteArray();
    }

    private static BufferedImage decode(ResizeResult result) throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(result.data()));
        assertTrue(image != null, "thumbnail must be a decodable image");
        assertEquals(image.getWidth(), result.metadata().width());
        assertEquals(image.getHeight(), result.metadata().height());
        return image;
    }

    private static void assertColorNear(Color expected, int rgb) {
        Color actual = new Color(rgb);
        int tolerance = 12; // JPEG output is lossy
        assertTrue(Math.abs(expected.getRed() - actual.getRed()) <= tolerance
                        && Math.abs(expected.getGreen() - actual.getGreen()) <= tolerance
                        && Math.abs(expected.getBlue() - actual.getBlue()) <= tolerance,
                "expected " + expected + " but was " + actual);
    }

    @Nested
    class Rendering {

        @Test
        void firstPage_defaultsToPng_longerSideIsMaxDimension() throws IOException {
            byte[] bytes = pdf(new PageSpec(PDRectangle.A4, Color.RED));

            ResizeResult result = generator.generate(bytes, ThumbnailOption.defaults());

            assertEquals("png", result.metadata().format());
            // A4 is 595.28 x 841.89 pt: height becomes 200, width floor(595.28 * 200 / 841.89) = 141
            assertEquals(141, result.metadata().width());
            assertEquals(200, result.metadata().height());
            BufferedImage image = decode(result);
            assertColorNear(Color.RED, image.getRGB(70, 100));
            byte[] pngSignature = {(byte) 0x89, 'P', 'N', 'G'};
            byte[] head = new byte[4];
            System.arraycopy(result.data(), 0, head, 0, 4);
            assertArrayEquals(pngSignature, head);
        }

        @Test
        void landscapePage_widthIsMaxDimension() throws IOException {
            PDRectangle landscape = new PDRectangle(800, 400);
            byte[] bytes = pdf(new PageSpec(landscape, Color.BLUE));

            ResizeResult result = generator.generate(bytes, ThumbnailOption.ofSize(100));

            assertEquals(100, result.metadata().width());
            assertEquals(50, result.metadata().height());
            assertColorNear(Color.BLUE, decode(result).getRGB(50, 25));
        }

        @Test
        void rotatedPage_dimensionsAreSwapped() throws IOException {
            PDRectangle portrait = new PDRectangle(400, 800);
            byte[] bytes = pdf(new PageSpec(portrait, Color.GREEN, 90));

            ResizeResult result = generator.generate(bytes, ThumbnailOption.ofSize(100));

            assertEquals(100, result.metadata().width());
            assertEquals(50, result.metadata().height());
            decode(result);
        }

        @Test
        void rotation270_dimensionsAreSwapped() throws IOException {
            byte[] bytes = pdf(new PageSpec(new PDRectangle(400, 800), Color.GREEN, 270));

            ResizeResult result = generator.generate(bytes, ThumbnailOption.ofSize(100));

            assertEquals(100, result.metadata().width());
            assertEquals(50, result.metadata().height());
        }

        @Test
        void rotation180_keepsDimensions() throws IOException {
            byte[] bytes = pdf(new PageSpec(new PDRectangle(400, 800), Color.GREEN, 180));

            ResizeResult result = generator.generate(bytes, ThumbnailOption.ofSize(100));

            assertEquals(50, result.metadata().width());
            assertEquals(100, result.metadata().height());
        }

        @Test
        void selectsRequestedPage() throws IOException {
            byte[] bytes = pdf(
                    new PageSpec(PDRectangle.A4, Color.RED),
                    new PageSpec(new PDRectangle(300, 300), Color.BLUE),
                    new PageSpec(PDRectangle.A4, Color.GREEN));

            ResizeResult second = generator.generate(bytes, 1, ThumbnailOption.ofSize(60));
            ResizeResult third = generator.generate(bytes, 2, ThumbnailOption.ofSize(60));

            assertEquals(60, second.metadata().width());
            assertEquals(60, second.metadata().height());
            assertColorNear(Color.BLUE, decode(second).getRGB(30, 30));
            assertColorNear(Color.GREEN, decode(third).getRGB(20, 30));
        }

        @Test
        void blankPage_rendersWhite() throws IOException {
            byte[] bytes = pdf(new PageSpec(PDRectangle.LETTER, null));

            BufferedImage image = decode(generator.generate(bytes, ThumbnailOption.ofSize(50)));

            assertColorNear(Color.WHITE, image.getRGB(10, 10));
        }

        @Test
        void jpegOutput_honorsFormatAndQuality() throws IOException {
            byte[] bytes = pdf(new PageSpec(PDRectangle.A4, Color.RED));

            ResizeResult low = generator.generate(bytes, new ThumbnailOption(300, "jpeg", 0.05f));
            ResizeResult high = generator.generate(bytes, new ThumbnailOption(300, "jpeg", 1.0f));

            assertEquals("jpeg", low.metadata().format());
            assertEquals((byte) 0xFF, low.data()[0]);
            assertEquals((byte) 0xD8, low.data()[1]);
            assertTrue(low.data().length < high.data().length,
                    "lower quality should produce smaller output");
            assertColorNear(Color.RED, decode(high).getRGB(100, 150));
        }

        @Test
        void tinyPage_largerSideStillReachesMaxDimension() throws IOException {
            byte[] bytes = pdf(new PageSpec(new PDRectangle(10, 20), Color.RED));

            ResizeResult result = generator.generate(bytes, ThumbnailOption.ofSize(400));

            assertEquals(200, result.metadata().width());
            assertEquals(400, result.metadata().height());
        }

        @Test
        void extremeAspectRatio_keepsAtLeastOnePixel() throws IOException {
            byte[] bytes = pdf(new PageSpec(new PDRectangle(10_000, 1), Color.RED));

            ResizeResult result = generator.generate(bytes, ThumbnailOption.ofSize(100));

            assertEquals(100, result.metadata().width());
            assertEquals(1, result.metadata().height());
        }

        @Test
        void usesCropBox() throws IOException {
            try (PDDocument document = new PDDocument()) {
                PDPage page = new PDPage(PDRectangle.A4);
                page.setCropBox(new PDRectangle(0, 0, 200, 100));
                document.addPage(page);
                byte[] bytes = save(document);

                ResizeResult result = generator.generate(bytes, ThumbnailOption.ofSize(100));

                assertEquals(100, result.metadata().width());
                assertEquals(50, result.metadata().height());
            }
        }

        @Test
        void ownerPasswordOnlyPdf_isRendered() throws IOException {
            try (PDDocument document = new PDDocument()) {
                document.addPage(new PDPage(PDRectangle.A4));
                document.protect(new StandardProtectionPolicy("owner", "", new AccessPermission()));
                byte[] bytes = save(document);

                ResizeResult result = generator.generate(bytes, ThumbnailOption.defaults());

                assertEquals(200, result.metadata().height());
            }
        }
    }

    @Nested
    class Streams {

        @Test
        void inputStream_firstPage() throws IOException {
            byte[] bytes = pdf(new PageSpec(PDRectangle.A4, Color.RED));

            ResizeResult result = generator.generate(new ByteArrayInputStream(bytes), ThumbnailOption.defaults());

            assertEquals(141, result.metadata().width());
            assertEquals(200, result.metadata().height());
        }

        @Test
        void inputStream_selectsPage() throws IOException {
            byte[] bytes = pdf(
                    new PageSpec(PDRectangle.A4, Color.RED),
                    new PageSpec(new PDRectangle(300, 300), Color.BLUE));

            ResizeResult result = generator.generate(new ByteArrayInputStream(bytes), 1, ThumbnailOption.ofSize(40));

            assertEquals(40, result.metadata().width());
            assertColorNear(Color.BLUE, decode(result).getRGB(20, 20));
        }

        @Test
        void inputStreamReadFailure_throwsPdfProcessingFailed() {
            IOException cause = new IOException("boom");
            InputStream failing = new InputStream() {
                @Override
                public int read() throws IOException {
                    throw cause;
                }
            };

            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> generator.generate(failing, ThumbnailOption.defaults()));

            assertEquals(FileStorageException.PDF_PROCESSING_FAILED, e.getMessageKey());
            assertEquals(cause, e.getCause());
        }
    }

    @Nested
    class Errors {

        @Test
        void negativePageIndex_throwsIllegalArgument() throws IOException {
            byte[] bytes = pdf(new PageSpec(PDRectangle.A4, null));

            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> generator.generate(bytes, -1, ThumbnailOption.defaults()));

            assertTrue(e.getMessage().contains("-1"));
        }

        @Test
        void pageIndexOutOfRange_throwsPdfProcessingFailed() throws IOException {
            byte[] bytes = pdf(new PageSpec(PDRectangle.A4, null), new PageSpec(PDRectangle.A4, null));

            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> generator.generate(bytes, 2, ThumbnailOption.defaults()));

            assertEquals(FileStorageException.PDF_PROCESSING_FAILED, e.getMessageKey());
            assertTrue(e.getMessage().contains("2 page(s)"), e.getMessage());
        }

        @Test
        void emptyDocument_throwsPdfProcessingFailed() throws IOException {
            byte[] bytes;
            try (PDDocument document = new PDDocument()) {
                bytes = save(document);
            }

            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> generator.generate(bytes, ThumbnailOption.defaults()));

            assertEquals(FileStorageException.PDF_PROCESSING_FAILED, e.getMessageKey());
        }

        @Test
        void notAPdf_throwsPdfProcessingFailed() {
            byte[] garbage = "this is not a pdf".getBytes();

            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> generator.generate(garbage, ThumbnailOption.defaults()));

            assertEquals(FileStorageException.PDF_PROCESSING_FAILED, e.getMessageKey());
            assertInstanceOf(IOException.class, e.getCause());
        }

        @Test
        void emptyBytes_throwsPdfProcessingFailed() {
            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> generator.generate(new byte[0], ThumbnailOption.defaults()));

            assertEquals(FileStorageException.PDF_PROCESSING_FAILED, e.getMessageKey());
        }

        @Test
        void userPasswordPdf_throwsPdfProcessingFailed() throws IOException {
            byte[] bytes;
            try (PDDocument document = new PDDocument()) {
                document.addPage(new PDPage(PDRectangle.A4));
                document.protect(new StandardProtectionPolicy("owner", "user", new AccessPermission()));
                bytes = save(document);
            }

            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> generator.generate(bytes, ThumbnailOption.defaults()));

            assertEquals(FileStorageException.PDF_PROCESSING_FAILED, e.getMessageKey());
        }

        @Test
        void unknownOutputFormat_throwsPdfProcessingFailed() throws IOException {
            byte[] bytes = pdf(new PageSpec(PDRectangle.A4, null));

            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> generator.generate(bytes, new ThumbnailOption(100, "no-such-format", 0.8f)));

            assertEquals(FileStorageException.PDF_PROCESSING_FAILED, e.getMessageKey());
            assertTrue(e.getMessage().contains("no-such-format"));
        }

        @Test
        void zeroSizedCropBox_throwsPdfProcessingFailed() throws IOException {
            byte[] bytes;
            try (PDDocument document = new PDDocument()) {
                PDPage page = new PDPage(PDRectangle.A4);
                page.setCropBox(new PDRectangle(0, 0, 0, 100));
                document.addPage(page);
                bytes = save(document);
            }

            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> generator.generate(bytes, ThumbnailOption.defaults()));

            assertEquals(FileStorageException.PDF_PROCESSING_FAILED, e.getMessageKey());
            assertTrue(e.getMessage().contains("Invalid page size"), e.getMessage());
        }
    }

    @Nested
    class EdgeCases {

        @Test
        void zeroHeightCropBox_throwsPdfProcessingFailed() throws IOException {
            byte[] bytes;
            try (PDDocument document = new PDDocument()) {
                PDPage page = new PDPage(PDRectangle.A4);
                page.setCropBox(new PDRectangle(0, 0, 100, 0));
                document.addPage(page);
                bytes = save(document);
            }

            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> generator.generate(bytes, ThumbnailOption.defaults()));

            assertEquals(FileStorageException.PDF_PROCESSING_FAILED, e.getMessageKey());
        }

        @Test
        void inputStream_isNotClosed() throws IOException {
            byte[] bytes = pdf(new PageSpec(PDRectangle.A4, Color.RED));
            boolean[] closed = {false};
            InputStream in = new ByteArrayInputStream(bytes) {
                @Override
                public void close() throws IOException {
                    closed[0] = true;
                    super.close();
                }
            };

            generator.generate(in, ThumbnailOption.defaults());

            assertFalse(closed[0], "the caller owns the stream");
        }

        @Test
        void bmpOutput_isSupported() throws IOException {
            byte[] bytes = pdf(new PageSpec(new PDRectangle(100, 50), Color.BLUE));

            ResizeResult result = generator.generate(bytes, new ThumbnailOption(40, "bmp", 0.5f));

            assertEquals("bmp", result.metadata().format());
            assertEquals('B', result.data()[0]);
            assertEquals('M', result.data()[1]);
            assertColorNear(Color.BLUE, decode(result).getRGB(20, 10));
        }

        @Test
        void sameGenerator_isSafeAcrossThreads() throws Exception {
            byte[] red = pdf(new PageSpec(PDRectangle.A4, Color.RED));
            byte[] blue = pdf(new PageSpec(new PDRectangle(300, 300), Color.BLUE));
            ExecutorService pool = Executors.newFixedThreadPool(4);
            try {
                List<Future<ResizeResult>> futures = new ArrayList<>();
                for (int i = 0; i < 16; i++) {
                    byte[] input = i % 2 == 0 ? red : blue;
                    futures.add(pool.submit(() -> generator.generate(input, ThumbnailOption.ofSize(50))));
                }
                for (int i = 0; i < futures.size(); i++) {
                    ResizeResult result = futures.get(i).get();
                    assertColorNear(i % 2 == 0 ? Color.RED : Color.BLUE, decode(result).getRGB(20, 20));
                }
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Nested
    class PixelLimit {

        @Test
        void thumbnailOverLimit_throwsImageTooLarge_beforeRendering() throws IOException {
            byte[] bytes = pdf(new PageSpec(new PDRectangle(100, 100), Color.RED));
            PdfBoxThumbnailGenerator limited = new PdfBoxThumbnailGenerator(99 * 99);

            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> limited.generate(bytes, ThumbnailOption.ofSize(100)));

            assertEquals(FileStorageException.IMAGE_TOO_LARGE, e.getMessageKey());
            assertTrue(e.getMessage().contains("100x100"), e.getMessage());
        }

        @Test
        void thumbnailAtLimit_isRendered() throws IOException {
            byte[] bytes = pdf(new PageSpec(new PDRectangle(100, 100), Color.RED));
            PdfBoxThumbnailGenerator limited = new PdfBoxThumbnailGenerator(100 * 100);

            ResizeResult result = limited.generate(bytes, ThumbnailOption.ofSize(100));

            assertEquals(100, result.metadata().width());
            assertEquals(100, result.metadata().height());
        }

        @Test
        void hugeMaxDimension_isRejectedByDefaultLimit() throws IOException {
            byte[] bytes = pdf(new PageSpec(new PDRectangle(100, 100), null));

            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> generator.generate(bytes, ThumbnailOption.ofSize(1_000_000)));

            assertEquals(FileStorageException.IMAGE_TOO_LARGE, e.getMessageKey());
        }

        @Test
        void nonPositiveLimit_isRejected() {
            for (long limit : List.of(0L, -1L)) {
                assertThrows(IllegalArgumentException.class, () -> new PdfBoxThumbnailGenerator(limit));
            }
        }
    }
}
