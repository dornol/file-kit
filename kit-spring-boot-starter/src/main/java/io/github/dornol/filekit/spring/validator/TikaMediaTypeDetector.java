package io.github.dornol.filekit.spring.validator;

import io.github.dornol.filekit.validator.MediaTypeDetector;
import org.apache.tika.Tika;
import org.apache.tika.mime.MimeTypeException;
import org.apache.tika.mime.MimeTypes;
import org.jspecify.annotations.Nullable;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * {@link MediaTypeDetector} implementation using Apache Tika for accurate MIME type detection.
 *
 * <p>Auto-registered by {@link io.github.dornol.filekit.spring.autoconfigure.FileKitAutoConfiguration}
 * when Apache Tika is present on the classpath.</p>
 */
public class TikaMediaTypeDetector implements MediaTypeDetector {

    private static final String OCTET_STREAM = "application/octet-stream";

    private final Tika tika = new Tika();
    private final MimeTypes registry = MimeTypes.getDefaultMimeTypes();

    /**
     * Detects from content and filename. Tika lets the name decide when the
     * content is unrecognized, so random bytes named {@code x.png} would be
     * {@code image/png}. Since 0.2.4 the content-only result wins when it is
     * {@code application/octet-stream} and the name points to a type Tika
     * identifies by magic bytes: such content cannot be that type.
     */
    @Override
    public String detect(@Nullable String filename, @Nullable InputStream inputStream) throws IOException {
        if (inputStream == null || filename == null) {
            return tika.detect(inputStream, filename);
        }
        // Detectors mark/reset; make sure that works so both passes see the same bytes.
        InputStream in = inputStream.markSupported() ? inputStream : new BufferedInputStream(inputStream);
        String withName = tika.detect(in, filename);
        if (OCTET_STREAM.equals(withName)) {
            return withName;
        }
        String byContent = tika.detect(in);
        if (OCTET_STREAM.equals(byContent) && hasMagic(withName)) {
            return OCTET_STREAM;
        }
        return withName;
    }

    private boolean hasMagic(String mimeType) {
        try {
            return registry.forName(mimeType).hasMagic();
        } catch (MimeTypeException e) {
            return false;
        }
    }

}
