package io.github.dornol.filekit.example.infra;

import io.github.dornol.filekit.domain.FileFormat;
import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.example.config.StorageType;
import io.github.dornol.filekit.storage.FileStorageException;
import io.github.dornol.filekit.storage.StoredObject;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.pagination.sync.SdkIterable;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.paginators.ListObjectsV2Iterable;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.time.Instant;
import java.util.Iterator;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class S3FileStorageTest {

    private final S3Client client = mock(S3Client.class);
    private final S3FileStorage storage = new S3FileStorage(client, mock(S3Presigner.class));

    private final FileMetadata metadata = new FileMetadata("k", "f.txt", 1, "chk",
            new FileFormat("text/plain", "txt", "text"),
            new FileLocation("uploads", "k.txt", StorageType.S3));

    @Test
    void load_missingObject_isFileNotFound() {
        when(client.getObject(any(GetObjectRequest.class)))
                .thenThrow(NoSuchKeyException.builder().message("missing").build());

        assertThatThrownBy(() -> storage.load(metadata))
                .isInstanceOfSatisfying(FileStorageException.class, e ->
                        assertThat(e.getMessageKey())
                                .isEqualTo(FileStorageException.FILE_NOT_FOUND));
    }

    @Test
    void load_otherFailure_isDownloadFailed() {
        when(client.getObject(any(GetObjectRequest.class)))
                .thenThrow(SdkClientException.create("connection refused"));

        assertThatThrownBy(() -> storage.load(metadata))
                .isInstanceOfSatisfying(FileStorageException.class, e ->
                        assertThat(e.getMessageKey())
                                .isEqualTo(FileStorageException.DOWNLOAD_FAILED));
    }

    @Test
    void copy_usesCopyObjectWithTargetKeyAndExtension() {
        when(client.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentLength(10L).build());

        FileLocation location = storage.copy(metadata, "new", "archive");

        assertThat(location).isEqualTo(new FileLocation("archive", "new.txt", StorageType.S3));
        ArgumentCaptor<CopyObjectRequest> captor = ArgumentCaptor.forClass(CopyObjectRequest.class);
        verify(client).copyObject(captor.capture());
        assertThat(captor.getValue().sourceBucket()).isEqualTo("uploads");
        assertThat(captor.getValue().sourceKey()).isEqualTo("k.txt");
        assertThat(captor.getValue().destinationBucket()).isEqualTo("archive");
        assertThat(captor.getValue().destinationKey()).isEqualTo("new.txt");
    }

    @Test
    void copy_aboveSingleCopyLimit_declines() {
        when(client.headObject(any(HeadObjectRequest.class))).thenReturn(
                HeadObjectResponse.builder().contentLength(S3FileStorage.MAX_SINGLE_COPY_BYTES + 1).build());

        assertThat(storage.copy(metadata, "new", "archive")).isNull();
        verify(client, never()).copyObject(any(CopyObjectRequest.class));
    }

    @Test
    void copy_failure_isCopyFailed() {
        when(client.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentLength(10L).build());
        when(client.copyObject(any(CopyObjectRequest.class)))
                .thenThrow(SdkClientException.create("network"));

        assertThatThrownBy(() -> storage.copy(metadata, "new", "archive"))
                .isInstanceOfSatisfying(FileStorageException.class, e ->
                        assertThat(e.getMessageKey()).isEqualTo(FileStorageException.COPY_FAILED));
    }

    @Test
    void storedSize_usesHeadObject() {
        when(client.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentLength(1234L).build());

        assertThat(storage.storedSize(metadata)).isEqualTo(1234L);
    }

    @Test
    void storedSize_missingObject_isFileNotFound() {
        when(client.headObject(any(HeadObjectRequest.class)))
                .thenThrow(NoSuchKeyException.builder().message("missing").build());

        assertThatThrownBy(() -> storage.storedSize(metadata))
                .isInstanceOfSatisfying(FileStorageException.class, e ->
                        assertThat(e.getMessageKey()).isEqualTo(FileStorageException.FILE_NOT_FOUND));
    }

    @Test
    void listObjects_pagesThroughBucketAndSkipsFolderMarkers() {
        Instant modified = Instant.parse("2026-01-02T03:04:05Z");
        ListObjectsV2Iterable pages = mock(ListObjectsV2Iterable.class);
        SdkIterable<S3Object> contents = () -> List.of(
                S3Object.builder().key("a.txt").size(3L).lastModified(modified).build(),
                S3Object.builder().key("folder/").size(0L).lastModified(modified).build(),
                S3Object.builder().key("2026/01/b.png").size(5L).lastModified(modified).build()).iterator();
        when(pages.contents()).thenReturn(contents);
        when(client.listObjectsV2Paginator(any(ListObjectsV2Request.class))).thenReturn(pages);

        List<StoredObject> objects;
        try (Stream<StoredObject> s = storage.listObjects("uploads")) {
            objects = s.toList();
        }

        assertThat(objects).containsExactly(
                new StoredObject(new FileLocation("uploads", "a.txt", StorageType.S3), 3, modified),
                new StoredObject(new FileLocation("uploads", "2026/01/b.png", StorageType.S3), 5, modified));
        ArgumentCaptor<ListObjectsV2Request> request = ArgumentCaptor.forClass(ListObjectsV2Request.class);
        verify(client).listObjectsV2Paginator(request.capture());
        assertThat(request.getValue().bucket()).isEqualTo("uploads");
    }

    /** Pages whose iteration fails like the lazy SDK paginator: on hasNext(), after {@code okItems}. */
    private void pagesFailingWith(RuntimeException failure, S3Object... okItems) {
        ListObjectsV2Iterable pages = mock(ListObjectsV2Iterable.class);
        SdkIterable<S3Object> contents = () -> new Iterator<>() {
            int i;

            @Override
            public boolean hasNext() {
                if (i < okItems.length) {
                    return true;
                }
                throw failure;
            }

            @Override
            public S3Object next() {
                return okItems[i++];
            }
        };
        when(pages.contents()).thenReturn(contents);
        when(client.listObjectsV2Paginator(any(ListObjectsV2Request.class))).thenReturn(pages);
    }

    @Test
    void listObjects_missingBucket_isEmpty() {
        pagesFailingWith(NoSuchBucketException.builder().message("missing").build());

        assertThat(storage.listObjects("uploads")).isEmpty();
    }

    @Test
    void listObjects_firstPageFailure_isListFailed() {
        pagesFailingWith(SdkClientException.create("network"));

        assertThatThrownBy(() -> storage.listObjects("uploads"))
                .isInstanceOfSatisfying(FileStorageException.class, e ->
                        assertThat(e.getMessageKey()).isEqualTo(FileStorageException.LIST_FAILED));
    }

    @Test
    void listObjects_laterPageFailure_isListFailedWhileIterating() {
        pagesFailingWith(SdkClientException.create("network"),
                S3Object.builder().key("a.txt").size(1L).lastModified(Instant.EPOCH).build());

        try (Stream<StoredObject> s = storage.listObjects("uploads")) {
            assertThatThrownBy(s::toList)
                    .isInstanceOfSatisfying(FileStorageException.class, e ->
                            assertThat(e.getMessageKey()).isEqualTo(FileStorageException.LIST_FAILED));
        }
    }

    @Test
    void deleteObject_deletesByLocation() {
        storage.deleteObject(new FileLocation("uploads", "orphan.txt", StorageType.S3));

        ArgumentCaptor<DeleteObjectRequest> request = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(client).deleteObject(request.capture());
        assertThat(request.getValue().bucket()).isEqualTo("uploads");
        assertThat(request.getValue().key()).isEqualTo("orphan.txt");
    }
}
