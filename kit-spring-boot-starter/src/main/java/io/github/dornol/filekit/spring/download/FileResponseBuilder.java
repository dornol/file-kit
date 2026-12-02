package io.github.dornol.filekit.spring.download;

import io.github.dornol.filekit.domain.ByteRange;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.io.BoundedInputStream;
import io.github.dornol.filekit.storage.FileStorageException;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.AbstractResource;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;

/**
 * Utility for building file download/inline HTTP responses with proper headers.
 *
 * <pre>{@code
 * // Download with auto-detected content type
 * return FileResponseBuilder.download(metadata)
 *         .body(resource);
 *
 * // Inline (browser preview) with cache
 * return FileResponseBuilder.inline(metadata)
 *         .cache(Duration.ofHours(1))
 *         .body(resource);
 *
 * // Range request support
 * return FileResponseBuilder.inline(metadata)
 *         .range(rangeHeaderValue)
 *         .body(resource);
 * }</pre>
 */
public final class FileResponseBuilder {

    private final String filename;
    private final FileFetchAction action;
    private @Nullable String contentType;
    private @Nullable Long contentLength;
    private @Nullable Duration cacheDuration;
    private @Nullable String rangeHeaderValue;

    private FileResponseBuilder(String filename, FileFetchAction action) {
        Objects.requireNonNull(filename, "filename");
        this.filename = filename.replaceAll("[\\p{Cntrl}]", "");
        this.action = action;
    }

    /**
     * Creates a builder for a file download response (Content-Disposition: attachment).
     *
     * @param metadata file metadata (uses name, format, size)
     * @return a new builder
     */
    public static FileResponseBuilder download(FileMetadata metadata) {
        Objects.requireNonNull(metadata, "metadata");
        FileResponseBuilder builder = new FileResponseBuilder(metadata.name(), FileFetchAction.DOWNLOAD);
        builder.contentType = metadata.format().mimeType();
        builder.contentLength = metadata.size();
        return builder;
    }

    /**
     * Creates a builder for a file download response with a custom filename.
     *
     * @param filename download filename
     * @return a new builder
     */
    public static FileResponseBuilder download(String filename) {
        return new FileResponseBuilder(filename, FileFetchAction.DOWNLOAD);
    }

    /**
     * Creates a builder for an inline response (Content-Disposition: inline).
     * The browser will try to preview the file if possible.
     *
     * @param metadata file metadata (uses name, format, size)
     * @return a new builder
     */
    public static FileResponseBuilder inline(FileMetadata metadata) {
        Objects.requireNonNull(metadata, "metadata");
        FileResponseBuilder builder = new FileResponseBuilder(metadata.name(), FileFetchAction.INLINE);
        builder.contentType = metadata.format().mimeType();
        builder.contentLength = metadata.size();
        return builder;
    }

    /**
     * Creates a builder for an inline response with a custom filename.
     *
     * @param filename inline filename
     * @return a new builder
     */
    public static FileResponseBuilder inline(String filename) {
        return new FileResponseBuilder(filename, FileFetchAction.INLINE);
    }

    /**
     * Sets the Content-Type header.
     *
     * @param contentType MIME type string
     * @return this builder
     */
    public FileResponseBuilder contentType(String contentType) {
        this.contentType = contentType;
        return this;
    }

    /**
     * Sets the Content-Length header.
     *
     * @param contentLength file size in bytes
     * @return this builder
     */
    public FileResponseBuilder contentLength(long contentLength) {
        if (contentLength < 0) {
            throw new IllegalArgumentException("contentLength must not be negative: " + contentLength);
        }
        this.contentLength = contentLength;
        return this;
    }

    /**
     * Sets the Cache-Control max-age header.
     *
     * @param duration cache duration
     * @return this builder
     */
    public FileResponseBuilder cache(Duration duration) {
        Objects.requireNonNull(duration, "duration");
        this.cacheDuration = duration;
        return this;
    }

    /**
     * Sets the Range header value for partial content responses.
     * When set and valid, the response will be 206 Partial Content.
     *
     * @param rangeHeaderValue the Range header value (e.g. "bytes=0-499"), or null for full content
     * @return this builder
     */
    public FileResponseBuilder range(@Nullable String rangeHeaderValue) {
        this.rangeHeaderValue = rangeHeaderValue;
        return this;
    }

    /**
     * Builds the {@link ResponseEntity.BodyBuilder} with all configured headers.
     * Call {@code .body(resource)} on the result to complete the response.
     *
     * @return configured ResponseEntity.BodyBuilder
     */
    public ResponseEntity.BodyBuilder toResponseBuilder() {
        if (rangeHeaderValue != null && contentLength != null) {
            try {
                ByteRange byteRange = ByteRange.parse(rangeHeaderValue, contentLength);
                return buildRangeResponse(byteRange);
            } catch (FileStorageException e) {
                // 416 Range Not Satisfiable
                return unsatisfiableResponse();
            }
        }

        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, buildContentDisposition())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.ACCEPT_RANGES, "bytes");

        if (contentType != null) {
            builder.header(HttpHeaders.CONTENT_TYPE, contentType);
        }
        if (contentLength != null) {
            builder.contentLength(contentLength);
        }
        if (cacheDuration != null) {
            builder.cacheControl(CacheControl.maxAge(cacheDuration));
        }

        return builder;
    }

    private ResponseEntity.BodyBuilder buildRangeResponse(ByteRange byteRange) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(HttpStatus.PARTIAL_CONTENT)
                .header(HttpHeaders.CONTENT_DISPOSITION, buildContentDisposition())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header(HttpHeaders.CONTENT_RANGE, byteRange.toContentRangeHeader())
                .contentLength(byteRange.length());

        if (contentType != null) {
            builder.header(HttpHeaders.CONTENT_TYPE, contentType);
        }
        if (cacheDuration != null) {
            builder.cacheControl(CacheControl.maxAge(cacheDuration));
        }

        return builder;
    }

    /**
     * Convenience method: builds the response and sets the body in one call.
     *
     * <p>When a Range header was set and the body is a Spring {@link Resource},
     * the full resource is wrapped so that only the requested byte range is
     * written: pass the <b>full</b> content, do not pre-skip it yourself.</p>
     *
     * <p>If the Range header cannot be satisfied, a {@code 416} response
     * <b>without a body</b> is returned and the given body is closed
     * best-effort (an {@link InputStreamResource}'s stream or an
     * {@link AutoCloseable} body), so open streams and decryption temp files
     * are not leaked.</p>
     *
     * @param body response body (typically a Spring {@link Resource})
     * @return complete ResponseEntity
     * @param <T> the body type
     */
    public <T> ResponseEntity<T> body(T body) {
        if (rangeHeaderValue != null && contentLength != null) {
            ByteRange range;
            try {
                range = ByteRange.parse(rangeHeaderValue, contentLength);
            } catch (FileStorageException e) {
                closeQuietly(body);
                return unsatisfiableResponse().build();
            }
            if (body instanceof Resource resource) {
                @SuppressWarnings("unchecked")
                T ranged = (T) new RangeResource(resource, range);
                return buildRangeResponse(range).body(ranged);
            }
            return buildRangeResponse(range).body(body);
        }
        return toResponseBuilder().body(body);
    }

    private ResponseEntity.BodyBuilder unsatisfiableResponse() {
        return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                .header(HttpHeaders.CONTENT_RANGE, "bytes */" + contentLength);
    }

    private static void closeQuietly(@Nullable Object body) {
        try {
            if (body instanceof AutoCloseable closeable) {
                closeable.close();
            } else if (body instanceof InputStreamResource isr) {
                // Single-use resource that nobody will read now: release its stream.
                isr.getInputStream().close();
            }
        } catch (Exception ignored) {
            // best-effort cleanup; the 416 response is already determined
        }
    }

    private static final class RangeResource extends AbstractResource {
        private final Resource delegate;
        private final ByteRange range;

        private RangeResource(Resource delegate, ByteRange range) {
            this.delegate = delegate;
            this.range = range;
        }

        @Override
        public String getDescription() {
            return "Byte range " + range.start() + "-" + range.end()
                    + " of " + delegate.getDescription();
        }

        @Override
        public long contentLength() {
            // Avoid AbstractResource's default, which reads the whole stream
            // (and would consume a single-use InputStreamResource).
            return range.length();
        }

        @Override
        public boolean exists() {
            return delegate.exists();
        }

        @Override
        public @Nullable String getFilename() {
            return delegate.getFilename();
        }

        @Override
        public InputStream getInputStream() throws IOException {
            InputStream input = delegate.getInputStream();
            try {
                long remaining = range.start();
                while (remaining > 0) {
                    long skipped = input.skip(remaining);
                    if (skipped > 0) {
                        remaining -= skipped;
                        continue;
                    }
                    if (input.read() == -1) {
                        throw new IOException("Unable to seek to requested byte range");
                    }
                    remaining--;
                }
                return new BoundedInputStream(input, range.length());
            } catch (IOException | RuntimeException e) {
                try {
                    input.close();
                } catch (IOException closeEx) {
                    e.addSuppressed(closeEx);
                }
                throw e;
            }
        }
    }

    private String buildContentDisposition() {
        // ASCII-only fallback: replace non-printable/non-ASCII chars with underscore
        String fallback = filename.replaceAll("[^\\x20-\\x7E]", "_");
        // Escape backslashes and double quotes per RFC 6266 / RFC 2616 quoted-string
        String escapedFallback = fallback.replace("\\", "\\\\").replace("\"", "\\\"");
        // RFC 5987 ext-value: URLEncoder leaves '*' as-is, but '*' is not an
        // attr-char (it marks the extended parameter name), so encode it too.
        String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8)
                .replace("+", "%20")
                .replace("*", "%2A");

        return String.format(Locale.ROOT,
                "%s; filename=\"%s\"; filename*=UTF-8''%s",
                action.getDispositionType(), escapedFallback, encoded);
    }

    /**
     * File fetch action determining the Content-Disposition type.
     */
    public enum FileFetchAction {
        /** Browser downloads the file. */
        DOWNLOAD("attachment"),
        /** Browser previews the file inline if possible. */
        INLINE("inline");

        private final String dispositionType;

        FileFetchAction(String dispositionType) {
            this.dispositionType = dispositionType;
        }

        /**
         * Returns the Content-Disposition type.
         *
         * @return {@code "attachment"} or {@code "inline"}
         */
        public String getDispositionType() {
            return dispositionType;
        }
    }

}
