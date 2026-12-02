package io.github.dornol.filekit.spring.validator;

import io.github.dornol.filekit.validator.MediaTypeDetector;
import org.apache.tika.Tika;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.mime.MimeTypeException;
import org.apache.tika.mime.MimeTypes;
import org.jspecify.annotations.Nullable;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * {@link MediaTypeDetector} implementation using Apache Tika for accurate MIME type detection.
 *
 * <p>Auto-registered by {@link io.github.dornol.filekit.spring.autoconfigure.FileKitAutoConfiguration}
 * when Apache Tika is present on the classpath.</p>
 */
public class TikaMediaTypeDetector implements MediaTypeDetector {

    /** Creates a detector using Tika's default configuration. */
    public TikaMediaTypeDetector() {
    }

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
        // Both passes must see the same bytes. Tika 4 no longer resets a plain
        // InputStream after detection (Tika 3 did), but every detector resets a
        // TikaInputStream on both versions. Closing it releases any temporary
        // resources; the shield keeps the caller's stream open.
        TikaInputStream in = TikaInputStream.get(new CloseShieldInputStream(inputStream));
        try {
            String withName = tika.detect(in, filename);
            if (OCTET_STREAM.equals(withName)) {
                return withName;
            }
            String byContent = tika.detect(in);
            if (OCTET_STREAM.equals(byContent) && hasMagic(withName)) {
                return OCTET_STREAM;
            }
            return withName;
        } finally {
            in.close();
        }
    }

    /** Leaves closing the stream to whoever opened it. */
    private static final class CloseShieldInputStream extends FilterInputStream {
        CloseShieldInputStream(InputStream in) {
            super(in);
        }

        @Override
        public void close() {
            // intentionally not closing the wrapped stream
        }
    }

    private boolean hasMagic(String mimeType) {
        try {
            return registry.forName(mimeType).hasMagic();
        } catch (MimeTypeException e) {
            return false;
        }
    }

}
