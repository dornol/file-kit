package io.github.dornol.filekit.download;

import org.junit.jupiter.api.Test;

import java.util.zip.Deflater;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ZipDownloadOptionsTest {

    @Test
    void defaults() {
        ZipDownloadOptions options = ZipDownloadOptions.defaults();
        assertEquals(1000, options.maxFiles());
        assertEquals(4L * 1024 * 1024 * 1024, options.maxTotalBytes());
        assertEquals(Deflater.DEFAULT_COMPRESSION, options.compressionLevel());
        assertEquals(ZipFailurePolicy.ABORT, options.failurePolicy());
        assertEquals("_errors.txt", options.errorReportName());
    }

    @Test
    void withers_changeOneComponent() {
        ZipDownloadOptions base = ZipDownloadOptions.defaults();

        assertEquals(new ZipDownloadOptions(5, base.maxTotalBytes(), -1, ZipFailurePolicy.ABORT, "_errors.txt"),
                base.withMaxFiles(5));
        assertEquals(7, base.withMaxTotalBytes(7).maxTotalBytes());
        assertEquals(0, base.withCompressionLevel(0).compressionLevel());
        assertEquals(ZipFailurePolicy.SKIP_UNAVAILABLE,
                base.withFailurePolicy(ZipFailurePolicy.SKIP_UNAVAILABLE).failurePolicy());
        assertEquals("x/report.txt", base.withErrorReportName("x/report.txt").errorReportName());
        ZipDownloadOptions chained = base.withMaxFiles(3).withCompressionLevel(9);
        assertEquals(3, chained.maxFiles());
        assertEquals(9, chained.compressionLevel());
        assertEquals(1000, base.maxFiles(), "the original is unchanged");
    }

    @Test
    void rejectsInvalidLimits() {
        ZipDownloadOptions base = ZipDownloadOptions.defaults();
        assertThrows(IllegalArgumentException.class, () -> base.withMaxFiles(0));
        assertThrows(IllegalArgumentException.class, () -> base.withMaxFiles(-1));
        assertThrows(IllegalArgumentException.class, () -> base.withMaxTotalBytes(0));
        assertThrows(IllegalArgumentException.class, () -> base.withCompressionLevel(-2));
        assertThrows(IllegalArgumentException.class, () -> base.withCompressionLevel(10));
        assertDoesNotThrow(() -> base.withCompressionLevel(-1));
        assertDoesNotThrow(() -> base.withCompressionLevel(9));
    }

    @Test
    void rejectsNulls() {
        ZipDownloadOptions base = ZipDownloadOptions.defaults();
        assertThrows(NullPointerException.class, () -> base.withFailurePolicy(null));
        assertThrows(NullPointerException.class, () -> base.withErrorReportName(null));
    }

    @Test
    void rejectsUnsafeReportName() {
        ZipDownloadOptions base = ZipDownloadOptions.defaults();
        for (String bad : new String[]{"", "/abs.txt", "../x.txt", "a\\b.txt", "dir/", "a//b"}) {
            assertThrows(IllegalArgumentException.class, () -> base.withErrorReportName(bad), bad);
        }
    }
}
