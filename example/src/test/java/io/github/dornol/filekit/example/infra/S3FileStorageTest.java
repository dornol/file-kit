package io.github.dornol.filekit.example.infra;

import io.github.dornol.filekit.domain.FileFormat;
import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.example.config.StorageType;
import io.github.dornol.filekit.storage.FileStorageException;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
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
}
