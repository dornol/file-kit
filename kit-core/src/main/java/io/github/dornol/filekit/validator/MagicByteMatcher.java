package io.github.dornol.filekit.validator;

import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Matches the leading bytes of a file against a small table of common-format
 * magic-byte signatures. Used by {@link DefaultMediaTypeDetector} as the
 * first detection pass before the JDK {@code URLConnection} probes.
 *
 * <p>The signature table is intentionally limited to widely-used formats
 * that the JDK detector misses — notably PDF, ZIP (and its OOXML variants),
 * MP4, and WebP. Broader coverage is the job of Apache Tika; callers who
 * need it can plug in their own {@link MediaTypeDetector}.</p>
 *
 * @since 0.1.22
 */
final class MagicByteMatcher {

    /**
     * Number of leading bytes callers should supply. The structural checks need
     * up to 18 bytes (BMP DIB header size); 32 leaves room for future signatures.
     */
    static final int MAX_HEADER_BYTES = 32;

    /** Known BMP DIB header sizes (BITMAPCOREHEADER .. BITMAPV5HEADER, incl. OS/2 variants). */
    private static final Set<Integer> BMP_DIB_HEADER_SIZES = Set.of(12, 16, 40, 52, 56, 64, 108, 124);

    private record Signature(int offset, byte[] bytes, String mimeType) {
        boolean matches(byte[] header, int headerLen) {
            return offset + bytes.length <= headerLen
                    && Arrays.equals(header, offset, offset + bytes.length, bytes, 0, bytes.length);
        }
    }

    private static final List<Signature> SIGNATURES = List.of(
            // PNG: 89 50 4E 47 0D 0A 1A 0A
            new Signature(0, new byte[]{(byte) 0x89, 'P', 'N', 'G'}, "image/png"),
            // JPEG: FF D8 FF
            new Signature(0, new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF}, "image/jpeg"),
            // GIF: 47 49 46 38
            new Signature(0, "GIF8".getBytes(StandardCharsets.US_ASCII), "image/gif"),
            // PDF: 25 50 44 46
            new Signature(0, "%PDF".getBytes(StandardCharsets.US_ASCII), "application/pdf"),
            // ZIP (covers JAR, DOCX, XLSX, PPTX, APK before deeper inspection)
            new Signature(0, new byte[]{'P', 'K', 0x03, 0x04}, "application/zip"),
            // OGG: "OggS"
            new Signature(0, "OggS".getBytes(StandardCharsets.US_ASCII), "audio/ogg"),
            // Zstandard: 28 B5 2F FD
            new Signature(0, new byte[]{0x28, (byte) 0xB5, 0x2F, (byte) 0xFD}, "application/zstd"),
            // Executables, so they are never reported under a name's type. MIME names follow Tika.
            // ELF: 7F 45 4C 46
            new Signature(0, new byte[]{0x7F, 'E', 'L', 'F'}, "application/x-executable"),
            // Mach-O: 32/64-bit, both byte orders
            new Signature(0, new byte[]{(byte) 0xFE, (byte) 0xED, (byte) 0xFA, (byte) 0xCE}, "application/x-mach-o-executable"),
            new Signature(0, new byte[]{(byte) 0xFE, (byte) 0xED, (byte) 0xFA, (byte) 0xCF}, "application/x-mach-o-executable"),
            new Signature(0, new byte[]{(byte) 0xCE, (byte) 0xFA, (byte) 0xED, (byte) 0xFE}, "application/x-mach-o-executable"),
            new Signature(0, new byte[]{(byte) 0xCF, (byte) 0xFA, (byte) 0xED, (byte) 0xFE}, "application/x-mach-o-executable")
    );

    /** OLE2 compound file header: legacy Office documents (doc, xls, ppt). */
    private static final byte[] OLE2 = {
            (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};

    /** Types whose files are OLE2 compound documents. */
    private static final Set<String> OLE2_TYPES = Set.of(
            "application/msword", "application/vnd.ms-excel", "application/vnd.ms-powerpoint");

    /** Text types not under {@code text/}; {@code +xml} and {@code +json} suffixes also count. */
    private static final Set<String> TEXT_TYPES = Set.of(
            "application/json", "application/xml", "application/javascript", "application/x-javascript",
            "application/ecmascript", "application/rtf", "application/x-sh", "application/x-shar");

    /**
     * Every type {@link #match} can report. Content of these formats always
     * starts with its signature, so a filename claiming one of them is not
     * evidence when the content lacks it.
     */
    private static final Set<String> SIGNATURE_TYPES = Set.of(
            "image/png", "image/jpeg", "image/gif", "application/pdf", "application/zip",
            "audio/ogg", "application/zstd", "image/webp", "image/bmp",
            "image/heic", "image/heic-sequence", "image/heif", "image/heif-sequence", "image/avif",
            "audio/mp4", "video/x-m4v", "video/quicktime", "video/3gpp", "video/3gpp2", "video/mp4",
            "application/x-executable", "application/x-mach-o-executable", "application/x-msdownload",
            // ZIP containers: their content starts with the ZIP signature
            "application/java-archive");

    private MagicByteMatcher() {}

    /**
     * Whether {@code mimeType} is a format this matcher recognizes by signature.
     */
    static boolean hasSignature(String mimeType) {
        String type = mimeType.toLowerCase(Locale.ROOT);
        return SIGNATURE_TYPES.contains(type)
                || type.startsWith("application/vnd.openxmlformats-officedocument.")
                || type.startsWith("application/vnd.oasis.opendocument.");
    }

    /**
     * Whether content no signature matched can be of {@code nameType}, the type
     * a filename claims. Formats with a signature cannot (the content would
     * have matched it), legacy Office types need the OLE2 header, and text
     * types cannot contain NUL bytes (UTF-16/32 text, marked by a BOM, can).
     * Other types are taken on the name's word.
     *
     * @param nameType  the type the filename claims
     * @param header    buffer containing leading bytes
     * @param headerLen number of valid bytes in {@code header}
     */
    static boolean contentMayBe(String nameType, byte[] header, int headerLen) {
        String type = nameType.toLowerCase(Locale.ROOT);
        if (hasSignature(type)) {
            return false;
        }
        if (OLE2_TYPES.contains(type)) {
            return headerLen >= OLE2.length && Arrays.equals(header, 0, OLE2.length, OLE2, 0, OLE2.length);
        }
        if (isText(type)) {
            return !containsNul(header, headerLen) || hasUnicodeBom(header, headerLen);
        }
        return true;
    }

    private static boolean isText(String type) {
        return type.startsWith("text/") || type.endsWith("+xml") || type.endsWith("+json")
                || TEXT_TYPES.contains(type);
    }

    private static boolean containsNul(byte[] header, int headerLen) {
        for (int i = 0; i < headerLen; i++) {
            if (header[i] == 0) {
                return true;
            }
        }
        return false;
    }

    /** UTF-16 (FE FF, FF FE) or UTF-32 (00 00 FE FF, FF FE 00 00) byte order mark. */
    private static boolean hasUnicodeBom(byte[] header, int headerLen) {
        if (headerLen >= 2 && ((header[0] == (byte) 0xFE && header[1] == (byte) 0xFF)
                || (header[0] == (byte) 0xFF && header[1] == (byte) 0xFE))) {
            return true;
        }
        return headerLen >= 4 && header[0] == 0 && header[1] == 0
                && header[2] == (byte) 0xFE && header[3] == (byte) 0xFF;
    }

    /**
     * Attempts to identify the media type from the first {@code headerLen}
     * bytes of a file.
     *
     * @param header    buffer containing leading bytes; only indices 0..headerLen-1 are inspected
     * @param headerLen number of valid bytes in {@code header}
     * @return the detected MIME type, or {@code null} if no signature matches
     */
    static @Nullable String match(byte[] header, int headerLen) {
        // WebP is a RIFF container — needs a two-part check (RIFF at 0, WEBP at 8).
        if (headerLen >= 12
                && header[0] == 'R' && header[1] == 'I' && header[2] == 'F' && header[3] == 'F'
                && header[8] == 'W' && header[9] == 'E' && header[10] == 'B' && header[11] == 'P') {
            return "image/webp";
        }
        for (Signature sig : SIGNATURES) {
            if (sig.matches(header, headerLen)) {
                return sig.mimeType();
            }
        }
        if (isBmp(header, headerLen)) {
            return "image/bmp";
        }
        if (isWindowsExecutable(header, headerLen)) {
            return "application/x-msdownload";
        }
        return matchIsoBaseMedia(header, headerLen);
    }

    /**
     * BMP needs more than its 2-byte "BM" magic, which any text starting with
     * "BM" would match: the reserved fields (bytes 6-9) must be zero and the
     * DIB header size (little-endian int at byte 14) must be a known value.
     */
    private static boolean isBmp(byte[] header, int headerLen) {
        if (headerLen < 18 || header[0] != 'B' || header[1] != 'M') {
            return false;
        }
        for (int i = 6; i < 10; i++) {
            if (header[i] != 0) {
                return false;
            }
        }
        int dibHeaderSize = (header[14] & 0xFF)
                | (header[15] & 0xFF) << 8
                | (header[16] & 0xFF) << 16
                | (header[17] & 0xFF) << 24;
        return BMP_DIB_HEADER_SIZES.contains(dibHeaderSize);
    }

    /**
     * Windows/DOS executables start with "MZ", which text can too. A DOS header
     * is binary: its following fields always contain NUL bytes, text never does.
     */
    private static boolean isWindowsExecutable(byte[] header, int headerLen) {
        return headerLen >= 4 && header[0] == 'M' && header[1] == 'Z' && containsNul(header, headerLen);
    }

    /**
     * ISO base media files ({@code ftyp} box at offset 4) cover MP4 but also
     * HEIC/HEIF/AVIF images, M4A audio, QuickTime and 3GPP. The major brand
     * (bytes 8-11) tells them apart; unknown brands fall back to
     * {@code video/mp4}. MIME names follow Apache Tika.
     */
    private static @Nullable String matchIsoBaseMedia(byte[] header, int headerLen) {
        if (headerLen < 12 || header[4] != 'f' || header[5] != 't' || header[6] != 'y' || header[7] != 'p') {
            return null;
        }
        String brand = new String(header, 8, 4, StandardCharsets.ISO_8859_1);
        return switch (brand) {
            case "heic", "heix", "heim", "heis" -> "image/heic";
            case "hevc", "hevx", "hevm", "hevs" -> "image/heic-sequence";
            case "mif1" -> "image/heif";
            case "msf1" -> "image/heif-sequence";
            case "avif", "avis" -> "image/avif";
            case "M4A ", "M4B ", "M4P " -> "audio/mp4";
            case "M4V ", "M4VH", "M4VP" -> "video/x-m4v";
            case "qt  " -> "video/quicktime";
            default -> {
                if (brand.startsWith("3gp")) {
                    yield "video/3gpp";
                }
                if (brand.startsWith("3g2")) {
                    yield "video/3gpp2";
                }
                yield "video/mp4";
            }
        };
    }
}
