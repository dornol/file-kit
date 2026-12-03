package io.github.dornol.filekit.validator;

import org.jspecify.annotations.Nullable;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLConnection;

/**
 * Default {@link MediaTypeDetector} implementation. Uses a layered strategy:
 *
 * <ol>
 *   <li>Magic-byte sniffing via {@link MagicByteMatcher} — covers PDF, ZIP,
 *       PNG, JPEG, GIF, BMP (structurally checked), WebP, OGG, Zstandard, and
 *       ISO base media by brand: MP4, HEIC/HEIF, AVIF, M4A, M4V, QuickTime,
 *       3GPP; and executables (Windows PE, ELF, Mach-O), so they are never
 *       reported under the type their name claims.</li>
 *   <li>JDK {@link URLConnection#guessContentTypeFromStream(InputStream)} —
 *       catches anything the magic-byte table misses (notably some text
 *       subtypes).</li>
 *   <li>JDK {@link URLConnection#guessContentTypeFromName(String)} — filename
 *       extension fallback. When content was supplied, the filename is
 *       <b>not</b> trusted for formats that carry a signature (PNG, JPEG,
 *       PDF, ZIP, ...): content lacking it is reported as
 *       {@code application/octet-stream} (since 0.2.4; before, an executable
 *       named {@code x.png} was reported as {@code image/png}). Signature-less
 *       formats such as plain text still fall back to the name, unless the
 *       content is binary (contains NUL bytes without a UTF-16/32 byte order
 *       mark); legacy Office names (doc, xls, ppt) need an OLE2 header, and
 *       OOXML, OpenDocument and JAR names a ZIP signature.</li>
 *   <li>{@code application/octet-stream} when all probes return {@code null}.</li>
 * </ol>
 *
 * <p>This detector requires no external dependencies. For broader coverage
 * (Office formats, container-aware detection, charset sniffing), plug in an
 * Apache Tika-based {@link MediaTypeDetector}.</p>
 *
 * <p>Since 0.1.22 the magic-byte pass runs before the JDK stream probe,
 * which changes the observable result for inputs the JDK previously
 * returned {@code application/octet-stream} for (now they get their actual
 * MIME). Validators with allow-lists may need to include the newly-detected
 * types.</p>
 */
public class DefaultMediaTypeDetector implements MediaTypeDetector {

    /** Creates a detector. */
    public DefaultMediaTypeDetector() {
    }

    private static final String DEFAULT_MEDIA_TYPE = "application/octet-stream";

    @Override
    public String detect(@Nullable String filename, @Nullable InputStream inputStream) throws IOException {
        byte[] header = new byte[MagicByteMatcher.MAX_HEADER_BYTES];
        int read = 0;
        if (inputStream != null) {
            InputStream buffered = inputStream.markSupported()
                    ? inputStream
                    : new BufferedInputStream(inputStream);

            // (1) Magic-byte sniff
            buffered.mark(MagicByteMatcher.MAX_HEADER_BYTES);
            read = buffered.readNBytes(header, 0, header.length);
            buffered.reset();
            if (read > 0) {
                String magicDetected = MagicByteMatcher.match(header, read);
                if (magicDetected != null) {
                    return magicDetected;
                }
            }

            // (2) JDK stream probe
            String streamDetected = URLConnection.guessContentTypeFromStream(buffered);
            if (streamDetected != null) {
                return streamDetected;
            }
        }

        // (3) Filename-based fallback
        if (filename != null) {
            String byName = URLConnection.guessContentTypeFromName(filename);
            if (byName != null) {
                if (inputStream != null && !MagicByteMatcher.contentMayBe(byName, header, read)) {
                    // The name claims a format the content cannot be.
                    return DEFAULT_MEDIA_TYPE;
                }
                return byName;
            }
        }

        // (4) Ultimate fallback
        return DEFAULT_MEDIA_TYPE;
    }
}
