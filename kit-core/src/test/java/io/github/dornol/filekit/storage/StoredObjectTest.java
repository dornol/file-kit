package io.github.dornol.filekit.storage;

import io.github.dornol.filekit.domain.FileLocation;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StoredObjectTest {

    enum S { A }

    private final FileLocation location = new FileLocation("bucket", "k.txt", S.A);

    @Test
    void holdsComponents() {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        StoredObject object = new StoredObject(location, 0, now);
        assertEquals(location, object.location());
        assertEquals(0, object.size());
        assertEquals(now, object.lastModified());
    }

    @Test
    void rejectsInvalidComponents() {
        assertThrows(NullPointerException.class, () -> new StoredObject(null, 1, Instant.now()));
        assertThrows(NullPointerException.class, () -> new StoredObject(location, 1, null));
        assertThrows(IllegalArgumentException.class, () -> new StoredObject(location, -1, Instant.now()));
    }
}
