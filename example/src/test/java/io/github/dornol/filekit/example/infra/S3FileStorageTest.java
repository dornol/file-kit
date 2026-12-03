package io.github.dornol.filekit.example.infra;

import io.github.dornol.filekit.domain.FileFormat;
import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.example.config.StorageType;
import io.github.dornol.filekit.storage.FileStorageException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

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
}
