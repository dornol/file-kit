package io.github.dornol.filekit.example.infra;

import io.github.dornol.filekit.example.config.StorageType;
import io.github.dornol.filekit.storage.local.ObjectKeyStrategy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

/**
 * Registers a {@link io.github.dornol.filekit.storage.local.LocalFileStorage}
 * with hash-prefixed directory layout as a Spring bean.
 */
@Component
// dornguard-ignore java.fully-qualified-type -- this class shares its simple name with the library type io.github.dornol.filekit.storage.local.LocalFileStorage, so the superclass must be qualified
public class LocalFileStorage extends io.github.dornol.filekit.storage.local.LocalFileStorage {

    /**
     * @param baseDir storage root; {@code app.local-storage.base-dir}. The
     *                development default lives under the system temp
     *                directory, which the OS may clean: set a durable path
     *                in production.
     */
    public LocalFileStorage(
            @Value("${app.local-storage.base-dir:${java.io.tmpdir}/file-kit-example}") Path baseDir) {
        super(baseDir, StorageType.LOCAL, ObjectKeyStrategy.hashPrefixed(2));
    }
}
