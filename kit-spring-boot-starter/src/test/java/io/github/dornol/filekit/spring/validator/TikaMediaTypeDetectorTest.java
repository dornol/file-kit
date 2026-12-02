package io.github.dornol.filekit.spring.validator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class TikaMediaTypeDetectorTest {

    private final TikaMediaTypeDetector detector = new TikaMediaTypeDetector();

    @Test
    void detectPng_fromMagicBytes() throws IOException {
        byte[] pngHeader = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        InputStream stream = new ByteArrayInputStream(pngHeader);

        String result = detector.detect("image.png", stream);
        assertEquals("image/png", result);
    }

    @Test
    void detectJpeg_fromMagicBytes() throws IOException {
        byte[] jpegHeader = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
        InputStream stream = new ByteArrayInputStream(jpegHeader);

        String result = detector.detect("photo.jpg", stream);
        assertEquals("image/jpeg", result);
    }

    @Test
    void detectGif_fromMagicBytes() throws IOException {
        byte[] gifHeader = {0x47, 0x49, 0x46, 0x38, 0x39, 0x61};
        InputStream stream = new ByteArrayInputStream(gifHeader);

        String result = detector.detect("image.gif", stream);
        assertEquals("image/gif", result);
    }

    @Test
    void detectPdf_fromMagicBytes() throws IOException {
        byte[] pdfHeader = "%PDF-1.4".getBytes();
        InputStream stream = new ByteArrayInputStream(pdfHeader);

        String result = detector.detect("document.pdf", stream);
        assertEquals("application/pdf", result);
    }

    @Test
    void detectFromFilename_whenStreamIsNull() throws IOException {
        String result = detector.detect("photo.jpg", null);
        assertEquals("image/jpeg", result);
    }

    @Test
    void detectOctetStream_whenUnknown() throws IOException {
        byte[] unknown = {0x00, 0x01, 0x02, 0x03};
        InputStream stream = new ByteArrayInputStream(unknown);

        String result = detector.detect(null, stream);
        assertEquals("application/octet-stream", result);
    }

    @Test
    void detectFromContent_overridesFilenameExtension() throws IOException {
        // PNG content but .jpg extension - Tika should detect actual content
        byte[] pngHeader = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        InputStream stream = new ByteArrayInputStream(pngHeader);

        String result = detector.detect("fake.jpg", stream);
        assertEquals("image/png", result);
    }


    // ── Name must not vouch for signature formats the content lacks ──

    private static byte[] randomBytes() {
        byte[] b = new byte[64];
        new Random(1).nextBytes(b);
        b[0] = 1;
        return b;
    }

    @ParameterizedTest
    @ValueSource(strings = {"evil.png", "evil.jpg", "evil.pdf", "evil.gif", "evil.zip"})
    void unrecognizedContent_namedAsSignatureFormat_isOctetStream(String filename) throws IOException {
        assertEquals("application/octet-stream",
                detector.detect(filename, new ByteArrayInputStream(randomBytes())));
    }

    @Test
    void executableNamedPng_detectedAsExecutable() throws IOException {
        byte[] exe = new byte[64];
        exe[0] = 'M';
        exe[1] = 'Z';
        exe[2] = (byte) 0x90;

        assertEquals("application/x-msdownload", detector.detect("evil.png", new ByteArrayInputStream(exe)));
    }

    @Test
    void textWithoutMagic_stillUsesName() throws IOException {
        byte[] csv = "a,b,c\n1,2,3\n".getBytes(StandardCharsets.UTF_8);

        assertEquals("text/csv", detector.detect("data.csv", new ByteArrayInputStream(csv)));
    }

    @Test
    void nonMarkSupportingStream_contentStillReadCorrectly() throws IOException {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D, 'I', 'H', 'D', 'R'};
        InputStream noMark = new FilterInputStream(new ByteArrayInputStream(png)) {
            @Override public boolean markSupported() { return false; }
        };

        assertEquals("image/png", detector.detect("ok.png", noMark));
    }
}
