package io.github.dornol.filekit.image;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ImagePlaceholderTest {

    @Test
    void holdsComponents() {
        ImagePlaceholder p = new ImagePlaceholder(4, 3, "#a0b1c2", "00F=a4");
        assertEquals(4, p.width());
        assertEquals(3, p.height());
        assertEquals("#a0b1c2", p.dominantColor());
        assertEquals("00F=a4", p.blurHash());
    }

    @Test
    void rejectsNonPositiveDimensions() {
        assertThrows(IllegalArgumentException.class, () -> new ImagePlaceholder(0, 3, "#000000", "x"));
        assertThrows(IllegalArgumentException.class, () -> new ImagePlaceholder(3, -1, "#000000", "x"));
    }

    @Test
    void rejectsNulls() {
        assertThrows(NullPointerException.class, () -> new ImagePlaceholder(1, 1, null, "x"));
        assertThrows(NullPointerException.class, () -> new ImagePlaceholder(1, 1, "#000000", null));
    }

    @Test
    void rejectsMalformedColor() {
        for (String bad : new String[]{"000000", "#00000", "#0000000", "#ABCDEF", "#gggggg", "red"}) {
            assertThrows(IllegalArgumentException.class, () -> new ImagePlaceholder(1, 1, bad, "x"), bad);
        }
    }
}
