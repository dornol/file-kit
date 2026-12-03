package io.github.dornol.filekit.image;

import org.junit.jupiter.api.Test;

import java.util.function.IntBinaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Expected hashes were produced by the reference Python port of BlurHash
 * ({@code pip install blurhash}, {@code blurhash.encode(image, cx, cy)}) for the
 * same pixel functions.
 */
class BlurHashEncoderTest {

    private static int[] pixels(int width, int height, IntBinaryOperator rgbAt) {
        int[] rgb = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                rgb[y * width + x] = rgbAt.applyAsInt(x, y);
            }
        }
        return rgb;
    }

    private static int rgb(int r, int g, int b) {
        return (r << 16) | (g << 8) | b;
    }

    private static int[] gradient8x6() {
        return pixels(8, 6, (x, y) -> rgb(x * 32, y * 40, (x * y * 7) % 256));
    }

    @Test
    void gradient_4x3_matchesReference() {
        assertEquals("LjF=a431a{xtzDNNfQnPeof9fQf6", BlurHashEncoder.encode(gradient8x6(), 8, 6, 4, 3));
    }

    @Test
    void singleComponent_isDcOnly_matchesReference() {
        assertEquals("00F=a4", BlurHashEncoder.encode(gradient8x6(), 8, 6, 1, 1));
    }

    @Test
    void maximumComponents_matchReference() {
        // Python's (x*31^y*97)%256 parses as ((x*31) ^ (y*97)) % 256
        int[] noise = pixels(17, 11, (x, y) -> rgb(
                (x * 73 + y * 151) % 256,
                (x * x * 19 + y * 7) % 256,
                ((x * 31) ^ (y * 97)) % 256));

        String hash = BlurHashEncoder.encode(noise, 17, 11, 9, 9);

        assertEquals("|OHL^_v:h,vBh-*FQ=zzMO#uf~RkVsV_rxXgXgXNNIWSbXXLnmryS^X8Rk-:V=V[XJSvbfRkn6NHw4n-WqkDnm"
                + "#WS}bcai.6WSrtW8w1ohOTjZR.rsWSWBbVWVNFOmbUNt-:nMR%k4R%XBf5V[i_jFWjWBbSOGwRk7slSc", hash);
        assertEquals(4 + 2 * 81, hash.length());
    }

    @Test
    void solidColor_matchesReference() {
        int[] solid = pixels(5, 5, (x, y) -> rgb(200, 100, 50));
        assertEquals("LbM|T9}XfQ}X}XxFfQxFfQfQfQfQ", BlurHashEncoder.encode(solid, 5, 5, 4, 3));
    }

    @Test
    void nonSquareComponents_matchReference() {
        int[] stripes = pixels(10, 4, (x, y) -> x % 2 == 1 ? 0xFFFFFF : 0x000000);
        assertEquals("TfLqe9fQfQ~qfQfQfQfQfQ~qfQfQ", BlurHashEncoder.encode(stripes, 10, 4, 3, 4));
    }

    @Test
    void sizeFlagAndLengthFollowComponents() {
        int[] solid = pixels(3, 3, (x, y) -> 0x336699);
        for (int cx = 1; cx <= 9; cx++) {
            for (int cy = 1; cy <= 9; cy++) {
                String hash = BlurHashEncoder.encode(solid, 3, 3, cx, cy);
                assertEquals(4 + 2 * cx * cy, hash.length());
                int sizeFlag = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz#$%*+,-.:;=?@[]^_{|}~"
                        .indexOf(hash.charAt(0));
                assertEquals((cx - 1) + (cy - 1) * 9, sizeFlag);
            }
        }
    }

    @Test
    void singlePixel_dcIsThePixelColor() {
        // 1x1: DC = linear(pixel), which round-trips exactly through sRGB.
        String hash = BlurHashEncoder.encode(new int[]{rgb(18, 52, 86)}, 1, 1, 1, 1);
        assertEquals(6, hash.length());
        String base83 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz#$%*+,-.:;=?@[]^_{|}~";
        int dc = 0;
        for (char c : hash.substring(2).toCharArray()) {
            dc = dc * 83 + base83.indexOf(c);
        }
        assertEquals(rgb(18, 52, 86), dc);
        assertTrue(hash.startsWith("00"));
    }
}
