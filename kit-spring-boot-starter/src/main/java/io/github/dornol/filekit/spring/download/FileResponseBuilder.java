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
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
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
 *
 * // Conditional requests (304 Not Modified, If-Range) and Range in one call
 * return FileResponseBuilder.inline(metadata)
 *         .requestHeaders(requestHeaders)
 *         .body(resource);
 * }</pre>
 *
 * <h2>Conditional requests</h2>
 *
 * <p>Since 0.2.4 the {@link FileMetadata} factories set a strong
 * {@code ETag} from {@link FileMetadata#checksum()} (skipped when the checksum
 * contains characters an entity tag cannot carry); override it with
 * {@link #eTag(String)} or remove it with {@code eTag(null)}. A
 * {@code Last-Modified} header is sent only when set with
 * {@link #lastModified(Instant)}, since the metadata carries no timestamp.</p>
 *
 * <p>With the request's {@code If-None-Match} or {@code If-Modified-Since}
 * value supplied, a matching request gets {@code 304 Not Modified} without a
 * body (the given body is closed best-effort). An {@code If-Range} value that
 * does not match the current validator makes a {@code Range} request get the
 * full {@code 200} response instead of a stale part. Conditions are evaluated
 * as RFC 9110 describes for {@code GET} and {@code HEAD}; do not supply them
 * for other methods. To skip loading content for a {@code 304}, check
 * {@link #isNotModified()} before opening the file.</p>
 */
public final class FileResponseBuilder {

    private final String filename;
    private final FileFetchAction action;
    private @Nullable String contentType;
    private @Nullable Long contentLength;
    private @Nullable Duration cacheDuration;
    private @Nullable String rangeHeaderValue;
    private @Nullable String eTag;
    private @Nullable Instant lastModified;
    private @Nullable String ifNoneMatch;
    private @Nullable String ifModifiedSince;
    private @Nullable String ifRange;
    private boolean rangesSupported = true;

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
        builder.eTag = isValidOpaqueTag(metadata.checksum()) ? quote(metadata.checksum()) : null;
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
     * Creates a builder for a streamed ZIP download
     * ({@code Content-Disposition: attachment}, {@code Content-Type: application/zip}),
     * such as one written by {@code ZipDownloadService}.
     *
     * <p>A streamed ZIP has no known length and cannot serve byte ranges: the
     * response advertises {@code Accept-Ranges: none}, and {@link #range} and
     * {@link #ifRange} are ignored.</p>
     *
     * <pre>{@code
     * ZipDownloadPlan plan = zipDownloadService.prepare(keys, ZipDownloadOptions.defaults());
     * StreamingResponseBody body = out -> zipDownloadService.write(plan, out);
     * return FileResponseBuilder.zip("photos.zip").body(body);
     * }</pre>
     *
     * @param filename download filename, e.g. {@code photos.zip}
     * @return a new builder
     * @since 0.2.4
     */
    public static FileResponseBuilder zip(String filename) {
        FileResponseBuilder builder = new FileResponseBuilder(filename, FileFetchAction.DOWNLOAD);
        builder.contentType = "application/zip";
        builder.rangesSupported = false;
        return builder;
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
        builder.eTag = isValidOpaqueTag(metadata.checksum()) ? quote(metadata.checksum()) : null;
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
     * Sets the {@code ETag} response header, used to answer
     * {@code If-None-Match} and {@code If-Range}.
     *
     * <p>Accepts an unquoted value ({@code abc}), a quoted strong tag
     * ({@code "abc"}) or a weak tag ({@code W/"abc"}); an unquoted value is
     * sent as a strong tag. {@code null} removes the tag, including the one
     * the {@link FileMetadata} factories set from the checksum.</p>
     *
     * @param eTag the entity tag, or null for none
     * @return this builder
     * @throws IllegalArgumentException if the value is not a valid entity tag
     * @since 0.2.4
     */
    public FileResponseBuilder eTag(@Nullable String eTag) {
        if (eTag == null) {
            this.eTag = null;
            return this;
        }
        String tag = eTag.startsWith("\"") || eTag.startsWith("W/\"") ? eTag : quote(eTag);
        List<String> parsed = parseEntityTags(tag);
        if (parsed == null || parsed.size() != 1) {
            throw new IllegalArgumentException("Invalid entity tag: " + eTag);
        }
        this.eTag = tag;
        return this;
    }

    /**
     * Sets the {@code Last-Modified} response header (sent at second
     * precision), used to answer {@code If-Modified-Since} and a date-valued
     * {@code If-Range}.
     *
     * @param lastModified the last modification time, or null for none
     * @return this builder
     * @since 0.2.4
     */
    public FileResponseBuilder lastModified(@Nullable Instant lastModified) {
        this.lastModified = lastModified == null ? null : lastModified.truncatedTo(ChronoUnit.SECONDS);
        return this;
    }

    /**
     * Sets the request's {@code If-None-Match} header value. When it matches
     * the {@link #eTag(String) ETag} (weak comparison) or is {@code *}, the
     * response is {@code 304 Not Modified}.
     *
     * @param ifNoneMatch the header value, or null when absent
     * @return this builder
     * @since 0.2.4
     */
    public FileResponseBuilder ifNoneMatch(@Nullable String ifNoneMatch) {
        this.ifNoneMatch = ifNoneMatch;
        return this;
    }

    /**
     * Sets the request's {@code If-Modified-Since} header value. When
     * {@code If-None-Match} is absent and the {@link #lastModified(Instant)
     * last modification time} is not after this date, the response is
     * {@code 304 Not Modified}. An invalid date is ignored.
     *
     * @param ifModifiedSince the header value (an HTTP-date), or null when absent
     * @return this builder
     * @since 0.2.4
     */
    public FileResponseBuilder ifModifiedSince(@Nullable String ifModifiedSince) {
        this.ifModifiedSince = ifModifiedSince;
        return this;
    }

    /**
     * Sets the request's {@code If-Range} header value. The {@link #range(String)
     * Range} is honoured only when it matches the current validator: an entity
     * tag must equal the {@link #eTag(String) ETag} by strong comparison, a date
     * must equal the {@link #lastModified(Instant) last modification time}.
     * Otherwise the full content is sent with {@code 200}.
     *
     * @param ifRange the header value, or null when absent
     * @return this builder
     * @since 0.2.4
     */
    public FileResponseBuilder ifRange(@Nullable String ifRange) {
        this.ifRange = ifRange;
        return this;
    }

    /**
     * Reads {@code Range}, {@code If-None-Match}, {@code If-Modified-Since}
     * and {@code If-Range} from the request headers, replacing values set
     * before. Works with Spring MVC ({@code @RequestHeader HttpHeaders}) and
     * WebFlux ({@code request.getHeaders()}).
     *
     * @param requestHeaders the request headers
     * @return this builder
     * @since 0.2.4
     */
    public FileResponseBuilder requestHeaders(HttpHeaders requestHeaders) {
        Objects.requireNonNull(requestHeaders, "requestHeaders");
        this.rangeHeaderValue = requestHeaders.getFirst(HttpHeaders.RANGE);
        // HttpHeaders.get(...) differs between Spring 6 (Object) and 7 (String),
        // so a call compiled against one fails on the other; forEach does not.
        List<String> noneMatch = new ArrayList<>();
        requestHeaders.forEach((name, values) -> {
            if (HttpHeaders.IF_NONE_MATCH.equalsIgnoreCase(name)) {
                noneMatch.addAll(values);
            }
        });
        this.ifNoneMatch = noneMatch.isEmpty() ? null : String.join(", ", noneMatch);
        this.ifModifiedSince = requestHeaders.getFirst(HttpHeaders.IF_MODIFIED_SINCE);
        this.ifRange = requestHeaders.getFirst(HttpHeaders.IF_RANGE);
        return this;
    }

    /**
     * Returns whether the supplied conditional request headers make this a
     * {@code 304 Not Modified} response. Check it before loading the file to
     * avoid opening content that will not be sent.
     *
     * @return true if the response is {@code 304 Not Modified}
     * @since 0.2.4
     */
    public boolean isNotModified() {
        if (ifNoneMatch != null) {
            if (ifNoneMatch.trim().equals("*")) {
                return true;
            }
            if (eTag == null) {
                return false;
            }
            List<String> tags = parseEntityTags(ifNoneMatch);
            if (tags == null) {
                return false;
            }
            String current = opaqueTag(eTag);
            for (String tag : tags) {
                if (opaqueTag(tag).equals(current)) {
                    return true;
                }
            }
            return false;
        }
        if (ifModifiedSince != null && lastModified != null) {
            Instant since = parseHttpDate(ifModifiedSince);
            return since != null && !lastModified.isAfter(since);
        }
        return false;
    }

    private @Nullable String effectiveRange() {
        if (!rangesSupported) {
            return null;
        }
        if (rangeHeaderValue == null || ifRange == null) {
            return rangeHeaderValue;
        }
        String condition = ifRange.trim();
        boolean matches;
        if (condition.startsWith("\"") || condition.startsWith("W/")) {
            // Strong comparison: a weak tag on either side never matches.
            matches = eTag != null && !eTag.startsWith("W/") && condition.equals(eTag);
        } else {
            Instant date = parseHttpDate(condition);
            matches = date != null && lastModified != null && date.equals(lastModified);
        }
        return matches ? rangeHeaderValue : null;
    }

    /**
     * Builds the {@link ResponseEntity.BodyBuilder} with all configured headers.
     * Call {@code .body(resource)} on the result to complete the response.
     *
     * @return configured ResponseEntity.BodyBuilder
     */
    public ResponseEntity.BodyBuilder toResponseBuilder() {
        if (isNotModified()) {
            return notModifiedResponse();
        }
        String range = effectiveRange();
        if (range != null && contentLength != null) {
            try {
                ByteRange byteRange = ByteRange.parse(range, contentLength);
                return buildRangeResponse(byteRange);
            } catch (FileStorageException e) {
                // 416 Range Not Satisfiable
                return unsatisfiableResponse();
            }
        }

        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, buildContentDisposition())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.ACCEPT_RANGES, rangesSupported ? "bytes" : "none");

        if (contentType != null) {
            builder.header(HttpHeaders.CONTENT_TYPE, contentType);
        }
        if (contentLength != null) {
            builder.contentLength(contentLength);
        }
        applyCacheHeaders(builder);

        return builder;
    }

    private ResponseEntity.BodyBuilder notModifiedResponse() {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(HttpStatus.NOT_MODIFIED);
        applyCacheHeaders(builder);
        return builder;
    }

    private void applyCacheHeaders(ResponseEntity.BodyBuilder builder) {
        if (eTag != null) {
            builder.header(HttpHeaders.ETAG, eTag);
        }
        if (lastModified != null) {
            builder.lastModified(lastModified);
        }
        if (cacheDuration != null) {
            builder.cacheControl(CacheControl.maxAge(cacheDuration));
        }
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
        applyCacheHeaders(builder);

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
     * are not leaked. The same applies to a {@code 304 Not Modified}
     * response (see {@link #isNotModified()}).</p>
     *
     * @param body response body (typically a Spring {@link Resource})
     * @return complete ResponseEntity
     * @param <T> the body type
     */
    public <T> ResponseEntity<T> body(T body) {
        if (isNotModified()) {
            closeQuietly(body);
            return notModifiedResponse().build();
        }
        String rangeValue = effectiveRange();
        if (rangeValue != null && contentLength != null) {
            ByteRange range;
            try {
                range = ByteRange.parse(rangeValue, contentLength);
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

    private static String quote(String opaque) {
        return "\"" + opaque + "\"";
    }

    /** The tag without its weak marker, quotes included. */
    private static String opaqueTag(String tag) {
        return tag.startsWith("W/") ? tag.substring(2) : tag;
    }

    /** etagc = %x21 / %x23-7E / obs-text; obs-text is not accepted here. */
    private static boolean isValidOpaqueTag(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x21 || c == '"' || c > 0x7E) {
                return false;
            }
        }
        return true;
    }

    /**
     * Parses a comma-separated list of entity tags ({@code "a", W/"b"}).
     * Returns null if the value is malformed or holds no tag.
     */
    private static @Nullable List<String> parseEntityTags(String value) {
        List<String> tags = new ArrayList<>();
        int i = 0;
        int n = value.length();
        while (i < n) {
            char c = value.charAt(i);
            if (c == ' ' || c == '\t' || c == ',') {
                i++;
                continue;
            }
            int start = i;
            if (value.startsWith("W/", i)) {
                i += 2;
            }
            if (i >= n || value.charAt(i) != '"') {
                return null;
            }
            int close = value.indexOf('"', i + 1);
            if (close < 0 || !isValidOpaqueTag(value.substring(i + 1, close))) {
                return null;
            }
            tags.add(value.substring(start, close + 1));
            i = close + 1;
            if (i < n && value.charAt(i) != ',' && value.charAt(i) != ' ' && value.charAt(i) != '\t') {
                return null;
            }
        }
        return tags.isEmpty() ? null : tags;
    }

    /** Parses an HTTP-date (IMF-fixdate, RFC 850 or asctime); null if invalid. */
    private static @Nullable Instant parseHttpDate(String value) {
        HttpHeaders parser = new HttpHeaders();
        parser.set(HttpHeaders.DATE, value.trim());
        try {
            long millis = parser.getFirstDate(HttpHeaders.DATE);
            return millis < 0 ? null : Instant.ofEpochMilli(millis);
        } catch (IllegalArgumentException e) {
            return null;
        }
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
