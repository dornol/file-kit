package io.github.dornol.filekit.download;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ZipEntryRequestTest {

    @Test
    void factories() {
        assertNull(ZipEntryRequest.of("k").entryName());
        assertEquals("k", ZipEntryRequest.of("k").fileKey());
        assertEquals("dir/a.txt", ZipEntryRequest.of("k", "dir/a.txt").entryName());
    }

    @Test
    void rejectsNulls() {
        assertThrows(NullPointerException.class, () -> ZipEntryRequest.of(null));
        assertThrows(NullPointerException.class, () -> ZipEntryRequest.of("k", null));
    }

    @Test
    void acceptsSafeRelativePaths() {
        for (String ok : new String[]{"a.txt", "dir/a.txt", "a/b/c/d.bin", "보고서/최종.pdf", ".hidden", "a b.txt"}) {
            assertDoesNotThrow(() -> ZipEntryRequest.of("k", ok), ok);
        }
    }

    @Test
    void rejectsZipSlipAndMalformedPaths() {
        String[] bad = {
                "", "/etc/passwd", "../x", "a/../../x", "a/./b", "./a", "a/", "a//b",
                "a\\b", "..\\x", "a/..", "...", "a/ ", "line\nbreak", "tab\tname", "x".repeat(201)
        };
        for (String name : bad) {
            assertThrows(IllegalArgumentException.class, () -> ZipEntryRequest.of("k", name), name);
        }
    }
}
