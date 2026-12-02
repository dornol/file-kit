package io.github.dornol.filekit.spring.download;

import io.github.dornol.filekit.domain.FileFormat;
import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.io.ChecksumVerifyingInputStream;
import io.github.dornol.filekit.spi.Sha256ChecksumCalculator;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpOutputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.ResourceHttpMessageConverter;
import org.springframework.http.ResponseEntity;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileResponseBuilderTest {

    enum S { LOCAL }

    private final FileMetadata metadata = new FileMetadata(
            "key", "report.pdf", 1024, "chk",
            new FileFormat("application/pdf", "pdf", "application"),
            new FileLocation("bucket", "key.pdf", S.LOCAL)
    );

    // ── Download factory ─────────────────────────────────────────────

    @Nested
    class DownloadFactory {

        @Test
        void rangeBody_containsOnlyRequestedBytes() throws Exception {
            Resource resource = new ByteArrayResource("0123456789".getBytes(StandardCharsets.UTF_8));

            ResponseEntity<Resource> response = FileResponseBuilder.download("file.txt")
                    .contentLength(10)
                    .range("bytes=2-5")
                    .body(resource);

            assertThat(response.getStatusCode().value()).isEqualTo(206);
            assertThat(new String(response.getBody().getInputStream().readAllBytes(), StandardCharsets.UTF_8))
                    .isEqualTo("2345");
        }

        @Test
        void setsAttachmentDisposition() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata).body("data");

            String cd = response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
            assertThat(cd).startsWith("attachment;");
            assertThat(cd).contains("report.pdf");
        }

        @Test
        void setsContentTypeFromMetadata() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata).body("data");

            assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE))
                    .isEqualTo("application/pdf");
        }

        @Test
        void setsContentLengthFromMetadata() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata).body("data");

            assertThat(response.getHeaders().getContentLength()).isEqualTo(1024);
        }

        @Test
        void withCustomFilename() {
            ResponseEntity<String> response = FileResponseBuilder.download("custom.xlsx")
                    .contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                    .body("data");

            String cd = response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
            assertThat(cd).contains("custom.xlsx");
        }

        @Test
        void setsNosniffHeader() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata).body("data");

            assertThat(response.getHeaders().getFirst("X-Content-Type-Options"))
                    .isEqualTo("nosniff");
        }
    }

    // ── Inline factory ───────────────────────────────────────────────

    @Nested
    class InlineFactory {

        @Test
        void setsInlineDisposition() {
            ResponseEntity<String> response = FileResponseBuilder.inline(metadata).body("data");

            String cd = response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
            assertThat(cd).startsWith("inline;");
        }

        @Test
        void setsContentTypeFromMetadata() {
            ResponseEntity<String> response = FileResponseBuilder.inline(metadata).body("data");

            assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE))
                    .isEqualTo("application/pdf");
        }

        @Test
        void withCustomFilename() {
            ResponseEntity<String> response = FileResponseBuilder.inline("preview.pdf").body("data");

            String cd = response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
            assertThat(cd).startsWith("inline;");
            assertThat(cd).contains("preview.pdf");
        }
    }

    // ── Null/invalid parameter validation ────────────────────────────

    @Nested
    class ParameterValidation {

        @Test
        void download_nullStringFilename_throws() {
            assertThatThrownBy(() -> FileResponseBuilder.download((String) null))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessage("filename");
        }

        @Test
        void inline_nullStringFilename_throws() {
            assertThatThrownBy(() -> FileResponseBuilder.inline((String) null))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessage("filename");
        }

        @Test
        void contentLength_negative_throws() {
            assertThatThrownBy(() -> FileResponseBuilder.download("file.txt").contentLength(-1))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("-1");
        }

        @Test
        void contentLength_negativeMax_throws() {
            assertThatThrownBy(() -> FileResponseBuilder.download("file.txt").contentLength(Long.MIN_VALUE))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void contentLength_zero_allowed() {
            ResponseEntity<String> response = FileResponseBuilder.download("file.txt")
                    .contentLength(0)
                    .body("data");

            assertThat(response.getHeaders().getContentLength()).isEqualTo(0);
        }

        @Test
        void cache_null_throws() {
            assertThatThrownBy(() -> FileResponseBuilder.download("file.txt").cache(null))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessage("duration");
        }
    }

    // ── Cache control ────────────────────────────────────────────────

    @Nested
    class CacheControl {

        @Test
        void cache_setsCacheControlHeader() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata)
                    .cache(Duration.ofHours(1))
                    .body("data");

            assertThat(response.getHeaders().getCacheControl()).contains("max-age=3600");
        }

        @Test
        void cache_zeroDuration() {
            ResponseEntity<String> response = FileResponseBuilder.download("file.txt")
                    .cache(Duration.ZERO)
                    .body("data");

            assertThat(response.getHeaders().getCacheControl()).contains("max-age=0");
        }

        @Test
        void noCache_noCacheControlHeader() {
            ResponseEntity<String> response = FileResponseBuilder.download("file.txt")
                    .body("data");

            assertThat(response.getHeaders().getCacheControl()).isNull();
        }
    }

    // ── Filename sanitization ────────────────────────────────────────

    @Nested
    class FilenameSanitization {

        @Test
        void crlfStripped() {
            ResponseEntity<String> response = FileResponseBuilder
                    .download("malicious\r\nX-Injected: true")
                    .contentType("text/plain")
                    .body("data");

            String cd = response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
            assertThat(cd).doesNotContain("\r");
            assertThat(cd).doesNotContain("\n");
            assertThat(cd).contains("malicious");
        }

        @Test
        void nullByteStripped() {
            ResponseEntity<String> response = FileResponseBuilder
                    .download("file\u0000.txt")
                    .body("data");

            String cd = response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
            assertThat(cd).doesNotContain("\u0000");
            assertThat(cd).contains("file");
        }

        @Test
        void tabStripped() {
            ResponseEntity<String> response = FileResponseBuilder
                    .download("file\t.txt")
                    .body("data");

            String cd = response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
            assertThat(cd).doesNotContain("\t");
        }

        private String dispositionFor(String name) {
            FileMetadata file = new FileMetadata(
                    "key", name, 100, "chk",
                    new FileFormat("application/pdf", "pdf", "application"),
                    new FileLocation("bucket", "key.pdf", S.LOCAL));
            return FileResponseBuilder.download(file).body("data")
                    .getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
        }

        private static String extValue(String disposition) {
            return disposition.substring(disposition.indexOf("filename*=UTF-8''") + "filename*=UTF-8''".length());
        }

        @Test
        void asterisk_percentEncodedInExtValue() {
            String cd = dispositionFor("a*b.pdf");

            assertThat(extValue(cd)).isEqualTo("a%2Ab.pdf");
            assertThat(cd).contains("filename=\"a*b.pdf\""); // quoted fallback may keep it
        }

        @ParameterizedTest
        @ValueSource(strings = {"a*b.pdf", "보고서 (최종)*.pdf", "x'y\"z;.pdf", "100% done~!.pdf", "a+b=c&d.pdf"})
        void extValue_containsOnlyRfc5987AttrCharsOrPctEncoded(String name) {
            String value = extValue(dispositionFor(name));

            assertThat(value).matches("([A-Za-z0-9!#$&+\\-.^_`|~]|%[0-9A-F]{2})+");
            assertThat(URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8)).isEqualTo(name);
        }

        @Test
        void koreanFilename_encodedInHeader() {
            FileMetadata koreanFile = new FileMetadata(
                    "key", "보고서.pdf", 100, "chk",
                    new FileFormat("application/pdf", "pdf", "application"),
                    new FileLocation("bucket", "key.pdf", S.LOCAL)
            );

            ResponseEntity<String> response = FileResponseBuilder.download(koreanFile).body("data");

            String cd = response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
            // ASCII fallback should replace Korean chars with _
            assertThat(cd).contains("filename=\"___.pdf\"");
            // UTF-8 encoded filename should be present
            assertThat(cd).contains("filename*=UTF-8''");
        }

        @Test
        void japaneseFilename_encodedInHeader() {
            FileMetadata japaneseFile = new FileMetadata(
                    "key", "テスト.xlsx", 100, "chk",
                    new FileFormat("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            "xlsx", "application"),
                    new FileLocation("bucket", "key.xlsx", S.LOCAL)
            );

            ResponseEntity<String> response = FileResponseBuilder.download(japaneseFile).body("data");

            String cd = response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
            assertThat(cd).contains("filename*=UTF-8''");
        }

        @Test
        void filenameWithSpaces_encoded() {
            ResponseEntity<String> response = FileResponseBuilder
                    .download("my report.pdf")
                    .body("data");

            String cd = response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
            assertThat(cd).contains("my report.pdf");
            assertThat(cd).contains("my%20report.pdf");
        }
    }

    // ── Builder chaining ─────────────────────────────────────────────

    @Nested
    class BuilderChaining {

        @Test
        void toResponseBuilder_returnsBodyBuilder() {
            ResponseEntity.BodyBuilder builder = FileResponseBuilder.download("file.txt")
                    .contentType("text/plain")
                    .toResponseBuilder();

            ResponseEntity<String> response = builder.body("content");
            assertThat(response.getStatusCode().value()).isEqualTo(200);
        }

        @Test
        void allOptions_combined() {
            ResponseEntity<String> response = FileResponseBuilder.download("report.csv")
                    .contentType("text/csv")
                    .contentLength(500)
                    .cache(Duration.ofMinutes(30))
                    .body("csv-data");

            assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE)).isEqualTo("text/csv");
            assertThat(response.getHeaders().getContentLength()).isEqualTo(500);
            assertThat(response.getHeaders().getCacheControl()).contains("max-age=1800");
            String cd = response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
            assertThat(cd).contains("report.csv");
        }

        @Test
        void noContentType_headerAbsent() {
            ResponseEntity<String> response = FileResponseBuilder.download("file.txt")
                    .body("data");

            assertThat(response.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        }

        @Test
        void noContentLength_headerAbsent() {
            ResponseEntity<String> response = FileResponseBuilder.download("file.txt")
                    .body("data");

            assertThat(response.getHeaders().getContentLength()).isEqualTo(-1);
        }
    }

    // ── Range request support ────────────────────────────────────────

    @Nested
    class RangeRequest {

        @Test
        void noRange_returns200WithAcceptRanges() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata).body("data");

            assertThat(response.getStatusCode().value()).isEqualTo(200);
            assertThat(response.getHeaders().getFirst(HttpHeaders.ACCEPT_RANGES)).isEqualTo("bytes");
        }

        @Test
        void validRange_returns206() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata)
                    .range("bytes=0-499")
                    .body("data");

            assertThat(response.getStatusCode().value()).isEqualTo(206);
            assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_RANGE))
                    .isEqualTo("bytes 0-499/1024");
            assertThat(response.getHeaders().getContentLength()).isEqualTo(500);
        }

        @Test
        void openEndedRange_returns206() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata)
                    .range("bytes=500-")
                    .body("data");

            assertThat(response.getStatusCode().value()).isEqualTo(206);
            assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_RANGE))
                    .isEqualTo("bytes 500-1023/1024");
            assertThat(response.getHeaders().getContentLength()).isEqualTo(524);
        }

        @Test
        void suffixRange_returns206() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata)
                    .range("bytes=-100")
                    .body("data");

            assertThat(response.getStatusCode().value()).isEqualTo(206);
            assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_RANGE))
                    .isEqualTo("bytes 924-1023/1024");
            assertThat(response.getHeaders().getContentLength()).isEqualTo(100);
        }

        @Test
        void singleByteRange_returns206() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata)
                    .range("bytes=0-0")
                    .body("data");

            assertThat(response.getStatusCode().value()).isEqualTo(206);
            assertThat(response.getHeaders().getContentLength()).isEqualTo(1);
            assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_RANGE))
                    .isEqualTo("bytes 0-0/1024");
        }

        @Test
        void invalidRange_returns416() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata)
                    .range("bytes=2000-3000")
                    .body("data");

            assertThat(response.getStatusCode().value()).isEqualTo(416);
            assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_RANGE))
                    .isEqualTo("bytes */1024");
        }

        @Test
        void multiRange_returns416() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata)
                    .range("bytes=0-100,200-300")
                    .body("data");

            assertThat(response.getStatusCode().value()).isEqualTo(416);
        }

        @Test
        void malformedRange_returns416() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata)
                    .range("bytes=abc-def")
                    .body("data");

            assertThat(response.getStatusCode().value()).isEqualTo(416);
        }

        @Test
        void invalidPrefix_returns416() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata)
                    .range("items=0-499")
                    .body("data");

            assertThat(response.getStatusCode().value()).isEqualTo(416);
        }

        @Test
        void nullRange_returns200() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata)
                    .range(null)
                    .body("data");

            assertThat(response.getStatusCode().value()).isEqualTo(200);
        }

        @Test
        void rangeWithoutContentLength_returns200() {
            ResponseEntity<String> response = FileResponseBuilder.download("file.txt")
                    .range("bytes=0-499")
                    .body("data");

            // Without contentLength, range cannot be applied
            assertThat(response.getStatusCode().value()).isEqualTo(200);
        }

        @Test
        void validRange_preservesContentType() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata)
                    .range("bytes=0-99")
                    .body("data");

            assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE))
                    .isEqualTo("application/pdf");
        }

        @Test
        void validRange_hasAcceptRanges() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata)
                    .range("bytes=0-99")
                    .body("data");

            assertThat(response.getHeaders().getFirst(HttpHeaders.ACCEPT_RANGES)).isEqualTo("bytes");
        }

        @Test
        void validRange_setsNosniffHeader() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata)
                    .range("bytes=0-99")
                    .body("data");

            assertThat(response.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        }

        @Test
        void validRange_setsContentDisposition() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata)
                    .range("bytes=0-99")
                    .body("data");

            String cd = response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
            assertThat(cd).startsWith("attachment;");
            assertThat(cd).contains("report.pdf");
        }

        @Test
        void validRange_withCache() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata)
                    .cache(Duration.ofHours(1))
                    .range("bytes=0-99")
                    .body("data");

            assertThat(response.getStatusCode().value()).isEqualTo(206);
            assertThat(response.getHeaders().getCacheControl()).contains("max-age=3600");
        }

        @Test
        void inline_withRange_returns206() {
            ResponseEntity<String> response = FileResponseBuilder.inline(metadata)
                    .range("bytes=0-499")
                    .body("data");

            assertThat(response.getStatusCode().value()).isEqualTo(206);
            String cd = response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
            assertThat(cd).startsWith("inline;");
        }

        @Test
        void rangeEndExceedsSize_clampedTo206() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata)
                    .range("bytes=0-9999")
                    .body("data");

            assertThat(response.getStatusCode().value()).isEqualTo(206);
            assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_RANGE))
                    .isEqualTo("bytes 0-1023/1024");
            assertThat(response.getHeaders().getContentLength()).isEqualTo(1024);
        }

        // ── 416 must not carry the file body ──

        @Test
        void unsatisfiableRange_resourceBody_returns416WithoutBody() {
            Resource resource = new ByteArrayResource(new byte[1024]);

            ResponseEntity<Resource> response = FileResponseBuilder.download(metadata)
                    .range("bytes=2000-3000")
                    .body(resource);

            assertThat(response.getStatusCode().value()).isEqualTo(416);
            assertThat(response.getBody()).isNull();
            assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_RANGE))
                    .isEqualTo("bytes */1024");
        }

        @Test
        void unsatisfiableRange_nonResourceBody_returns416WithoutBody() {
            ResponseEntity<String> response = FileResponseBuilder.download(metadata)
                    .range("bytes=abc-def")
                    .body("data");

            assertThat(response.getStatusCode().value()).isEqualTo(416);
            assertThat(response.getBody()).isNull();
        }

        @Test
        void unsatisfiableRange_closesInputStreamResourceStream() {
            TrackingInputStream stream = new TrackingInputStream(new byte[1024]);

            ResponseEntity<Resource> response = FileResponseBuilder.download(metadata)
                    .range("bytes=5000-")
                    .body(new InputStreamResource(stream));

            assertThat(response.getStatusCode().value()).isEqualTo(416);
            assertThat(stream.closed).isTrue();
        }

        @Test
        void unsatisfiableRange_closesAutoCloseableBody() {
            TrackingInputStream stream = new TrackingInputStream(new byte[1024]);

            ResponseEntity<InputStream> response = FileResponseBuilder.download(metadata)
                    .range("bytes=5000-")
                    .body((InputStream) stream);

            assertThat(response.getStatusCode().value()).isEqualTo(416);
            assertThat(stream.closed).isTrue();
        }

        // ── Range with single-use streams (the documented usage) ──

        @Test
        void inputStreamResource_midRange_returnsRequestedBytes() throws Exception {
            byte[] data = "0123456789abcdefghij".getBytes(StandardCharsets.UTF_8);

            ResponseEntity<Resource> response = FileResponseBuilder.download("f.txt")
                    .contentLength(data.length)
                    .range("bytes=10-14")
                    .body(new InputStreamResource(new ByteArrayInputStream(data)));

            assertThat(response.getStatusCode().value()).isEqualTo(206);
            assertThat(response.getHeaders().getContentLength()).isEqualTo(5);
            assertThat(response.getBody().contentLength()).isEqualTo(5);
            assertThat(new String(response.getBody().getInputStream().readAllBytes(), StandardCharsets.UTF_8))
                    .isEqualTo("abcde");
        }

        @Test
        void rangeResource_contentLength_doesNotConsumeSingleUseStream() throws Exception {
            // Spring calls contentLength() when Content-Length is not preset; the
            // AbstractResource default would read (and exhaust) the InputStreamResource.
            byte[] data = "0123456789".getBytes(StandardCharsets.UTF_8);

            ResponseEntity<Resource> response = FileResponseBuilder.download("f.txt")
                    .contentLength(data.length)
                    .range("bytes=2-4")
                    .body(new InputStreamResource(new ByteArrayInputStream(data)));

            Resource body = response.getBody();
            assertThat(body.contentLength()).isEqualTo(3);
            assertThat(new String(body.getInputStream().readAllBytes(), StandardCharsets.UTF_8))
                    .isEqualTo("234");
        }

        @Test
        void suffixRange_onInputStreamResource_returnsTail() throws Exception {
            byte[] data = "0123456789".getBytes(StandardCharsets.UTF_8);

            ResponseEntity<Resource> response = FileResponseBuilder.download("f.txt")
                    .contentLength(data.length)
                    .range("bytes=-3")
                    .body(new InputStreamResource(new ByteArrayInputStream(data)));

            assertThat(new String(response.getBody().getInputStream().readAllBytes(), StandardCharsets.UTF_8))
                    .isEqualTo("789");
        }

        @Test
        void checksumVerifyingStream_midRange_works() throws Exception {
            // verify-checksum-on-download=true wraps content in ChecksumVerifyingInputStream;
            // Range seeking must not fail on it.
            byte[] data = "0123456789".getBytes(StandardCharsets.UTF_8);
            Sha256ChecksumCalculator calc = new Sha256ChecksumCalculator();
            InputStream verifying = new ChecksumVerifyingInputStream(
                    new ByteArrayInputStream(data), calc.newComputation(), calc.checksum(data), "k");

            ResponseEntity<Resource> response = FileResponseBuilder.download("f.txt")
                    .contentLength(data.length)
                    .range("bytes=4-6")
                    .body(new InputStreamResource(verifying));

            assertThat(response.getStatusCode().value()).isEqualTo(206);
            assertThat(new String(response.getBody().getInputStream().readAllBytes(), StandardCharsets.UTF_8))
                    .isEqualTo("456");
        }

        @Test
        void seekFailure_closesUnderlyingStream() {
            // Declared length larger than the actual content: seek runs past EOF.
            TrackingInputStream stream = new TrackingInputStream(new byte[3]);

            ResponseEntity<Resource> response = FileResponseBuilder.download("f.txt")
                    .contentLength(100)
                    .range("bytes=50-60")
                    .body(new InputStreamResource(stream));

            assertThatThrownBy(() -> response.getBody().getInputStream())
                    .isInstanceOf(IOException.class);
            assertThat(stream.closed).isTrue();
        }
    }

    // ── Written through Spring's ResourceHttpMessageConverter (what MVC does) ──

    @Nested
    class HttpWritePath {

        @Test
        void rangeResponse_writesExactlyRequestedBytes() throws Exception {
            byte[] data = "0123456789abcdefghij".getBytes(StandardCharsets.UTF_8);

            ResponseEntity<Resource> response = FileResponseBuilder.inline("f.txt")
                    .contentType("text/plain")
                    .contentLength(data.length)
                    .range("bytes=5-9")
                    .body(new InputStreamResource(new ByteArrayInputStream(data)));

            CapturingOutputMessage out = new CapturingOutputMessage();
            out.getHeaders().putAll(response.getHeaders());
            new ResourceHttpMessageConverter().write(response.getBody(), MediaType.TEXT_PLAIN, out);

            assertThat(out.body.toString(StandardCharsets.UTF_8)).isEqualTo("56789");
            assertThat(out.getHeaders().getContentLength()).isEqualTo(5);
        }

        @Test
        void rangeResponse_withoutPresetContentLength_usesRangeLength() throws Exception {
            // The converter computes Content-Length via contentLength() when the
            // header is absent; that must not drain the single-use stream.
            byte[] data = "0123456789".getBytes(StandardCharsets.UTF_8);

            ResponseEntity<Resource> response = FileResponseBuilder.inline("f.txt")
                    .contentLength(data.length)
                    .range("bytes=2-4")
                    .body(new InputStreamResource(new ByteArrayInputStream(data)));

            CapturingOutputMessage out = new CapturingOutputMessage();
            new ResourceHttpMessageConverter().write(response.getBody(), MediaType.TEXT_PLAIN, out);

            assertThat(out.getHeaders().getContentLength()).isEqualTo(3);
            assertThat(out.body.toString(StandardCharsets.UTF_8)).isEqualTo("234");
        }

        @Test
        void checksumVerifiedRange_writesRequestedBytes() throws Exception {
            byte[] data = "0123456789".getBytes(StandardCharsets.UTF_8);
            Sha256ChecksumCalculator calc = new Sha256ChecksumCalculator();
            InputStream verifying = new ChecksumVerifyingInputStream(
                    new ByteArrayInputStream(data), calc.newComputation(), calc.checksum(data), "k");

            ResponseEntity<Resource> response = FileResponseBuilder.inline("f.txt")
                    .contentLength(data.length)
                    .range("bytes=7-")
                    .body(new InputStreamResource(verifying));

            CapturingOutputMessage out = new CapturingOutputMessage();
            out.getHeaders().putAll(response.getHeaders());
            new ResourceHttpMessageConverter().write(response.getBody(), MediaType.TEXT_PLAIN, out);

            assertThat(out.body.toString(StandardCharsets.UTF_8)).isEqualTo("789");
        }
    }

    private static final class CapturingOutputMessage implements HttpOutputMessage {
        private final HttpHeaders headers = new HttpHeaders();
        final ByteArrayOutputStream body = new ByteArrayOutputStream();

        @Override
        public OutputStream getBody() {
            return body;
        }

        @Override
        public HttpHeaders getHeaders() {
            return headers;
        }
    }

    private static final class TrackingInputStream extends ByteArrayInputStream {
        boolean closed;

        TrackingInputStream(byte[] data) {
            super(data);
        }

        @Override
        public void close() throws IOException {
            closed = true;
            super.close();
        }
    }

    // ── Null validation ──────────────────────────────────────────────

    @Nested
    class NullValidation {

        @Test
        void download_nullMetadata_throws() {
            assertThatThrownBy(() -> FileResponseBuilder.download((FileMetadata) null))
                    .isInstanceOf(NullPointerException.class);
        }

        @Test
        void inline_nullMetadata_throws() {
            assertThatThrownBy(() -> FileResponseBuilder.inline((FileMetadata) null))
                    .isInstanceOf(NullPointerException.class);
        }
    }

    // ── Content-Disposition escaping ─────────────────────────────────

    @Nested
    class ContentDispositionEscaping {

        @Test
        void filenameWithDoubleQuote_isEscaped() {
            ResponseEntity<String> response = FileResponseBuilder.download("file\"name.txt")
                    .body("data");

            String cd = response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
            assertThat(cd).contains("filename=\"file\\\"name.txt\"");
        }

        @Test
        void filenameWithBackslash_isEscaped() {
            ResponseEntity<String> response = FileResponseBuilder.download("file\\name.txt")
                    .body("data");

            String cd = response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
            assertThat(cd).contains("filename=\"file\\\\name.txt\"");
        }

        @Test
        void filenameWithBothQuoteAndBackslash_isEscaped() {
            ResponseEntity<String> response = FileResponseBuilder.download("a\"b\\c.txt")
                    .body("data");

            String cd = response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
            assertThat(cd).contains("filename=\"a\\\"b\\\\c.txt\"");
        }
    }
}
