package io.github.dornol.filekit.storage.memory;

import io.github.dornol.filekit.domain.FileFormat;
import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.storage.FileStorageException;
import io.github.dornol.filekit.storage.FileUploadCommand;
import io.github.dornol.filekit.storage.StoredObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InMemoryFileStorageTest {

    enum StorageType { MEM }

    InMemoryFileStorage storage;

    @BeforeEach
    void setUp() {
        storage = new InMemoryFileStorage(StorageType.MEM);
    }

    @Test
    void upload_storesAndReturnsLocation() {
        FileUploadCommand command = FileUploadCommand.ofBytes(
                "key1", "photo.png", "hello".getBytes(),
                "image/png", "png", "uploads");

        FileLocation location = storage.upload(command);

        assertEquals("uploads", location.bucket());
        assertEquals("key1.png", location.objectKey());
        assertEquals(StorageType.MEM, location.storageType());
        assertEquals(1, storage.size());
    }

    @Test
    void load_returnsUploadedContent() throws IOException {
        byte[] content = "file-data".getBytes();
        FileUploadCommand command = FileUploadCommand.ofBytes(
                "key1", "doc.txt", content, "text/plain", "txt", "bucket");
        storage.upload(command);

        FileMetadata metadata = new FileMetadata("key1", "doc.txt", content.length, "chk",
                new FileFormat("text/plain", "txt", "text"),
                new FileLocation("bucket", "key1.txt", StorageType.MEM));

        try (InputStream is = storage.load(metadata)) {
            assertArrayEquals(content, is.readAllBytes());
        }
    }

    @Test
    void load_throwsWhenNotFound() {
        FileMetadata metadata = new FileMetadata("missing", "x.txt", 0, "chk",
                new FileFormat("text/plain", "txt", "text"),
                new FileLocation("bucket", "missing.txt", StorageType.MEM));

        FileStorageException ex = assertThrows(FileStorageException.class, () -> storage.load(metadata));
        assertEquals(FileStorageException.FILE_NOT_FOUND, ex.getMessageKey());
    }

    @Test
    void upload_readFailure_preservesCause() {
        IOException broken = new IOException("stream broken");
        InputStream failing = new InputStream() {
            @Override public int read() throws IOException { throw broken; }
            @Override public byte[] readAllBytes() throws IOException { throw broken; }
        };
        FileUploadCommand command = new FileUploadCommand("k", "f.txt", failing, 1,
                "text/plain", "txt", "bucket");

        FileStorageException ex = assertThrows(FileStorageException.class, () -> storage.upload(command));

        assertEquals(FileStorageException.UPLOAD_FAILED, ex.getMessageKey());
        assertSame(broken, ex.getCause());
    }

    @Test
    void upload_clonesBytesToPreventMutation() throws IOException {
        byte[] content = "original".getBytes();
        FileUploadCommand command = FileUploadCommand.ofBytes(
                "key1", "f.txt", content, "text/plain", "txt", "b");
        storage.upload(command);

        content[0] = 'X'; // mutate original

        FileMetadata metadata = new FileMetadata("key1", "f.txt", 8, "chk",
                new FileFormat("text/plain", "txt", "text"),
                new FileLocation("b", "key1.txt", StorageType.MEM));

        try (InputStream is = storage.load(metadata)) {
            assertArrayEquals("original".getBytes(), is.readAllBytes());
        }
    }

    @Test
    void clear_removesAllFiles() {
        storage.upload(FileUploadCommand.ofBytes("k1", "a.txt", "a".getBytes(), "text/plain", "txt", "b"));
        storage.upload(FileUploadCommand.ofBytes("k2", "b.txt", "b".getBytes(), "text/plain", "txt", "b"));
        assertEquals(2, storage.size());

        storage.clear();
        assertEquals(0, storage.size());
    }

    @Test
    void delete_removesFile() {
        storage.upload(FileUploadCommand.ofBytes("k1", "a.txt", "a".getBytes(), "text/plain", "txt", "b"));
        assertEquals(1, storage.size());

        FileMetadata metadata = new FileMetadata("k1", "a.txt", 1, "chk",
                new FileFormat("text/plain", "txt", "text"),
                new FileLocation("b", "k1.txt", StorageType.MEM));
        storage.delete(metadata);
        assertEquals(0, storage.size());
    }

    @Test
    void delete_nonExistentFile_doesNotThrow() {
        FileMetadata metadata = new FileMetadata("no", "x.txt", 0, "chk",
                new FileFormat("text/plain", "txt", "text"),
                new FileLocation("b", "no.txt", StorageType.MEM));
        storage.delete(metadata); // should be silent
    }

    @Test
    void load_returnsIndependentStreams() throws IOException {
        byte[] content = "stream-test".getBytes();
        storage.upload(FileUploadCommand.ofBytes("k1", "f.txt", content, "text/plain", "txt", "b"));

        FileMetadata metadata = new FileMetadata("k1", "f.txt", content.length, "chk",
                new FileFormat("text/plain", "txt", "text"),
                new FileLocation("b", "k1.txt", StorageType.MEM));

        // first load — consume the stream
        try (InputStream is1 = storage.load(metadata)) {
            assertArrayEquals(content, is1.readAllBytes());
        }

        // second load — should return a fresh stream with full content
        try (InputStream is2 = storage.load(metadata)) {
            assertArrayEquals(content, is2.readAllBytes());
        }
    }

    @Test
    void resolveUri_returnsMemoryScheme() {
        FileMetadata metadata = new FileMetadata("key1", "f.txt", 5, "chk",
                new FileFormat("text/plain", "txt", "text"),
                new FileLocation("bucket", "key1.txt", StorageType.MEM));

        String uri = storage.resolveUri(metadata);
        assertTrue(uri.startsWith("memory://"));
        assertTrue(uri.contains("bucket/key1.txt"));
    }

    @Test
    void generatePresignedUrl_throwsUnsupported() {
        FileMetadata metadata = new FileMetadata("key1", "f.txt", 5, "chk",
                new FileFormat("text/plain", "txt", "text"),
                new FileLocation("bucket", "key1.txt", StorageType.MEM));

        assertThrows(UnsupportedOperationException.class,
                () -> storage.generatePresignedUrl(metadata, java.time.Duration.ofHours(1)));
    }


    private FileMetadata stored(String key, byte[] content) {
        storage.upload(FileUploadCommand.ofBytes(key, "doc.txt", content, "text/plain", "txt", "bucket"));
        return new FileMetadata(key, "doc.txt", content.length, "chk",
                new FileFormat("text/plain", "txt", "text"),
                new FileLocation("bucket", key + ".txt", StorageType.MEM));
    }

    @Test
    void copy_storesSameBytesUnderTargetKeyAndBucket() throws IOException {
        FileMetadata source = stored("src", "data".getBytes());

        FileLocation location = storage.copy(source, "dst", "other");

        assertEquals(new FileLocation("other", "dst.txt", StorageType.MEM), location);
        assertEquals(2, storage.size());
        FileMetadata copy = new FileMetadata("dst", "doc.txt", 4, "chk", source.format(), location);
        try (InputStream is = storage.load(copy)) {
            assertArrayEquals("data".getBytes(), is.readAllBytes());
        }
        storage.delete(source);
        try (InputStream is = storage.load(copy)) {
            assertArrayEquals("data".getBytes(), is.readAllBytes());
        }
    }

    @Test
    void copy_missingSource_fileNotFound() {
        FileMetadata missing = new FileMetadata("nope", "doc.txt", 1, "chk",
                new FileFormat("text/plain", "txt", "text"),
                new FileLocation("bucket", "nope.txt", StorageType.MEM));

        FileStorageException ex = assertThrows(FileStorageException.class,
                () -> storage.copy(missing, "dst", "bucket"));
        assertEquals(FileStorageException.FILE_NOT_FOUND, ex.getMessageKey());
    }

    @Test
    void copy_invalidTargetBucket_rejected() {
        FileMetadata source = stored("src", "data".getBytes());
        assertThrows(IllegalArgumentException.class, () -> storage.copy(source, "dst", ".."));
        assertEquals(1, storage.size());
    }

    @Test
    void storedSize_returnsByteCount() {
        assertEquals(5, storage.storedSize(stored("src", "hello".getBytes())));
    }

    @Test
    void storedSize_missing_fileNotFound() {
        FileMetadata missing = new FileMetadata("nope", "doc.txt", 1, "chk",
                new FileFormat("text/plain", "txt", "text"),
                new FileLocation("bucket", "nope.txt", StorageType.MEM));
        FileStorageException ex = assertThrows(FileStorageException.class, () -> storage.storedSize(missing));
        assertEquals(FileStorageException.FILE_NOT_FOUND, ex.getMessageKey());
    }

    @Test
    void listObjects_returnsObjectsOfBucketWithSizeAndClockTime() {
        Instant t = Instant.parse("2026-03-04T05:06:07Z");
        InMemoryFileStorage timed = new InMemoryFileStorage(StorageType.MEM, Clock.fixed(t, ZoneOffset.UTC));
        timed.upload(FileUploadCommand.ofBytes("a", "a.txt", "12345".getBytes(), "text/plain", "txt", "b1"));
        timed.upload(FileUploadCommand.ofBytes("b", "b.png", "1".getBytes(), "image/png", "png", "b1"));
        timed.upload(FileUploadCommand.ofBytes("c", "c.txt", "1".getBytes(), "text/plain", "txt", "b2"));

        List<StoredObject> objects;
        try (Stream<StoredObject> s = timed.listObjects("b1")) {
            objects = s.sorted(Comparator.comparing(o -> o.location().objectKey())).toList();
        }

        assertEquals(List.of(
                new StoredObject(new FileLocation("b1", "a.txt", StorageType.MEM), 5, t),
                new StoredObject(new FileLocation("b1", "b.png", StorageType.MEM), 1, t)), objects);
    }

    @Test
    void listObjects_unknownBucket_empty() {
        try (Stream<StoredObject> s = storage.listObjects("nothing")) {
            assertEquals(0, s.count());
        }
    }

    @Test
    void listObjects_invalidBucket_rejected() {
        assertThrows(IllegalArgumentException.class, () -> storage.listObjects(".."));
    }

    @Test
    void deleteObject_removesByLocation() {
        storage.upload(FileUploadCommand.ofBytes("a", "a.txt", "1".getBytes(), "text/plain", "txt", "b1"));
        storage.deleteObject(new FileLocation("b1", "a.txt", StorageType.MEM));
        assertEquals(0, storage.size());
    }

    @Test
    void clockConstructor_rejectsNull() {
        assertThrows(NullPointerException.class, () -> new InMemoryFileStorage(StorageType.MEM, null));
    }
}
