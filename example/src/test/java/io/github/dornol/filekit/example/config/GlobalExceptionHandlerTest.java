package io.github.dornol.filekit.example.config;

import io.github.dornol.filekit.storage.FileStorageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void clientError_doesNotExposeInternalMessage() {
        FileStorageException exception = new FileStorageException(
                FileStorageException.INVALID_FILENAME,
                "internal path /srv/private/secret.txt");

        ResponseEntity<Map<String, Object>> response = handler.handleFileStorage(exception);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).containsEntry("messageKey", FileStorageException.INVALID_FILENAME);
        assertThat(response.getBody()).containsEntry("message", "File request is invalid");
        assertThat(response.getBody()).doesNotContainValue("internal path /srv/private/secret.txt");
    }

    @Test
    void notFound_mapsTo404() {
        ResponseEntity<Map<String, Object>> response = handler.handleFileStorage(
                new FileStorageException(FileStorageException.FILE_NOT_FOUND, "secret key"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void imageTooLarge_mapsTo413_asClientError() {
        ResponseEntity<Map<String, Object>> response = handler.handleFileStorage(
                new FileStorageException(FileStorageException.IMAGE_TOO_LARGE, "50000x50000"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
        assertThat(response.getBody()).containsEntry("message", "File request is invalid");
    }

    @Test
    void unexpectedFailure_mapsTo500WithGenericMessage() {
        ResponseEntity<Map<String, Object>> response = handler.handleFileStorage(
                new FileStorageException(FileStorageException.DOWNLOAD_FAILED, "backend details"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).containsEntry("message", "File operation failed");
        assertThat(response.getBody()).doesNotContainValue("backend details");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            FileStorageException.IMAGE_PROCESSING_FAILED,
            FileStorageException.PDF_PROCESSING_FAILED,
            FileStorageException.ARCHIVE_PROCESSING_FAILED,
            FileStorageException.VIRUS_DETECTED
    })
    void unacceptableUploadContent_mapsTo422_asClientError(String messageKey) {
        ResponseEntity<Map<String, Object>> response = handler.handleFileStorage(
                new FileStorageException(messageKey, "decoder internals"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(response.getBody()).containsEntry("message", "File request is invalid");
        assertThat(response.getBody()).doesNotContainValue("decoder internals");
    }

    @Test
    void rangeNotSatisfiable_mapsTo416() {
        ResponseEntity<Map<String, Object>> response = handler.handleFileStorage(
                new FileStorageException(FileStorageException.RANGE_NOT_SATISFIABLE, "bytes=999-"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE);
    }

    @Test
    void virusScanError_mapsTo503_withGenericMessage() {
        ResponseEntity<Map<String, Object>> response = handler.handleFileStorage(
                new FileStorageException(FileStorageException.VIRUS_SCAN_ERROR, "clamd at 10.0.0.5 refused"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).containsEntry("message", "File operation failed");
        assertThat(response.getBody()).doesNotContainValue("clamd at 10.0.0.5 refused");
    }
}
