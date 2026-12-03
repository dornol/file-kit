package io.github.dornol.filekit.validator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MagicByteMatcherTest {

    // M1
    @Test
    void png_detectedAsImagePng() {
        byte[] header = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        assertEquals("image/png", MagicByteMatcher.match(header, header.length));
    }

    // M2
    @Test
    void jpeg_detectedAsImageJpeg() {
        byte[] header = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};
        assertEquals("image/jpeg", MagicByteMatcher.match(header, header.length));
    }

    // M3
    @Test
    void gif_detectedAsImageGif() {
        byte[] header = {'G', 'I', 'F', '8', '9', 'a'};
        assertEquals("image/gif", MagicByteMatcher.match(header, header.length));
    }

    // M4
    @Test
    void pdf_detectedAsApplicationPdf() {
        byte[] header = {'%', 'P', 'D', 'F', '-', '1', '.', '7'};
        assertEquals("application/pdf", MagicByteMatcher.match(header, header.length));
    }

    // M5
    @Test
    void zip_detectedAsApplicationZip() {
        byte[] header = {'P', 'K', 0x03, 0x04, 0x14, 0x00};
        assertEquals("application/zip", MagicByteMatcher.match(header, header.length));
    }

    // M6 — BMP is checked structurally, not just by "BM"
    @Test
    void bmp_detectedAsImageBmp() {
        assertEquals("image/bmp", MagicByteMatcher.match(bmpHeader(40), 18));
    }

    @ParameterizedTest
    @ValueSource(ints = {12, 16, 40, 52, 56, 64, 108, 124})
    void bmp_allKnownDibHeaderSizes_detected(int dibSize) {
        assertEquals("image/bmp", MagicByteMatcher.match(bmpHeader(dibSize), 18));
    }

    @ParameterizedTest
    @ValueSource(strings = {"bmp", "BMP"})
    void bmp_realImageIoOutput_detected(String format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), format, out);
        byte[] bytes = out.toByteArray();

        assertEquals("image/bmp", MagicByteMatcher.match(bytes, Math.min(bytes.length, MagicByteMatcher.MAX_HEADER_BYTES)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"BMW quarterly report", "BM", "BMP is a format", "BM\0\0\0\0\0\0\0\0\0\0\0\0xyzw"})
    void textStartingWithBM_notBmp(String text) {
        byte[] bytes = text.getBytes(StandardCharsets.ISO_8859_1);
        assertNull(MagicByteMatcher.match(bytes, Math.min(bytes.length, MagicByteMatcher.MAX_HEADER_BYTES)));
    }

    @Test
    void bmp_nonZeroReservedField_notBmp() {
        byte[] header = bmpHeader(40);
        header[7] = 1;
        assertNull(MagicByteMatcher.match(header, 18));
    }

    @Test
    void bmp_unknownDibSize_notBmp() {
        assertNull(MagicByteMatcher.match(bmpHeader(41), 18));
    }

    @Test
    void bmp_tooShortForStructureCheck_notBmp() {
        assertNull(MagicByteMatcher.match(bmpHeader(40), 17));
    }

    /** 18-byte BMP file header + DIB size field. */
    private static byte[] bmpHeader(int dibSize) {
        byte[] h = new byte[MagicByteMatcher.MAX_HEADER_BYTES];
        h[0] = 'B';
        h[1] = 'M';
        h[2] = 0x36; // file size (ignored)
        h[10] = 0x36; // pixel data offset (ignored)
        h[14] = (byte) dibSize;
        h[15] = (byte) (dibSize >>> 8);
        return h;
    }

    // M7
    @Test
    void webp_detectedAsImageWebp() {
        // RIFF....WEBP where ... is size (ignored in matcher)
        byte[] header = new byte[]{
                'R', 'I', 'F', 'F',
                0x00, 0x00, 0x00, 0x00,
                'W', 'E', 'B', 'P',
                0, 0, 0, 0
        };
        assertEquals("image/webp", MagicByteMatcher.match(header, header.length));
    }

    // M8 — ISO base media: told apart by the ftyp major brand
    @Test
    void mp4_detectedAsVideoMp4() {
        assertEquals("video/mp4", MagicByteMatcher.match(ftyp("mp42"), 12));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "isom|video/mp4",
            "mp41|video/mp4",
            "avc1|video/mp4",
            "dash|video/mp4",
            "heic|image/heic",
            "heix|image/heic",
            "heim|image/heic",
            "heis|image/heic",
            "hevc|image/heic-sequence",
            "hevx|image/heic-sequence",
            "mif1|image/heif",
            "msf1|image/heif-sequence",
            "avif|image/avif",
            "avis|image/avif",
            "'M4A '|audio/mp4",
            "'M4B '|audio/mp4",
            "'M4P '|audio/mp4",
            "'M4V '|video/x-m4v",
            "M4VH|video/x-m4v",
            "'qt  '|video/quicktime",
            "3gp4|video/3gpp",
            "3gp5|video/3gpp",
            "3gp6|video/3gpp",
            "3g2a|video/3gpp2",
            "zzzz|video/mp4",
    })
    void isoBaseMedia_brandMapping(String brand, String expected) {
        assertEquals(expected, MagicByteMatcher.match(ftyp(brand), 12));
    }

    @Test
    void ftyp_withoutBrandBytes_notMatched() {
        // Only "....ftyp" available: can't tell the brand, don't guess
        assertNull(MagicByteMatcher.match(ftyp("mp42"), 8));
    }

    @Test
    void ftypNotAtOffset4_notMatched() {
        byte[] h = new byte[12];
        System.arraycopy("ftypmp42".getBytes(StandardCharsets.US_ASCII), 0, h, 0, 8);
        assertNull(MagicByteMatcher.match(h, 12));
    }

    @Test
    void brandIsCaseSensitive() {
        // "HEIC" is not a registered brand; generic ISO media fallback
        assertEquals("video/mp4", MagicByteMatcher.match(ftyp("HEIC"), 12));
    }

    private static byte[] ftyp(String brand) {
        byte[] h = new byte[16];
        h[3] = 0x18; // box size
        System.arraycopy("ftyp".getBytes(StandardCharsets.US_ASCII), 0, h, 4, 4);
        System.arraycopy(brand.getBytes(StandardCharsets.ISO_8859_1), 0, h, 8, 4);
        return h;
    }

    // M9
    @Test
    void ogg_detectedAsAudioOgg() {
        byte[] header = {'O', 'g', 'g', 'S', 0, 2};
        assertEquals("audio/ogg", MagicByteMatcher.match(header, header.length));
    }

    // M10
    @Test
    void randomBytes_returnsNull() {
        byte[] header = {0x01, 0x02, 0x03, 0x04, 0x05, 0x06};
        assertNull(MagicByteMatcher.match(header, header.length));
    }

    // M11
    @Test
    void emptyHeader_returnsNull() {
        assertNull(MagicByteMatcher.match(new byte[0], 0));
        assertNull(MagicByteMatcher.match(new byte[16], 0));
    }

    // M12
    @Test
    void tooShortForSignature_returnsNull() {
        // "PK" alone — less than the 4-byte ZIP signature
        byte[] header = {'P', 'K'};
        assertNull(MagicByteMatcher.match(header, header.length));
    }

    // M13 — Zstandard
    @Test
    void zstd_detected() {
        byte[] header = {0x28, (byte) 0xB5, 0x2F, (byte) 0xFD};
        assertEquals("application/zstd", MagicByteMatcher.match(header, header.length));
    }

    // M14 — RIFF without WEBP → not matched (possibly audio/wav or avi, we don't cover)
    @Test
    void riffWithoutWebpSignature_returnsNull() {
        byte[] header = new byte[]{
                'R', 'I', 'F', 'F',
                0, 0, 0, 0,
                'W', 'A', 'V', 'E',
                0, 0, 0, 0
        };
        assertNull(MagicByteMatcher.match(header, header.length));
    }

    // M15 — headerLen shorter than buffer array length should be honored
    @Test
    void headerLenLimitsInspection() {
        byte[] fullBuffer = new byte[16];
        fullBuffer[0] = (byte) 0x89;
        fullBuffer[1] = 'P';
        fullBuffer[2] = 'N';
        fullBuffer[3] = 'G';
        // Pretend we only read 2 bytes — should NOT match PNG (needs 4)
        assertNull(MagicByteMatcher.match(fullBuffer, 2));
    }

    // ── Executables and name claims ──

    @Test
    void mzHeaderTooShort_isNotExecutable() {
        byte[] header = {'M', 'Z', 0};
        assertNull(MagicByteMatcher.match(header, header.length));
    }

    @Test
    void mzOnlyCountsWithinHeaderLength() {
        byte[] header = {'M', 'Z', 'a', 'b', 0, 0};
        assertNull(MagicByteMatcher.match(header, 4));
        assertEquals("application/x-msdownload", MagicByteMatcher.match(header, 6));
    }

    @Test
    void utf32BigEndianBom_allowsNulInText() {
        byte[] header = {0, 0, (byte) 0xFE, (byte) 0xFF, 0, 0, 0, 'a'};
        assertTrue(MagicByteMatcher.contentMayBe("text/plain", header, header.length));
    }

    @Test
    void nulOutsideHeaderLength_isIgnored() {
        byte[] header = {'a', 'b', 0};
        assertTrue(MagicByteMatcher.contentMayBe("text/plain", header, 2));
        assertFalse(MagicByteMatcher.contentMayBe("text/plain", header, 3));
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/vnd.foo+xml", "application/ld+json", "TEXT/PLAIN"})
    void suffixAndCaseInsensitiveTextTypes_rejectBinary(String type) {
        byte[] header = {1, 0, 2};
        assertFalse(MagicByteMatcher.contentMayBe(type, header, header.length));
    }

    @Test
    void ole2Type_needsFullHeader() {
        byte[] partial = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0};
        assertFalse(MagicByteMatcher.contentMayBe("application/msword", partial, partial.length));
    }

    @Test
    void unknownBinaryType_takenOnNamesWord() {
        byte[] header = {1, 0, 2};
        assertTrue(MagicByteMatcher.contentMayBe("audio/mpeg", header, header.length));
    }
}
