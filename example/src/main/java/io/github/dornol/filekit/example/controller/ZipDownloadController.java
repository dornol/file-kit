package io.github.dornol.filekit.example.controller;

import io.github.dornol.filekit.download.ZipDownloadOptions;
import io.github.dornol.filekit.download.ZipDownloadPlan;
import io.github.dornol.filekit.download.ZipDownloadService;
import io.github.dornol.filekit.download.ZipFailurePolicy;
import io.github.dornol.filekit.spring.download.FileResponseBuilder;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.util.List;

@RestController
public class ZipDownloadController {

    private final ZipDownloadService zipDownloadService;

    public ZipDownloadController(ZipDownloadService zipDownloadService) {
        this.zipDownloadService = zipDownloadService;
    }

    public record ZipRequest(List<String> fileKeys, boolean skipUnavailable) {
    }

    /**
     * Streams the requested files as one ZIP.
     *
     * <p>A real application checks here that the caller may read every key.
     * {@code prepare} runs before the response is committed, so missing files
     * (404) and exceeded limits (413) are reported as ordinary errors.</p>
     */
    @PostMapping("/files/zip")
    public ResponseEntity<StreamingResponseBody> zip(@RequestBody ZipRequest request) {
        ZipDownloadOptions options = ZipDownloadOptions.defaults()
                .withMaxFiles(100)
                .withFailurePolicy(request.skipUnavailable()
                        ? ZipFailurePolicy.SKIP_UNAVAILABLE
                        : ZipFailurePolicy.ABORT);
        ZipDownloadPlan plan = zipDownloadService.prepare(request.fileKeys(), options);

        StreamingResponseBody body = out -> zipDownloadService.write(plan, out);
        return FileResponseBuilder.zip("files.zip").body(body);
    }
}
