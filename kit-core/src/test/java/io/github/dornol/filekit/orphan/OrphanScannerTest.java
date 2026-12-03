package io.github.dornol.filekit.orphan;

import io.github.dornol.filekit.delete.FileDeleteService;
import io.github.dornol.filekit.domain.FileFormat;
import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.spi.FileMetadataRepository;
import io.github.dornol.filekit.spi.Sha256ChecksumCalculator;
import io.github.dornol.filekit.storage.FileStorage;
import io.github.dornol.filekit.storage.FileStorageException;
import io.github.dornol.filekit.storage.FileStorageResolver;
import io.github.dornol.filekit.storage.FileUploadCommand;
import io.github.dornol.filekit.storage.StoredObject;
import io.github.dornol.filekit.storage.local.LocalFileStorage;
import io.github.dornol.filekit.storage.local.ObjectKeyStrategy;
import io.github.dornol.filekit.storage.memory.InMemoryFileStorage;
import io.github.dornol.filekit.test.InMemoryMetadataRepository;
import io.github.dornol.filekit.test.TestFileSource;
import io.github.dornol.filekit.upload.FileUploadService;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrphanScannerTest {

    enum StorageType { MEM, LOCAL }

    /** A clock the test moves forward. */
    static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }

        void advance(Duration d) { now = now.plus(d); }
    }

    private final MutableClock clock = new MutableClock();
    private final InMemoryFileStorage storage = new InMemoryFileStorage(StorageType.MEM, clock);
    private final InMemoryMetadataRepository repository = new InMemoryMetadataRepository();
    private final FileStorageResolver resolver = new FileStorageResolver(List.of(storage));
    private final OrphanScanner scanner = OrphanScanner.builder(repository, resolver).clock(clock).build();

    private static final FileFormat TXT = new FileFormat("text/plain", "txt", "text");

    /** Stores an object; with metadata unless {@code orphan}. */
    private FileLocation store(String key, String bucket, boolean orphan) {
        FileLocation location = storage.upload(FileUploadCommand.ofBytes(
                key, "f.txt", "data".getBytes(), "text/plain", "txt", bucket));
        if (!orphan) {
            repository.save(new FileMetadata(key, "f.txt", 4, "chk-" + key, TXT, location));
        }
        return location;
    }

    private List<StoredObject> scanAll(OrphanScanner s, String bucket, OrphanScanSummary[] summary) {
        List<StoredObject> orphans = new ArrayList<>();
        summary[0] = s.scan(StorageType.MEM, bucket, orphans::add);
        return orphans;
    }

    @Test
    void scan_reportsOnlyUnreferencedObjectsOlderThanGracePeriod() {
        store("kept", "b", false);
        FileLocation orphan = store("orphan", "b", true);
        clock.advance(Duration.ofHours(25));
        store("fresh-orphan", "b", true);
        store("other-bucket-orphan", "other", true);

        OrphanScanSummary[] summary = new OrphanScanSummary[1];
        List<StoredObject> orphans = scanAll(scanner, "b", summary);

        assertEquals(1, orphans.size());
        assertEquals(orphan, orphans.get(0).location());
        assertEquals(4, orphans.get(0).size());
        assertEquals(new OrphanScanSummary(3, 1, 1, 1), summary[0]);
    }

    @Test
    void scan_exactlyAtGraceBoundary_isOrphan() {
        store("orphan", "b", true);
        clock.advance(OrphanScanner.DEFAULT_GRACE_PERIOD);

        assertEquals(1, scanner.findOrphans(StorageType.MEM, "b", 10).size());
        clock.now = clock.now.minusMillis(1);
        assertTrue(scanner.findOrphans(StorageType.MEM, "b", 10).isEmpty());
    }

    @Test
    void scan_objectInFuture_treatedAsRecent() {
        clock.advance(Duration.ofDays(2));
        store("future", "b", true);
        clock.now = clock.now.minus(Duration.ofDays(2));

        OrphanScanSummary[] summary = new OrphanScanSummary[1];
        assertTrue(scanAll(scanner, "b", summary).isEmpty());
        assertEquals(1, summary[0].recent());
    }

    @Test
    void metadataPointingElsewhere_objectIsOrphan() {
        // A key collision across buckets: metadata exists for the key but at
        // another location, so this object is not the one it refers to.
        FileLocation stray = store("same", "b", true);
        FileLocation real = storage.upload(FileUploadCommand.ofBytes(
                "same", "f.txt", "x".getBytes(), "text/plain", "txt", "other"));
        repository.save(new FileMetadata("same", "f.txt", 1, "c", TXT, real));
        clock.advance(Duration.ofDays(2));

        List<StoredObject> orphans = scanner.findOrphans(StorageType.MEM, "b", 10);

        assertEquals(1, orphans.size());
        assertEquals(stray, orphans.get(0).location());
        assertTrue(scanner.findOrphans(StorageType.MEM, "other", 10).isEmpty());
    }

    @Test
    void zeroGracePeriod_reportsImmediately() {
        OrphanScanner immediate = OrphanScanner.builder(repository, resolver)
                .clock(clock).gracePeriod(Duration.ZERO).build();
        store("orphan", "b", true);

        assertEquals(1, immediate.findOrphans(StorageType.MEM, "b", 10).size());
    }

    @Test
    void emptyBucket_zeroSummary() {
        OrphanScanSummary[] summary = new OrphanScanSummary[1];
        assertTrue(scanAll(scanner, "empty", summary).isEmpty());
        assertEquals(new OrphanScanSummary(0, 0, 0, 0), summary[0]);
    }

    @Test
    void findOrphans_stopsAtLimit() {
        for (int i = 0; i < 5; i++) {
            store("o" + i, "b", true);
        }
        clock.advance(Duration.ofDays(2));

        assertEquals(2, scanner.findOrphans(StorageType.MEM, "b", 2).size());
        assertEquals(5, scanner.findOrphans(StorageType.MEM, "b", 100).size());
    }

    @Test
    void findOrphans_nonPositiveLimit_rejected() {
        assertThrows(IllegalArgumentException.class, () -> scanner.findOrphans(StorageType.MEM, "b", 0));
    }

    @Test
    void scan_closesListingStream() {
        AtomicBoolean closed = new AtomicBoolean();
        FileStorage listing = mock(FileStorage.class);
        doReturn(StorageType.MEM).when(listing).getStorageType();
        when(listing.listObjects("b")).thenReturn(Stream.<StoredObject>empty().onClose(() -> closed.set(true)));
        OrphanScanner s = OrphanScanner.builder(repository, new FileStorageResolver(List.of(listing))).build();

        s.scan(StorageType.MEM, "b", o -> { });
        assertTrue(closed.get());

        closed.set(false);
        when(listing.listObjects("b")).thenReturn(Stream.<StoredObject>empty().onClose(() -> closed.set(true)));
        s.findOrphans(StorageType.MEM, "b", 1);
        assertTrue(closed.get());
    }

    @Test
    void scan_consumerFailure_propagatesAndClosesStream() {
        store("orphan", "b", true);
        clock.advance(Duration.ofDays(2));
        AtomicBoolean closed = new AtomicBoolean();
        FileStorage spy = new InMemoryFileStorage(StorageType.MEM, clock) {
            @Override
            public Stream<StoredObject> listObjects(String bucket) {
                return storage.listObjects(bucket).onClose(() -> closed.set(true));
            }
        };
        OrphanScanner s = OrphanScanner.builder(repository, new FileStorageResolver(List.of(spy)))
                .clock(clock).build();

        assertThrows(IllegalStateException.class, () -> s.scan(StorageType.MEM, "b", o -> {
            throw new IllegalStateException("stop");
        }));
        assertTrue(closed.get());
    }

    @Test
    void storageWithoutListing_unsupported() {
        FileStorage plain = mock(FileStorage.class);
        doReturn(StorageType.MEM).when(plain).getStorageType();
        when(plain.listObjects(any())).thenThrow(new UnsupportedOperationException("no"));
        OrphanScanner s = OrphanScanner.builder(repository, new FileStorageResolver(List.of(plain))).build();

        assertThrows(UnsupportedOperationException.class, () -> s.scan(StorageType.MEM, "b", o -> { }));
    }

    @Nested
    class DeleteIfOrphan {

        @Test
        void deletesOrphan() {
            store("orphan", "b", true);
            clock.advance(Duration.ofDays(2));
            StoredObject orphan = scanner.findOrphans(StorageType.MEM, "b", 1).get(0);

            assertTrue(scanner.deleteIfOrphan(orphan));
            assertEquals(0, storage.size());
        }

        @Test
        void metadataSavedSinceScan_notDeleted() {
            FileLocation location = store("late", "b", true);
            clock.advance(Duration.ofDays(2));
            StoredObject orphan = scanner.findOrphans(StorageType.MEM, "b", 1).get(0);
            repository.save(new FileMetadata("late", "f.txt", 4, "c", TXT, location));

            assertFalse(scanner.deleteIfOrphan(orphan));
            assertEquals(1, storage.size());
        }

        @Test
        void recentObject_notDeleted() {
            FileLocation location = store("fresh", "b", true);
            StoredObject fresh = new StoredObject(location, 4, clock.instant());

            assertFalse(scanner.isOrphan(fresh));
            assertFalse(scanner.deleteIfOrphan(fresh));
            assertEquals(1, storage.size());
        }

        @Test
        void deletionFailure_propagates() {
            FileStorage failing = mock(FileStorage.class);
            doReturn(StorageType.MEM).when(failing).getStorageType();
            FileLocation location = new FileLocation("b", "x.txt", StorageType.MEM);
            doThrow(new FileStorageException(FileStorageException.DELETE_FAILED, "boom"))
                    .when(failing).deleteObject(location);
            OrphanScanner s = OrphanScanner.builder(repository, new FileStorageResolver(List.of(failing)))
                    .clock(clock).build();

            FileStorageException e = assertThrows(FileStorageException.class,
                    () -> s.deleteIfOrphan(new StoredObject(location, 1, Instant.EPOCH)));
            assertEquals(FileStorageException.DELETE_FAILED, e.getMessageKey());
        }
    }

    @Nested
    class KeyExtraction {

        @ParameterizedTest
        @CsvSource({
                "abc.txt, abc",
                "2026/01/02/abc.png, abc",
                "ab/cd/abc.tar, abc",
                "abc, abc",
                "a.b.c, a.b",
                ".upload-123.tmp, .upload-123",
                ".hidden, .hidden",
        })
        void defaultKey(String objectKey, String expected) {
            assertEquals(expected, OrphanScanner.defaultKey(objectKey));
        }

        @Test
        void customExtractor_usedForLookup() {
            FileLocation location = storage.upload(FileUploadCommand.ofBytes(
                    "obj", "f.txt", "1".getBytes(), "text/plain", "txt", "b"));
            repository.save(new FileMetadata("custom-key", "f.txt", 1, "c", TXT, location));
            clock.advance(Duration.ofDays(2));

            OrphanScanner custom = OrphanScanner.builder(repository, resolver).clock(clock)
                    .keyExtractor(objectKey -> objectKey.equals("obj.txt") ? "custom-key" : null).build();

            assertTrue(custom.findOrphans(StorageType.MEM, "b", 10).isEmpty());
            assertEquals(1, scanner.findOrphans(StorageType.MEM, "b", 10).size(),
                    "the default extractor does not know this layout");
        }

        @Test
        void extractorReturningNullOrBlank_orphan() {
            store("k", "b", false);
            clock.advance(Duration.ofDays(2));

            assertEquals(1, OrphanScanner.builder(repository, resolver).clock(clock)
                    .keyExtractor(k -> null).build().findOrphans(StorageType.MEM, "b", 10).size());
            assertEquals(1, OrphanScanner.builder(repository, resolver).clock(clock)
                    .keyExtractor(k -> " ").build().findOrphans(StorageType.MEM, "b", 10).size());
        }
    }

    @Nested
    class BuilderValidation {

        @Test
        void rejectsInvalidArguments() {
            assertThrows(NullPointerException.class, () -> OrphanScanner.builder(null, resolver));
            assertThrows(NullPointerException.class, () -> OrphanScanner.builder(repository, null));
            OrphanScanner.Builder b = OrphanScanner.builder(repository, resolver);
            assertThrows(IllegalArgumentException.class, () -> b.gracePeriod(Duration.ofSeconds(-1)));
            assertThrows(NullPointerException.class, () -> b.gracePeriod(null));
            assertThrows(NullPointerException.class, () -> b.keyExtractor(null));
            assertThrows(NullPointerException.class, () -> b.clock(null));
        }

        @Test
        void scanArgumentsRequired() {
            assertThrows(NullPointerException.class, () -> scanner.scan(null, "b", o -> { }));
            assertThrows(NullPointerException.class, () -> scanner.scan(StorageType.MEM, null, o -> { }));
            assertThrows(NullPointerException.class, () -> scanner.scan(StorageType.MEM, "b", null));
            assertThrows(NullPointerException.class, () -> scanner.isOrphan(null));
        }
    }

    /** Real services end to end: what upload/delete leave behind is found. */
    @Nested
    class WithFileKitServices {

        @TempDir
        Path baseDir;

        private TestFileSource source(String name, byte[] content) {
            return new TestFileSource(name, content);
        }

        private FileUploadService uploadService(FileMetadataRepository repo, FileStorageResolver r) {
            return FileUploadService.builder(new Sha256ChecksumCalculator(), repo,
                    is -> new FileFormat("text/plain", "txt", "text"), r).build();
        }

        @Test
        void uploadedFilesAreReferenced_failedStorageDeleteLeavesFoundOrphan() throws Exception {
            LocalFileStorage local = new LocalFileStorage(baseDir, StorageType.LOCAL, ObjectKeyStrategy.dateBased());
            FileStorageResolver localResolver = new FileStorageResolver(List.of(local));
            FileMetadataRepository repo = new InMemoryMetadataRepository();
            FileUploadService upload = uploadService(repo, localResolver);
            FileMetadata kept = upload.upload(source("a.txt", "hello".getBytes()), StorageType.LOCAL, "files");
            FileMetadata deleted = upload.upload(source("b.txt", "world".getBytes()), StorageType.LOCAL, "files");

            // Simulate "metadata deleted, storage delete failed".
            repo.deleteByKey(deleted.key());
            Files.writeString(baseDir.resolve("files/.upload-999.tmp"), "partial");

            OrphanScanner s = OrphanScanner.builder(repo, localResolver).gracePeriod(Duration.ZERO).build();
            List<StoredObject> orphans = new ArrayList<>();
            OrphanScanSummary summary = s.scan(StorageType.LOCAL, "files", orphans::add);

            assertEquals(3, summary.scanned());
            assertEquals(1, summary.referenced());
            assertEquals(2, orphans.size());
            assertTrue(orphans.stream().anyMatch(o -> o.location().equals(deleted.location())));
            assertTrue(orphans.stream().anyMatch(o -> o.location().objectKey().equals(".upload-999.tmp")));

            orphans.forEach(s::deleteIfOrphan);

            assertTrue(s.findOrphans(StorageType.LOCAL, "files", 10).isEmpty());
            try (InputStream in = local.load(kept)) {
                assertEquals("hello", new String(in.readAllBytes()));
            }
            assertFalse(Files.exists(baseDir.resolve("files").resolve(deleted.location().objectKey())));
        }

        @Test
        void deleteServiceRemovesBoth_nothingLeft() throws Exception {
            FileMetadataRepository repo = new InMemoryMetadataRepository();
            InMemoryFileStorage mem = new InMemoryFileStorage(StorageType.MEM);
            FileStorageResolver memResolver = new FileStorageResolver(List.of(mem));
            FileMetadata m = uploadService(repo, memResolver).upload(source("a.txt", "x".getBytes()), StorageType.MEM, "files");
            FileDeleteService.builder(repo, memResolver).build().delete(m.key());

            OrphanScanner s = OrphanScanner.builder(repo, memResolver).gracePeriod(Duration.ZERO).build();
            assertTrue(s.findOrphans(StorageType.MEM, "files", 10).isEmpty());
            assertNull(repo.findByKey(m.key()));
        }
    }

    @Test
    void scanNeverDeletes() {
        FileStorage watched = mock(FileStorage.class);
        doReturn(StorageType.MEM).when(watched).getStorageType();
        when(watched.listObjects("b")).thenReturn(Stream.of(
                new StoredObject(new FileLocation("b", "x.txt", StorageType.MEM), 1, Instant.EPOCH)));
        OrphanScanner s = OrphanScanner.builder(repository, new FileStorageResolver(List.of(watched)))
                .clock(clock).build();

        assertEquals(1, s.scan(StorageType.MEM, "b", o -> { }).orphans());
        verify(watched, never()).deleteObject(any());
        verify(watched, never()).delete(any());
    }
}
