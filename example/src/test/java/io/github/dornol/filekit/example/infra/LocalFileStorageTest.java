package io.github.dornol.filekit.example.infra;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class LocalFileStorageTest {

    @Test
    void usesConfiguredBaseDirectory(@TempDir Path dir) {
        LocalFileStorage storage = new LocalFileStorage(dir.resolve("files"));

        assertThat(storage.baseDirectory()).isEqualTo(dir.resolve("files").toAbsolutePath().normalize());
    }
}
