package io.github.dornol.filekit.example.infra;

import io.github.dornol.filekit.domain.FileFormat;
import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.example.config.StorageType;
import io.github.dornol.filekit.orphan.OrphanScanner;
import io.github.dornol.filekit.spi.FileMetadataRepository;
import io.github.dornol.filekit.storage.FileStorage;
import io.github.dornol.filekit.storage.FileStorageException;
import io.github.dornol.filekit.storage.FileStorageResolver;
import io.github.dornol.filekit.storage.FileUploadCommand;
import io.github.dornol.filekit.storage.StoredObject;
import io.github.dornol.filekit.storage.local.LocalFileStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OrphanCleanupServiceTest {

    private static final FileFormat TXT = new FileFormat("text/plain", "txt", "text");

    @Test
    void deletesOnlyOldUnreferencedFiles(@TempDir Path root) throws Exception {
        LocalFileStorage storage = new LocalFileStorage(root, StorageType.LOCAL);
        FileLocation referenced = storage.upload(FileUploadCommand.ofBytes(
                "kept", "kept.txt", "keep".getBytes(), "text/plain", "txt", "uploads"));
        storage.upload(FileUploadCommand.ofBytes(
                "old-orphan", "o.txt", "delete".getBytes(), "text/plain", "txt", "uploads"));
        storage.upload(FileUploadCommand.ofBytes(
                "new-orphan", "n.txt", "keep for now".getBytes(), "text/plain", "txt", "uploads"));
        Instant old = Instant.now().minus(Duration.ofDays(2));
        Files.setLastModifiedTime(root.resolve("uploads/kept.txt"), FileTime.from(old));
        Files.setLastModifiedTime(root.resolve("uploads/old-orphan.txt"), FileTime.from(old));

        FileMetadataRepository repository = mock(FileMetadataRepository.class);
        when(repository.findByKey("kept")).thenReturn(new FileMetadata("kept", "kept.txt", 4, "c", TXT, referenced));
        OrphanScanner scanner = OrphanScanner.builder(repository, new FileStorageResolver(List.of(storage)))
                .gracePeriod(Duration.ofHours(1)).build();

        OrphanCleanupService.CleanupResult result =
                new OrphanCleanupService(scanner, List.of(storage), List.of("uploads", "absent")).cleanup();

        assertThat(result).isEqualTo(new OrphanCleanupService.CleanupResult(3, 1, 0));
        assertThat(root.resolve("uploads/kept.txt")).exists();
        assertThat(root.resolve("uploads/old-orphan.txt")).doesNotExist();
        assertThat(root.resolve("uploads/new-orphan.txt")).exists();
    }

    @Test
    void storageWithoutListingSkipped_failuresCountedAndOthersContinue() {
        FileStorage unsupported = mock(FileStorage.class);
        doReturn(StorageType.S3).when(unsupported).getStorageType();
        when(unsupported.listObjects(any())).thenThrow(new UnsupportedOperationException());

        FileStorage failing = mock(FileStorage.class);
        doReturn(StorageType.LOCAL).when(failing).getStorageType();
        FileLocation orphan = new FileLocation("uploads", "x.txt", StorageType.LOCAL);
        when(failing.listObjects("uploads")).thenAnswer(inv -> Stream.of(new StoredObject(orphan, 1, Instant.EPOCH)));
        when(failing.listObjects("broken")).thenThrow(new FileStorageException(FileStorageException.LIST_FAILED, "x"));
        doThrow(new FileStorageException(FileStorageException.DELETE_FAILED, "boom")).when(failing).deleteObject(orphan);

        OrphanScanner scanner = OrphanScanner.builder(mock(FileMetadataRepository.class),
                new FileStorageResolver(List.of(unsupported, failing))).build();

        OrphanCleanupService.CleanupResult result = new OrphanCleanupService(
                scanner, List.of(unsupported, failing), List.of("broken", "uploads")).cleanup();

        assertThat(result).isEqualTo(new OrphanCleanupService.CleanupResult(1, 0, 2));
    }
}
