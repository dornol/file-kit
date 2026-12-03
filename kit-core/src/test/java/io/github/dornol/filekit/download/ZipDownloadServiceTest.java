package io.github.dornol.filekit.download;

import io.github.dornol.filekit.domain.FileFormat;
import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.event.FileEventPublisher;
import io.github.dornol.filekit.spi.FileEncryptor;
import io.github.dornol.filekit.spi.FileEventListener;
import io.github.dornol.filekit.spi.FileMetadataRepository;
import io.github.dornol.filekit.spi.Sha256ChecksumCalculator;
import io.github.dornol.filekit.storage.FileStorage;
import io.github.dornol.filekit.storage.FileStorageException;
import io.github.dornol.filekit.storage.FileStorageResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ZipDownloadServiceTest {

    enum StorageType { LOCAL }

    private static final FileFormat TEXT = new FileFormat("text/plain", "txt", "text");

    private final FileMetadataRepository repository = mock(FileMetadataRepository.class);
    private final FileStorageResolver resolver = mock(FileStorageResolver.class);
    private final FileStorage storage = mock(FileStorage.class);
    private final FileEventListener listener = mock(FileEventListener.class);
    private final Map<String, FileMetadata> metadataByKey = new HashMap<>();
    private final Map<String, byte[]> contentByKey = new HashMap<>();

    private ZipDownloadService service;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        when(resolver.resolve(StorageType.LOCAL)).thenReturn(storage);
        when(repository.getByKey(any())).thenAnswer(inv -> {
            FileMetadata metadata = metadataByKey.get(inv.<String>getArgument(0));
            if (metadata == null) {
                throw new FileStorageException(FileStorageException.FILE_NOT_FOUND, "File not found");
            }
            return metadata;
        });
        when(storage.load(any())).thenAnswer(inv -> {
            FileMetadata metadata = inv.getArgument(0);
            byte[] content = contentByKey.get(metadata.key());
            if (content == null) {
                throw new FileStorageException(FileStorageException.DOWNLOAD_FAILED,
                        "Object missing at /secret/storage/path");
            }
            return new ByteArrayInputStream(content);
        });
        service = new ZipDownloadService(downloadService(null, null));
    }

    private FileDownloadService downloadService(Sha256ChecksumCalculator checksums, FileEncryptor encryptor) {
        FileDownloadService.Builder builder = FileDownloadService.builder(repository, resolver)
                .eventPublisher(new FileEventPublisher(List.of(listener)));
        if (checksums != null) {
            builder.checksumCalculator(checksums);
        }
        if (encryptor != null) {
            builder.fileEncryptor(encryptor);
        }
        return builder.build();
    }

    /** Stores a file whose checksum is its real SHA-256. */
    private FileMetadata file(String key, String name, String content) {
        return file(key, name, content.getBytes(StandardCharsets.UTF_8), null);
    }

    private FileMetadata file(String key, String name, byte[] content, String checksum) {
        String sum = checksum != null ? checksum : sha256(content);
        FileMetadata metadata = new FileMetadata(key, name, content.length, sum, TEXT,
                new FileLocation("bucket", "obj-" + key, StorageType.LOCAL));
        metadataByKey.put(key, metadata);
        contentByKey.put(key, content);
        return metadata;
    }

    /** Metadata exists, but the storage object does not. */
    private FileMetadata missingObject(String key, String name) {
        FileMetadata metadata = new FileMetadata(key, name, 3, "abc", TEXT,
                new FileLocation("bucket", "obj-" + key, StorageType.LOCAL));
        metadataByKey.put(key, metadata);
        return metadata;
    }

    private static String sha256(byte[] content) {
        var computation = new Sha256ChecksumCalculator().newComputation();
        computation.update(content, 0, content.length);
        return computation.finish();
    }

    /** Reads a ZIP through its central directory, as unzip tools do. */
    private Map<String, String> readZip(byte[] zip) throws IOException {
        Path file = Files.write(tempDir.resolve("out-" + System.nanoTime() + ".zip"), zip);
        Map<String, String> entries = new LinkedHashMap<>();
        try (ZipFile zipFile = new ZipFile(file.toFile(), StandardCharsets.UTF_8)) {
            for (ZipEntry entry : zipFile.stream().toList()) {
                try (InputStream in = zipFile.getInputStream(entry)) {
                    entries.put(entry.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
        return entries;
    }

    private void assertNotAValidZip(byte[] zip) throws IOException {
        Path file = Files.write(tempDir.resolve("broken-" + System.nanoTime() + ".zip"), zip);
        assertThrows(ZipException.class, () -> new ZipFile(file.toFile()).close(),
                "an aborted ZIP must not have a central directory");
    }

    private ZipDownloadOptions skipping() {
        return ZipDownloadOptions.defaults().withFailurePolicy(ZipFailurePolicy.SKIP_UNAVAILABLE);
    }

    @Nested
    class Writing {

        @Test
        void writesFilesInOrder_withTheirContent() throws IOException {
            file("k1", "a.txt", "alpha");
            file("k2", "b.txt", "bravo");
            file("k3", "c.txt", "");

            ZipDownloadPlan plan = service.prepare(List.of("k2", "k1", "k3"), ZipDownloadOptions.defaults());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ZipDownloadResult result = service.write(plan, out);

            Map<String, String> entries = readZip(out.toByteArray());
            assertEquals(List.of("b.txt", "a.txt", "c.txt"), new ArrayList<>(entries.keySet()));
            assertEquals("bravo", entries.get("b.txt"));
            assertEquals("alpha", entries.get("a.txt"));
            assertEquals("", entries.get("c.txt"));
            assertEquals(3, result.writtenCount());
            assertTrue(result.isComplete());
            assertEquals(10, plan.totalBytes());
        }

        @Test
        void samePlan_canBeWrittenAgain() throws IOException {
            file("k1", "a.txt", "alpha");
            ZipDownloadPlan plan = service.prepare(List.of("k1"), ZipDownloadOptions.defaults());

            ByteArrayOutputStream first = new ByteArrayOutputStream();
            ByteArrayOutputStream second = new ByteArrayOutputStream();
            service.write(plan, first);
            service.write(plan, second);

            assertEquals(readZip(first.toByteArray()), readZip(second.toByteArray()));
        }

        @Test
        void flushesTheCallersStream() throws IOException {
            file("k1", "a.txt", "alpha");
            int[] flushes = {0};
            OutputStream out = new ByteArrayOutputStream() {
                @Override
                public void flush() {
                    flushes[0]++;
                }
            };

            service.write(service.prepare(List.of("k1"), ZipDownloadOptions.defaults()), out);

            assertTrue(flushes[0] > 0);
        }

        @Test
        void firesDownloadedPerFile() throws IOException {
            FileMetadata a = file("k1", "a.txt", "alpha");
            FileMetadata b = file("k2", "b.txt", "bravo");

            service.write(service.prepare(List.of("k1", "k2"), ZipDownloadOptions.defaults()),
                    new ByteArrayOutputStream());

            verify(listener).onDownloaded(a);
            verify(listener).onDownloaded(b);
            verify(listener, never()).onDownloadFailed(any(), any());
        }

        @Test
        void binaryContent_roundTrips() throws IOException {
            byte[] content = new byte[300_000];
            for (int i = 0; i < content.length; i++) {
                content[i] = (byte) (i * 31 + (i >> 7));
            }
            file("bin", "data.bin", content, null);

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            service.write(service.prepare(List.of("bin"), ZipDownloadOptions.defaults()), out);

            try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
                assertEquals("data.bin", zip.getNextEntry().getName());
                assertArrayEquals(content, zip.readAllBytes());
            }
        }

        @Test
        void unicodeNames_areStoredAsUtf8() throws IOException {
            file("k1", "보고서 최종.txt", "내용");

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            service.write(service.prepare(List.of("k1"), ZipDownloadOptions.defaults()), out);

            assertEquals("내용", readZip(out.toByteArray()).get("보고서 최종.txt"));
            // General purpose flag bit 11 (language encoding, UTF-8) in the first local header
            byte[] zip = out.toByteArray();
            int flags = (zip[6] & 0xFF) | (zip[7] & 0xFF) << 8;
            assertTrue((flags & 0x800) != 0, "UTF-8 flag must be set");
        }

        @Test
        void doesNotCloseTheCallersStream() throws IOException {
            file("k1", "a.txt", "alpha");
            boolean[] closed = {false};
            ByteArrayOutputStream sink = new ByteArrayOutputStream();
            OutputStream out = new OutputStream() {
                @Override
                public void write(int b) {
                    sink.write(b);
                }

                @Override
                public void write(byte[] b, int off, int len) {
                    sink.write(b, off, len);
                }

                @Override
                public void close() {
                    closed[0] = true;
                }
            };

            service.write(service.prepare(List.of("k1"), ZipDownloadOptions.defaults()), out);

            assertFalse(closed[0]);
            assertEquals("alpha", readZip(sink.toByteArray()).get("a.txt"));
        }

        @Test
        void compressionLevel_isApplied() throws IOException {
            file("k1", "repetitive.txt", "a".repeat(50_000));

            ByteArrayOutputStream stored = new ByteArrayOutputStream();
            service.write(service.prepare(List.of("k1"), ZipDownloadOptions.defaults().withCompressionLevel(0)), stored);
            ByteArrayOutputStream best = new ByteArrayOutputStream();
            service.write(service.prepare(List.of("k1"), ZipDownloadOptions.defaults().withCompressionLevel(9)), best);

            assertTrue(stored.size() > 50_000, "level 0 does not compress");
            assertTrue(best.size() < 1_000, "level 9 compresses repetitive text");
            assertEquals("a".repeat(50_000), readZip(stored.toByteArray()).get("repetitive.txt"));
        }

        @Test
        void decryptsEncryptedFiles() throws IOException {
            FileEncryptor xor = new FileEncryptor() {
                @Override
                public void encrypt(InputStream in, OutputStream out) throws IOException {
                    decrypt(in, out);
                }

                @Override
                public void decrypt(InputStream in, OutputStream out) throws IOException {
                    for (int b; (b = in.read()) >= 0; ) {
                        out.write(b ^ 0x5A);
                    }
                }
            };
            byte[] cipher = "secret".getBytes(StandardCharsets.UTF_8);
            for (int i = 0; i < cipher.length; i++) {
                cipher[i] ^= 0x5A;
            }
            file("k1", "s.txt", cipher, "unused");
            ZipDownloadService encrypted = new ZipDownloadService(downloadService(null, xor));

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            encrypted.write(encrypted.prepare(List.of("k1"), ZipDownloadOptions.defaults()), out);

            assertEquals("secret", readZip(out.toByteArray()).get("s.txt"));
        }

        @Test
        void verifiesChecksums_whenEnabled() throws IOException {
            file("k1", "a.txt", "alpha");
            ZipDownloadService verifying = new ZipDownloadService(
                    downloadService(new Sha256ChecksumCalculator(), null));

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ZipDownloadResult result = verifying.write(
                    verifying.prepare(List.of("k1"), ZipDownloadOptions.defaults()), out);

            assertEquals(1, result.writtenCount());
            assertEquals("alpha", readZip(out.toByteArray()).get("a.txt"));
        }
    }

    @Nested
    class EntryNames {

        @Test
        void duplicateNames_getNumberedSuffixes_caseInsensitively() throws IOException {
            file("k1", "photo.jpg", "1");
            file("k2", "photo.jpg", "2");
            file("k3", "PHOTO.JPG", "3");
            file("k4", "README", "4");
            file("k5", "readme", "5");

            ZipDownloadPlan plan = service.prepare(List.of("k1", "k2", "k3", "k4", "k5"),
                    ZipDownloadOptions.defaults());

            assertEquals(List.of("photo.jpg", "photo (1).jpg", "PHOTO (2).JPG", "README", "readme (1)"),
                    plan.entries().stream().map(ZipDownloadPlan.Entry::entryName).toList());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            service.write(plan, out);
            Map<String, String> entries = readZip(out.toByteArray());
            assertEquals("2", entries.get("photo (1).jpg"));
            assertEquals("5", entries.get("readme (1)"));
        }

        @Test
        void suffixSkipsNamesAlreadyTaken() {
            file("k1", "a.txt", "1");
            file("k2", "a (1).txt", "2");
            file("k3", "a.txt", "3");

            ZipDownloadPlan plan = service.prepare(List.of("k1", "k2", "k3"), ZipDownloadOptions.defaults());

            assertEquals("a (2).txt", plan.entries().get(2).entryName());
        }

        @Test
        void dotfilesAndMultipleDots() {
            file("k1", ".env", "1");
            file("k2", ".env", "2");
            file("k3", "x.tar.gz", "3");
            file("k4", "x.tar.gz", "4");

            ZipDownloadPlan plan = service.prepare(List.of("k1", "k2", "k3", "k4"), ZipDownloadOptions.defaults());

            assertEquals(".env (1)", plan.entries().get(1).entryName());
            assertEquals("x.tar (1).gz", plan.entries().get(3).entryName());
        }

        @Test
        void sameKeyTwice_isWrittenTwiceUnderDistinctNames() throws IOException {
            file("k1", "a.txt", "alpha");

            ZipDownloadPlan plan = service.prepare(List.of("k1", "k1"), ZipDownloadOptions.defaults());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            service.write(plan, out);

            assertEquals(Map.of("a.txt", "alpha", "a (1).txt", "alpha"), readZip(out.toByteArray()));
        }

        @Test
        void customEntryNames_withDirectories() throws IOException {
            file("k1", "IMG_1.jpg", "1");
            file("k2", "IMG_2.jpg", "2");
            file("k3", "notes.txt", "3");

            ZipDownloadPlan plan = service.prepareEntries(List.of(
                    ZipEntryRequest.of("k1", "photos/2024/trip.jpg"),
                    ZipEntryRequest.of("k2", "photos/2024/trip.jpg"),
                    ZipEntryRequest.of("k3")), ZipDownloadOptions.defaults());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            service.write(plan, out);

            Map<String, String> entries = readZip(out.toByteArray());
            assertEquals("1", entries.get("photos/2024/trip.jpg"));
            assertEquals("2", entries.get("photos/2024/trip (1).jpg"));
            assertEquals("3", entries.get("notes.txt"));
        }

        @Test
        void fileNamedLikeAnExistingDirectory_isRenamed() {
            file("k1", "a.txt", "1");
            file("k2", "photos", "2");

            ZipDownloadPlan plan = service.prepareEntries(List.of(
                    ZipEntryRequest.of("k1", "photos/a.txt"),
                    ZipEntryRequest.of("k2")), ZipDownloadOptions.defaults());

            assertEquals("photos (1)", plan.entries().get(1).entryName());
        }

        @Test
        void directoryNamedLikeAnExistingFile_isRejected() {
            file("k1", "photos", "1");
            file("k2", "a.txt", "2");

            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> service.prepareEntries(List.of(
                            ZipEntryRequest.of("k1"),
                            ZipEntryRequest.of("k2", "Photos/a.txt")), ZipDownloadOptions.defaults()));

            assertTrue(e.getMessage().contains("already a file entry"), e.getMessage());
        }

        @Test
        void errorReportName_isReservedWhenSkipping() {
            file("k1", "_errors.txt", "user file");

            assertEquals("_errors (1).txt",
                    service.prepare(List.of("k1"), skipping()).entries().get(0).entryName());
            assertEquals("_errors.txt",
                    service.prepare(List.of("k1"), ZipDownloadOptions.defaults()).entries().get(0).entryName(),
                    "not reserved under ABORT");
        }
    }

    @Nested
    class Prepare {

        @Test
        void emptyRequest_isRejected() {
            assertThrows(IllegalArgumentException.class,
                    () -> service.prepare(List.of(), ZipDownloadOptions.defaults()));
            assertThrows(IllegalArgumentException.class,
                    () -> service.prepareEntries(List.of(), ZipDownloadOptions.defaults()));
        }

        @Test
        void nullArguments_areRejected() {
            assertThrows(NullPointerException.class, () -> service.prepare(null, ZipDownloadOptions.defaults()));
            assertThrows(NullPointerException.class, () -> service.prepare(List.of("k"), null));
            assertThrows(NullPointerException.class, () -> service.prepareEntries(null, ZipDownloadOptions.defaults()));
            List<ZipEntryRequest> withNull = new ArrayList<>();
            withNull.add(null);
            file("k1", "a.txt", "a");
            assertThrows(NullPointerException.class,
                    () -> service.prepareEntries(withNull, ZipDownloadOptions.defaults()));
            assertThrows(NullPointerException.class, () -> new ZipDownloadService(null));
        }

        @Test
        void missingFile_failsBeforeAnythingIsWritten() {
            file("k1", "a.txt", "alpha");

            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> service.prepare(List.of("k1", "nope"), ZipDownloadOptions.defaults()));

            assertEquals(FileStorageException.FILE_NOT_FOUND, e.getMessageKey());
            verify(storage, never()).load(any());
        }

        @Test
        void tooManyFiles_failsWithoutRepositoryLookups() {
            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> service.prepare(List.of("a", "b", "c"), ZipDownloadOptions.defaults().withMaxFiles(2)));

            assertEquals(FileStorageException.ZIP_LIMIT_EXCEEDED, e.getMessageKey());
            verify(repository, never()).getByKey(any());
        }

        @Test
        void fileCountAtLimit_isAccepted() {
            file("k1", "a.txt", "a");
            file("k2", "b.txt", "b");

            assertEquals(2, service.prepare(List.of("k1", "k2"),
                    ZipDownloadOptions.defaults().withMaxFiles(2)).entries().size());
        }

        @Test
        void totalSizeOverLimit_fails() {
            file("k1", "a.txt", "12345");
            file("k2", "b.txt", "123456");

            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> service.prepare(List.of("k1", "k2"), ZipDownloadOptions.defaults().withMaxTotalBytes(10)));

            assertEquals(FileStorageException.ZIP_LIMIT_EXCEEDED, e.getMessageKey());
            verify(storage, never()).load(any());
        }

        @Test
        void totalSizeAtLimit_isAccepted() {
            file("k1", "a.txt", "12345");
            file("k2", "b.txt", "12345");

            ZipDownloadPlan plan = service.prepare(List.of("k1", "k2"),
                    ZipDownloadOptions.defaults().withMaxTotalBytes(10));

            assertEquals(10, plan.totalBytes());
            assertEquals(10L, plan.options().maxTotalBytes());
        }

        @Test
        void hugeSizes_cannotOverflowPastTheLimit() {
            // Two sizes whose sum overflows long to a negative number
            for (String key : List.of("h1", "h2")) {
                metadataByKey.put(key, new FileMetadata(key, key + ".bin", Long.MAX_VALUE / 2 + 1, "abc", TEXT,
                        new FileLocation("bucket", "obj-" + key, StorageType.LOCAL)));
            }
            ZipDownloadOptions unlimited = ZipDownloadOptions.defaults().withMaxTotalBytes(Long.MAX_VALUE);

            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> service.prepare(List.of("h1", "h2"), unlimited));

            assertEquals(FileStorageException.ZIP_LIMIT_EXCEEDED, e.getMessageKey());
        }

        @Test
        void singleFileOverLimit_fails() {
            file("k1", "a.txt", "12345678901");

            assertThrows(FileStorageException.class,
                    () -> service.prepare(List.of("k1"), ZipDownloadOptions.defaults().withMaxTotalBytes(10)));
        }

        @Test
        void planIsImmutable() {
            file("k1", "a.txt", "a");
            ZipDownloadPlan plan = service.prepare(List.of("k1"), ZipDownloadOptions.defaults());

            assertThrows(UnsupportedOperationException.class, () -> plan.entries().clear());
        }
    }

    @Nested
    class AbortPolicy {

        @Test
        void unavailableFile_abortsWithoutCentralDirectory() throws IOException {
            file("k1", "a.txt", "alpha");
            FileMetadata missing = missingObject("k2", "b.txt");
            file("k3", "c.txt", "charlie");
            ZipDownloadPlan plan = service.prepare(List.of("k1", "k2", "k3"), ZipDownloadOptions.defaults());

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            FileStorageException e = assertThrows(FileStorageException.class, () -> service.write(plan, out));

            assertEquals(FileStorageException.DOWNLOAD_FAILED, e.getMessageKey());
            assertNotAValidZip(out.toByteArray());
            assertEquals(1, e.getSuppressed().length, "the refused central directory write is suppressed");
            assertEquals("ZIP download aborted", e.getSuppressed()[0].getMessage());
            verify(listener).onDownloadFailed(eq(missing), any(FileStorageException.class));
            verify(storage, times(2)).load(any()); // k3 is never opened
        }

        @Test
        void abortedZip_hasNoEndOfCentralDirectoryRecord() {
            file("k1", "a.txt", "alpha");
            missingObject("k2", "b.txt");
            ZipDownloadPlan plan = service.prepare(List.of("k1", "k2"), ZipDownloadOptions.defaults());

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            assertThrows(FileStorageException.class, () -> service.write(plan, out));

            byte[] zip = out.toByteArray();
            assertTrue(zip.length > 0, "the first file was already streamed");
            for (int i = 0; i + 3 < zip.length; i++) {
                assertFalse(zip[i] == 'P' && zip[i + 1] == 'K' && zip[i + 2] == 5 && zip[i + 3] == 6,
                        "found an end of central directory record at " + i);
            }
        }

        @Test
        void outputFailure_propagatesAndFiresDownloadFailed() {
            FileMetadata a = file("k1", "a.txt", "alpha");
            ZipDownloadPlan plan = service.prepare(List.of("k1"), ZipDownloadOptions.defaults());
            IOException disconnect = new IOException("client went away");
            OutputStream broken = new OutputStream() {
                @Override
                public void write(int b) throws IOException {
                    throw disconnect;
                }

                @Override
                public void write(byte[] b, int off, int len) throws IOException {
                    throw disconnect;
                }
            };

            IOException e = assertThrows(IOException.class, () -> service.write(plan, broken));

            assertSame(disconnect, e);
            verify(listener).onDownloadFailed(a, disconnect);
        }
    }

    @Nested
    class SkipPolicy {

        @Test
        void unavailableFiles_areSkipped_andListedInTheReport() throws IOException {
            file("k1", "a.txt", "alpha");
            FileMetadata missing = missingObject("k2", "b.txt");
            file("k3", "c.txt", "charlie");
            ZipDownloadPlan plan = service.prepare(List.of("k1", "k2", "k3"), skipping());

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ZipDownloadResult result = service.write(plan, out);

            Map<String, String> entries = readZip(out.toByteArray());
            assertEquals(List.of("a.txt", "c.txt", "_errors.txt"), new ArrayList<>(entries.keySet()));
            String report = entries.get("_errors.txt");
            assertTrue(report.contains("b.txt\tfile-kit.storage.download-failed"), report);
            assertFalse(report.contains("/secret/storage/path"), "exception messages must not leak");
            assertEquals(2, result.writtenCount());
            assertFalse(result.isComplete());
            assertEquals(1, result.skipped().size());
            ZipDownloadResult.Skipped skipped = result.skipped().get(0);
            assertEquals("k2", skipped.fileKey());
            assertEquals("b.txt", skipped.entryName());
            assertEquals(FileStorageException.DOWNLOAD_FAILED, skipped.cause().getMessageKey());
            verify(listener).onDownloadFailed(eq(missing), any(FileStorageException.class));
        }

        @Test
        void allFilesUnavailable_zipHoldsOnlyTheReport() throws IOException {
            missingObject("k1", "a.txt");
            missingObject("k2", "b.txt");

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ZipDownloadResult result = service.write(service.prepare(List.of("k1", "k2"), skipping()), out);

            assertEquals(List.of("_errors.txt"), new ArrayList<>(readZip(out.toByteArray()).keySet()));
            assertEquals(0, result.writtenCount());
            assertEquals(2, result.skipped().size());
        }

        @Test
        void noFailures_noReport() throws IOException {
            file("k1", "a.txt", "alpha");

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ZipDownloadResult result = service.write(service.prepare(List.of("k1"), skipping()), out);

            assertEquals(List.of("a.txt"), new ArrayList<>(readZip(out.toByteArray()).keySet()));
            assertTrue(result.isComplete());
        }

        @Test
        void customReportName() throws IOException {
            missingObject("k1", "a.txt");
            file("k2", "b.txt", "bravo");

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            service.write(service.prepare(List.of("k1", "k2"),
                    skipping().withErrorReportName("errors/missing.txt")), out);

            assertTrue(readZip(out.toByteArray()).containsKey("errors/missing.txt"));
        }

        @Test
        void decryptionFailure_isSkipped() throws IOException {
            FileEncryptor failing = new FileEncryptor() {
                @Override
                public void encrypt(InputStream in, OutputStream out) {
                }

                @Override
                public void decrypt(InputStream in, OutputStream out) throws IOException {
                    throw new IOException("bad key");
                }
            };
            file("k1", "a.txt", "alpha");
            ZipDownloadService encrypted = new ZipDownloadService(downloadService(null, failing));

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ZipDownloadResult result = encrypted.write(encrypted.prepare(List.of("k1"), skipping()), out);

            assertEquals(FileStorageException.DECRYPTION_FAILED, result.skipped().get(0).cause().getMessageKey());
            assertTrue(readZip(out.toByteArray()).get("_errors.txt").contains("a.txt"));
        }

        @Test
        void checksumMismatchMidFile_abortsEvenWhenSkipping() throws IOException {
            file("k1", "a.txt", "alpha");
            FileMetadata corrupt = file("k2", "b.txt", "bravo".getBytes(StandardCharsets.UTF_8),
                    sha256("something else".getBytes(StandardCharsets.UTF_8)));
            file("k3", "c.txt", "charlie");
            ZipDownloadService verifying = new ZipDownloadService(
                    downloadService(new Sha256ChecksumCalculator(), null));
            ZipDownloadPlan plan = verifying.prepare(List.of("k1", "k2", "k3"), skipping());

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            FileStorageException e = assertThrows(FileStorageException.class, () -> verifying.write(plan, out));

            assertEquals(FileStorageException.CHECKSUM_MISMATCH, e.getMessageKey());
            assertNotAValidZip(out.toByteArray());
            verify(listener).onDownloadFailed(corrupt, e);
            verify(listener, never()).onDownloaded(metadataByKey.get("k3"));
        }

        @Test
        void readErrorMidFile_abortsEvenWhenSkipping() throws IOException {
            FileMetadata flaky = file("k1", "a.txt", "alpha");
            IOException readError = new IOException("connection reset");
            when(storage.load(flaky)).thenReturn(new InputStream() {
                private int served;

                @Override
                public int read() throws IOException {
                    if (served++ < 2) {
                        return 'x';
                    }
                    throw readError;
                }
            });
            ZipDownloadPlan plan = service.prepare(List.of("k1"), skipping());

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            IOException e = assertThrows(IOException.class, () -> service.write(plan, out));

            assertSame(readError, e);
            assertNotAValidZip(out.toByteArray());
        }

        @Test
        void unexpectedRuntimeException_isNotSkipped() {
            FileMetadata a = file("k1", "a.txt", "alpha");
            IllegalStateException bug = new IllegalStateException("bug");
            when(storage.load(a)).thenThrow(bug);
            ZipDownloadPlan plan = service.prepare(List.of("k1"), skipping());

            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> service.write(plan, new ByteArrayOutputStream()));

            assertSame(bug, e);
            verify(listener).onDownloadFailed(a, bug);
        }
    }

    @Test
    void writeRejectsNulls() {
        file("k1", "a.txt", "a");
        ZipDownloadPlan plan = service.prepare(List.of("k1"), ZipDownloadOptions.defaults());

        assertThrows(NullPointerException.class, () -> service.write(null, new ByteArrayOutputStream()));
        assertThrows(NullPointerException.class, () -> service.write(plan, null));
        assertInstanceOf(ZipDownloadPlan.class, plan);
    }
}
