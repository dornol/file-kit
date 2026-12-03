package io.github.dornol.filekit.download;

import io.github.dornol.filekit.domain.FileFormat;
import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.storage.FileStorageException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZipDownloadResultTest {

    enum StorageType { LOCAL }

    private final FileStorageException cause =
            new FileStorageException(FileStorageException.DOWNLOAD_FAILED, "x");

    @Test
    void complete_whenNothingSkipped() {
        ZipDownloadResult result = new ZipDownloadResult(3, List.of());
        assertTrue(result.isComplete());
        assertEquals(3, result.writtenCount());
    }

    @Test
    void incomplete_whenSomethingSkipped() {
        ZipDownloadResult result = new ZipDownloadResult(0,
                List.of(new ZipDownloadResult.Skipped("k", "a.txt", cause)));
        assertFalse(result.isComplete());
    }

    @Test
    void skippedList_isCopiedAndUnmodifiable() {
        List<ZipDownloadResult.Skipped> source = new ArrayList<>();
        source.add(new ZipDownloadResult.Skipped("k", "a.txt", cause));
        ZipDownloadResult result = new ZipDownloadResult(0, source);

        source.clear();

        assertEquals(1, result.skipped().size(), "later changes to the source list must not leak in");
        assertThrows(UnsupportedOperationException.class, () -> result.skipped().clear());
    }

    @Test
    void rejectsInvalidComponents() {
        assertThrows(IllegalArgumentException.class, () -> new ZipDownloadResult(-1, List.of()));
        assertThrows(NullPointerException.class, () -> new ZipDownloadResult(0, null));
        assertThrows(NullPointerException.class, () -> new ZipDownloadResult.Skipped(null, "a", cause));
        assertThrows(NullPointerException.class, () -> new ZipDownloadResult.Skipped("k", null, cause));
        assertThrows(NullPointerException.class, () -> new ZipDownloadResult.Skipped("k", "a", null));
    }

    @Test
    void planEntry_rejectsNulls() {
        FileMetadata metadata = new FileMetadata("k", "a.txt", 1, "abc",
                new FileFormat("text/plain", "txt", "text"), new FileLocation("b", "o", StorageType.LOCAL));
        assertThrows(NullPointerException.class, () -> new ZipDownloadPlan.Entry(null, "a.txt"));
        assertThrows(NullPointerException.class, () -> new ZipDownloadPlan.Entry(metadata, null));
        assertEquals("a.txt", new ZipDownloadPlan.Entry(metadata, "a.txt").entryName());
    }
}
