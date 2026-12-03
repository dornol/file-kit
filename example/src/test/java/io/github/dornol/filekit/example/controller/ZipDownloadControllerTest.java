package io.github.dornol.filekit.example.controller;

import io.github.dornol.filekit.domain.FileFormat;
import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.download.FileDownloadService;
import io.github.dornol.filekit.download.ZipDownloadService;
import io.github.dornol.filekit.example.config.GlobalExceptionHandler;
import io.github.dornol.filekit.spi.FileMetadataRepository;
import io.github.dornol.filekit.storage.FileStorageException;
import io.github.dornol.filekit.storage.FileStorageResolver;
import io.github.dornol.filekit.storage.FileUploadCommand;
import io.github.dornol.filekit.storage.memory.InMemoryFileStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Drives {@link ZipDownloadController} through Spring MVC (standalone, no
 * application context or database), including the async
 * {@code StreamingResponseBody} dispatch.
 */
class ZipDownloadControllerTest {

    enum StorageType { MEMORY }

    private final InMemoryFileStorage storage = new InMemoryFileStorage(StorageType.MEMORY);
    private final Map<String, FileMetadata> metadata = new HashMap<>();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        FileMetadataRepository repository = mock(FileMetadataRepository.class);
        when(repository.getByKey(anyString())).thenAnswer(inv -> {
            FileMetadata found = metadata.get(inv.<String>getArgument(0));
            if (found == null) {
                throw new FileStorageException(FileStorageException.FILE_NOT_FOUND, "File not found");
            }
            return found;
        });
        FileStorageResolver resolver = new FileStorageResolver(List.of(storage));
        ZipDownloadService zip = new ZipDownloadService(FileDownloadService.builder(repository, resolver).build());
        mvc = MockMvcBuilders.standaloneSetup(new ZipDownloadController(zip))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private void store(String key, String name, String content) {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        FileLocation location = storage.upload(FileUploadCommand.ofBytes(
                key, name, bytes, "text/plain", "txt", "docs"));
        metadata.put(key, new FileMetadata(key, name, bytes.length, "abc",
                new FileFormat("text/plain", "txt", "text"), location));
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

    private MvcResult start(String json) throws Exception {
        return mvc.perform(post("/files/zip").contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(request().asyncStarted())
                .andReturn();
    }

    @Test
    void streamsTheRequestedFilesAsZip() throws Exception {
        store("k1", "a.txt", "alpha");
        store("k2", "a.txt", "second");

        MvcResult started = start("{\"fileKeys\":[\"k1\",\"k2\"],\"skipUnavailable\":false}");
        MvcResult done = mvc.perform(asyncDispatch(started))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/zip"))
                .andExpect(header().string("Accept-Ranges", "none"))
                .andReturn();

        assertThat(done.getResponse().getHeader("Content-Disposition")).startsWith("attachment;");
        assertThat(unzip(done.getResponse().getContentAsByteArray()))
                .containsExactly(Map.entry("a.txt", "alpha"), Map.entry("a (1).txt", "second"));
    }

    @Test
    void missingFile_is404_beforeStreaming() throws Exception {
        store("k1", "a.txt", "alpha");

        mvc.perform(post("/files/zip").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileKeys\":[\"k1\",\"nope\"],\"skipUnavailable\":false}"))
                .andExpect(request().asyncNotStarted())
                .andExpect(status().isNotFound());
    }

    @Test
    void tooManyFiles_is413_beforeStreaming() throws Exception {
        StringBuilder keys = new StringBuilder();
        for (int i = 0; i < 101; i++) {
            keys.append(i == 0 ? "" : ",").append("\"k").append(i).append('"');
        }

        mvc.perform(post("/files/zip").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileKeys\":[" + keys + "],\"skipUnavailable\":false}"))
                .andExpect(request().asyncNotStarted())
                .andExpect(status().is(413));
    }

    @Test
    void skipUnavailable_includesErrorReport() throws Exception {
        store("k1", "a.txt", "alpha");
        store("k2", "b.txt", "bravo");
        storage.delete(metadata.get("k2"));

        MvcResult started = start("{\"fileKeys\":[\"k1\",\"k2\"],\"skipUnavailable\":true}");
        MvcResult done = mvc.perform(asyncDispatch(started)).andExpect(status().isOk()).andReturn();

        Map<String, String> entries = unzip(done.getResponse().getContentAsByteArray());
        assertThat(entries).containsEntry("a.txt", "alpha").containsKey("_errors.txt");
        assertThat(entries.get("_errors.txt")).contains("b.txt");
    }
}
