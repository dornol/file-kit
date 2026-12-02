package io.github.dornol.filekit.validator;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class DefaultMediaTypeDetectorTest {

    private final DefaultMediaTypeDetector detector = new DefaultMediaTypeDetector();

    @Test
    void detectFromFilename_jpeg() throws IOException {
        String result = detector.detect("photo.jpg", null);
        assertEquals("image/jpeg", result);
    }

    @Test
    void detectFromFilename_png() throws IOException {
        String result = detector.detect("image.png", null);
        assertEquals("image/png", result);
    }

    @Test
    void detectFromStream_png() throws IOException {
        // PNG magic bytes
        byte[] pngHeader = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        InputStream stream = new ByteArrayInputStream(pngHeader);

        String result = detector.detect(null, stream);
        assertEquals("image/png", result);
    }

    @Test
    void detectFromStream_gif() throws IOException {
        // GIF89a magic bytes
        byte[] gifHeader = {0x47, 0x49, 0x46, 0x38, 0x39, 0x61};
        InputStream stream = new ByteArrayInputStream(gifHeader);

        String result = detector.detect(null, stream);
        assertEquals("image/gif", result);
    }

    @Test
    void detectFallbackToOctetStream_unknownContent() throws IOException {
        byte[] unknown = {0x00, 0x01, 0x02, 0x03};
        InputStream stream = new ByteArrayInputStream(unknown);

        String result = detector.detect(null, stream);
        assertEquals("application/octet-stream", result);
    }

    @Test
    void detectFallbackToOctetStream_bothNull() throws IOException {
        String result = detector.detect(null, null);
        assertEquals("application/octet-stream", result);
    }

    @Test
    void detectStreamTakesPriorityOverFilename() throws IOException {
        // PNG magic bytes but filename says .jpg
        byte[] pngHeader = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        InputStream stream = new ByteArrayInputStream(pngHeader);

        String result = detector.detect("photo.jpg", stream);
        // Stream detection should take priority
        assertEquals("image/png", result);
    }

    @Test
    void detectFromFilename_whenStreamDetectionFails() throws IOException {
        byte[] unknown = {0x00, 0x01, 0x02};
        InputStream stream = new ByteArrayInputStream(unknown);

        String result = detector.detect("document.pdf", stream);
        // Stream fails, falls back to filename
        assertEquals("application/pdf", result);
    }

    @Test
    void detectEmptyStream_fallsBackToFilename() throws IOException {
        InputStream emptyStream = new ByteArrayInputStream(new byte[0]);

        String result = detector.detect("photo.jpg", emptyStream);
        assertEquals("image/jpeg", result);
    }


    // ── Regression: BMP false positives / ISO base media brands ──

    @Test
    void textFileStartingWithBM_isNotBmp_fallsBackToFilename() throws IOException {
        byte[] text = "BMW quarterly report\nRevenue up.".getBytes(StandardCharsets.UTF_8);

        String result = detector.detect("report.txt", new ByteArrayInputStream(text));
        assertEquals("text/plain", result);
    }

    @Test
    void realBmp_stillDetected() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(4, 4,
                BufferedImage.TYPE_INT_RGB), "bmp", out);

        assertEquals("image/bmp", detector.detect(null, new ByteArrayInputStream(out.toByteArray())));
    }

    @Test
    void heicPhoto_detectedAsImageHeic_notVideo() throws IOException {
        byte[] heic = {0, 0, 0, 0x18, 'f', 't', 'y', 'p', 'h', 'e', 'i', 'c', 0, 0, 0, 0,
                'm', 'i', 'f', '1', 'h', 'e', 'i', 'c'};

        assertEquals("image/heic", detector.detect("IMG_0001.HEIC", new ByteArrayInputStream(heic)));
    }

    @Test
    void m4aAudio_detectedAsAudioMp4() throws IOException {
        byte[] m4a = {0, 0, 0, 0x20, 'f', 't', 'y', 'p', 'M', '4', 'A', ' ', 0, 0, 0, 0};

        assertEquals("audio/mp4", detector.detect("song.m4a", new ByteArrayInputStream(m4a)));
    }

    @Test
    void streamPositionPreserved_afterLongerHeaderSniff() throws IOException {
        // The detector now peeks 32 bytes; a mark-supporting stream must be reset.
        byte[] data = new byte[64];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) i;
        }
        ByteArrayInputStream in = new ByteArrayInputStream(data);

        detector.detect(null, in);
        assertEquals(0, in.read());
    }
}
