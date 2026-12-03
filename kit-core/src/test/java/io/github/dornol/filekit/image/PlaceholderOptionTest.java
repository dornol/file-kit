package io.github.dornol.filekit.image;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlaceholderOptionTest {

    @Test
    void defaults_are4x3() {
        PlaceholderOption option = PlaceholderOption.defaults();
        assertEquals(4, option.componentsX());
        assertEquals(3, option.componentsY());
    }

    @Test
    void acceptsBounds() {
        assertDoesNotThrow(() -> new PlaceholderOption(1, 1));
        assertDoesNotThrow(() -> new PlaceholderOption(9, 9));
    }

    @Test
    void rejectsOutOfRange() {
        IllegalArgumentException x = assertThrows(IllegalArgumentException.class, () -> new PlaceholderOption(0, 3));
        assertTrue(x.getMessage().contains("componentsX"));
        IllegalArgumentException y = assertThrows(IllegalArgumentException.class, () -> new PlaceholderOption(4, 10));
        assertTrue(y.getMessage().contains("componentsY"));
        assertThrows(IllegalArgumentException.class, () -> new PlaceholderOption(10, 1));
        assertThrows(IllegalArgumentException.class, () -> new PlaceholderOption(1, 0));
    }
}
