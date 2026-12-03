package io.github.dornol.filekit.integration;

import io.github.dornol.filekit.domain.FileFormat;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.download.FileDownloadService;
import io.github.dornol.filekit.download.ZipDownloadOptions;
import io.github.dornol.filekit.download.ZipDownloadPlan;
import io.github.dornol.filekit.download.ZipDownloadResult;
import io.github.dornol.filekit.download.ZipDownloadService;
import io.github.dornol.filekit.download.ZipEntryRequest;
import io.github.dornol.filekit.download.ZipFailurePolicy;
import io.github.dornol.filekit.spi.ChecksumCalculator;
import io.github.dornol.filekit.spi.Sha256ChecksumCalculator;
import io.github.dornol.filekit.storage.FileStorageException;
import io.github.dornol.filekit.storage.FileStorageResolver;
import io.github.dornol.filekit.storage.memory.InMemoryFileStorage;
import io.github.dornol.filekit.test.InMemoryMetadataRepository;
import io.github.dornol.filekit.test.TestFileSource;
import io.github.dornol.filekit.upload.FileUploadService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Upload → ZIP download with real implementations (no mocks).
 */
class ZipDownloadIntegrationTest {

    enum StorageType { MEMORY }

    private InMemoryFileStorage storage;
    private FileUploadService uploadService;
    private ZipDownloadService zipService;

    @BeforeEach
    void setUp() {
        storage = new InMemoryFileStorage(StorageType.MEMORY);
        InMemoryMetadataRepository repository = new InMemoryMetadataRepository();
        ChecksumCalculator checksums = new Sha256ChecksumCalculator();
        FileStorageResolver resolver = new FileStorageResolver(List.of(storage));
        uploadService = FileUploadService.builder(checksums, repository,
                is -> new FileFormat("text/plain", "txt", "text"), resolver).build();
        zipService = new ZipDownloadService(FileDownloadService.builder(repository, resolver)
                .checksumCalculator(checksums).build());
    }

    private FileMetadata upload(String name, String content) throws IOException {
        return uploadService.upload(new TestFileSource(name, content.getBytes(StandardCharsets.UTF_8)),
                StorageType.MEMORY, "docs");
    }

    private static Map<String, String> unzip(byte[] zip) throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
                entries.put(entry.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return entries;
    }

    @Test
    void uploadedFiles_areZippedWithVerifiedContent() throws IOException {
        FileMetadata a = upload("report.txt", "first");
        FileMetadata b = upload("report.txt", "second");
        FileMetadata c = upload("notes.txt", "third");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ZipDownloadResult result = zipService.write(zipService.prepareEntries(List.of(
                ZipEntryRequest.of(a.key()),
                ZipEntryRequest.of(b.key()),
                ZipEntryRequest.of(c.key(), "misc/notes.txt")), ZipDownloadOptions.defaults()), out);

        assertEquals(Map.of("report.txt", "first", "report (1).txt", "second", "misc/notes.txt", "third"),
                unzip(out.toByteArray()));
        assertEquals(3, result.writtenCount());
    }

    @Test
    void objectDeletedFromStorage_isSkippedOrAborts() throws IOException {
        FileMetadata a = upload("a.txt", "alpha");
        FileMetadata b = upload("b.txt", "bravo");
        storage.delete(b);

        ByteArrayOutputStream skippedOut = new ByteArrayOutputStream();
        ZipDownloadResult result = zipService.write(zipService.prepare(List.of(a.key(), b.key()),
                ZipDownloadOptions.defaults().withFailurePolicy(ZipFailurePolicy.SKIP_UNAVAILABLE)), skippedOut);

        Map<String, String> entries = unzip(skippedOut.toByteArray());
        assertEquals("alpha", entries.get("a.txt"));
        assertTrue(entries.get("_errors.txt").contains("b.txt"));
        assertEquals(1, result.skipped().size());

        ZipDownloadPlan plan = zipService.prepare(List.of(a.key(), b.key()), ZipDownloadOptions.defaults());
        assertThrows(FileStorageException.class, () -> zipService.write(plan, new ByteArrayOutputStream()));
    }
}
