package io.github.dornol.filekit.validator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import java.util.stream.Stream;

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
    void streamDetectionFails_signatureFormatName_notTrusted() throws IOException {
        byte[] unknown = {0x00, 0x01, 0x02};
        InputStream stream = new ByteArrayInputStream(unknown);

        // Since 0.2.4: a PDF always starts with %PDF, so the name is not evidence
        assertEquals("application/octet-stream", detector.detect("document.pdf", stream));
    }

    @Test
    void streamDetectionFails_textFormatName_fallsBackToFilename() throws IOException {
        byte[] unknown = {'a', 'b', 'c'};

        assertEquals("text/plain", detector.detect("notes.txt", new ByteArrayInputStream(unknown)));
    }

    @Test
    void emptyStream_signatureFormatName_notTrusted() throws IOException {
        InputStream emptyStream = new ByteArrayInputStream(new byte[0]);

        assertEquals("application/octet-stream", detector.detect("photo.jpg", emptyStream));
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

    // ── Disguised files: the filename must not vouch for signature formats ──

    private static byte[] exe() {
        byte[] b = new byte[64];
        b[0] = 'M';
        b[1] = 'Z';
        b[2] = (byte) 0x90;
        return b;
    }

    private static byte[] elf() {
        return new byte[]{0x7f, 'E', 'L', 'F', 2, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0};
    }

    private static byte[] randomBytes() {
        byte[] b = new byte[64];
        new Random(1).nextBytes(b);
        b[0] = 1; // no accidental signature
        return b;
    }

    static Stream<Arguments> disguised() {
        return Stream.of(
                Arguments.of("random as png", randomBytes(), "evil.png"),
                Arguments.of("random as gif", randomBytes(), "evil.gif"),
                Arguments.of("random as zip", randomBytes(), "evil.zip"),
                Arguments.of("random as mp4", randomBytes(), "evil.mp4"),
                Arguments.of("script text as png", "alert(document.cookie)".getBytes(StandardCharsets.UTF_8), "evil.png"),
                Arguments.of("svg as png", "<svg xmlns=\"http://www.w3.org/2000/svg\" onload=\"alert(1)\"/>"
                        .getBytes(StandardCharsets.UTF_8), "evil.png"),
                Arguments.of("empty as png", new byte[0], "empty.png"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("disguised")
    void contentWithoutSignature_isNotTrustedByExtension(String label, byte[] content, String filename) throws IOException {
        String detected = detector.detect(filename, new ByteArrayInputStream(content));

        assertEquals("application/octet-stream", detected, label);
    }

    @ParameterizedTest
    @CsvSource({
            "evil.png, application/x-msdownload, exe",
            "evil.pdf, application/x-msdownload, exe",
            "evil.jpg, application/x-executable, elf"
    })
    void executableNamedAsSignatureFormat_detectedAsExecutable(String filename, String expected, String kind)
            throws IOException {
        byte[] content = kind.equals("exe") ? exe() : elf();

        assertEquals(expected, detector.detect(filename, new ByteArrayInputStream(content)));
    }

    @ParameterizedTest
    @CsvSource({
            "notes.txt, text/plain",
            "page.html, text/html",
    })
    void textFormatsWithoutSignature_stillDetectedByName(String filename, String expected) throws IOException {
        byte[] text = "just some words, no markup".getBytes(StandardCharsets.UTF_8);

        assertEquals(expected, detector.detect(filename, new ByteArrayInputStream(text)));
    }

    @Test
    void genuinePngNamedPng_stillPng() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", out);

        assertEquals("image/png", detector.detect("ok.png", new ByteArrayInputStream(out.toByteArray())));
    }

    @Test
    void filenameOnly_withoutContent_stillUsesName() throws IOException {
        assertEquals("image/png", detector.detect("photo.png", null));
    }

    // ── Executables and binary content under a name's type ──

    private static byte[] windowsExe() {
        byte[] exe = new byte[64];
        exe[0] = 'M';
        exe[1] = 'Z';
        exe[2] = (byte) 0x90;
        return exe;
    }

    private static byte[] withPrefix(int... prefix) {
        byte[] b = new byte[64];
        for (int i = 0; i < prefix.length; i++) {
            b[i] = (byte) prefix[i];
        }
        return b;
    }

    @ParameterizedTest
    @ValueSource(strings = {"report.txt", "data.csv", "page.html", "x.json", "x.xml", "x.svg", "x.js",
            "x.docx", "x.mp3", "x.exe", "noextension"})
    void windowsExecutable_detectedAsExecutable_whateverItsName(String filename) throws IOException {
        assertEquals("application/x-msdownload", detector.detect(filename, new ByteArrayInputStream(windowsExe())));
    }

    @Test
    void elfExecutable_detectedAsExecutable() throws IOException {
        assertEquals("application/x-executable",
                detector.detect("notes.txt", new ByteArrayInputStream(withPrefix(0x7F, 'E', 'L', 'F', 2, 1, 1))));
    }

    @ParameterizedTest
    @ValueSource(ints = {0xCE, 0xCF})
    void machOExecutable_detectedAsExecutable(int last) throws IOException {
        assertEquals("application/x-mach-o-executable",
                detector.detect("notes.txt", new ByteArrayInputStream(withPrefix(0xFE, 0xED, 0xFA, last))));
        assertEquals("application/x-mach-o-executable",
                detector.detect("notes.txt", new ByteArrayInputStream(withPrefix(last, 0xFA, 0xED, 0xFE))));
    }

    @Test
    void textStartingWithMZ_isStillText() throws IOException {
        byte[] text = "MZ Holdings,2024,ok\n".getBytes(StandardCharsets.US_ASCII);
        assertEquals("text/csv", detector.detect("companies.csv", new ByteArrayInputStream(text)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"report.txt", "data.csv", "page.html", "x.json", "x.xml", "x.svg"})
    void binaryContent_namedAsText_isOctetStream(String filename) throws IOException {
        byte[] binary = withPrefix(0x13, 0x37, 0x00, 0x42);
        assertEquals("application/octet-stream", detector.detect(filename, new ByteArrayInputStream(binary)));
    }

    @Test
    void utf16TextWithBom_stillDetectedByName() throws IOException {
        byte[] bom = {(byte) 0xFF, (byte) 0xFE};
        byte[] body = "a,b\n".getBytes(StandardCharsets.UTF_16LE);
        byte[] csv = new byte[bom.length + body.length];
        System.arraycopy(bom, 0, csv, 0, bom.length);
        System.arraycopy(body, 0, csv, bom.length, body.length);

        assertEquals("text/csv", detector.detect("data.csv", new ByteArrayInputStream(csv)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"x.docx", "x.xlsx", "x.pptx", "x.odt", "x.jar", "x.doc", "x.xls", "x.ppt"})
    void officeNames_withoutTheirContainerSignature_areOctetStream(String filename) throws IOException {
        byte[] other = withPrefix(0x13, 0x37, 0x00, 0x42);
        assertEquals("application/octet-stream", detector.detect(filename, new ByteArrayInputStream(other)));
    }

    @ParameterizedTest
    @CsvSource({
            "x.doc, application/msword",
            "x.xls, application/vnd.ms-excel",
            "x.ppt, application/vnd.ms-powerpoint"
    })
    void legacyOfficeNames_withOle2Header_detectedByName(String filename, String expected) throws IOException {
        byte[] ole = withPrefix(0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1);
        assertEquals(expected, detector.detect(filename, new ByteArrayInputStream(ole)));
    }

    @Test
    void binaryFormatWithoutKnownSignature_stillDetectedByName() throws IOException {
        byte[] id3 = withPrefix('I', 'D', '3', 3, 0, 0, 0, 0);
        assertEquals("audio/mpeg", detector.detect("song.mp3", new ByteArrayInputStream(id3)));
    }
}
