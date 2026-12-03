package io.github.dornol.filekit.image;

/**
 * BlurHash encoder following the reference implementation
 * (<a href="https://github.com/woltapp/blurhash">woltapp/blurhash</a>, MIT).
 */
final class BlurHashEncoder {

    private static final String BASE83 =
            "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz#$%*+,-.:;=?@[]^_{|}~";

    private static final double[] SRGB_TO_LINEAR = new double[256];

    static {
        for (int i = 0; i < 256; i++) {
            double v = i / 255.0;
            SRGB_TO_LINEAR[i] = v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
        }
    }

    private BlurHashEncoder() {
    }

    /**
     * Encodes opaque {@code 0xRRGGBB} pixels (row-major) as a BlurHash.
     *
     * @param rgb         pixels, {@code width * height} entries
     * @param width       image width
     * @param height      image height
     * @param componentsX horizontal components (1 - 9)
     * @param componentsY vertical components (1 - 9)
     * @return the BlurHash
     */
    static String encode(int[] rgb, int width, int height, int componentsX, int componentsY) {
        double[][] factors = new double[componentsX * componentsY][];
        double[] cosX = new double[width];
        double[] cosY = new double[height];
        for (int j = 0; j < componentsY; j++) {
            for (int y = 0; y < height; y++) {
                cosY[y] = Math.cos(Math.PI * j * y / height);
            }
            for (int i = 0; i < componentsX; i++) {
                for (int x = 0; x < width; x++) {
                    cosX[x] = Math.cos(Math.PI * i * x / width);
                }
                double r = 0;
                double g = 0;
                double b = 0;
                for (int y = 0; y < height; y++) {
                    for (int x = 0; x < width; x++) {
                        double basis = cosX[x] * cosY[y];
                        int pixel = rgb[y * width + x];
                        r += basis * SRGB_TO_LINEAR[(pixel >> 16) & 0xFF];
                        g += basis * SRGB_TO_LINEAR[(pixel >> 8) & 0xFF];
                        b += basis * SRGB_TO_LINEAR[pixel & 0xFF];
                    }
                }
                double scale = (i == 0 && j == 0 ? 1.0 : 2.0) / ((double) width * height);
                factors[j * componentsX + i] = new double[]{r * scale, g * scale, b * scale};
            }
        }

        StringBuilder hash = new StringBuilder(4 + 2 * factors.length);
        appendBase83(hash, (componentsX - 1) + (componentsY - 1) * 9, 1);

        double maximumValue;
        if (factors.length > 1) {
            double actualMaximum = 0;
            for (int k = 1; k < factors.length; k++) {
                for (double c : factors[k]) {
                    actualMaximum = Math.max(actualMaximum, Math.abs(c));
                }
            }
            int quantisedMaximum = (int) Math.max(0, Math.min(82, Math.floor(actualMaximum * 166 - 0.5)));
            maximumValue = (quantisedMaximum + 1) / 166.0;
            appendBase83(hash, quantisedMaximum, 1);
        } else {
            maximumValue = 1;
            appendBase83(hash, 0, 1);
        }

        double[] dc = factors[0];
        appendBase83(hash, (linearToSrgb(dc[0]) << 16) + (linearToSrgb(dc[1]) << 8) + linearToSrgb(dc[2]), 4);
        for (int k = 1; k < factors.length; k++) {
            double[] ac = factors[k];
            int value = quantiseAc(ac[0], maximumValue) * 19 * 19
                    + quantiseAc(ac[1], maximumValue) * 19
                    + quantiseAc(ac[2], maximumValue);
            appendBase83(hash, value, 2);
        }
        return hash.toString();
    }

    private static int linearToSrgb(double value) {
        double v = Math.max(0, Math.min(1, value));
        if (v <= 0.0031308) {
            return (int) (v * 12.92 * 255 + 0.5);
        }
        return (int) ((1.055 * Math.pow(v, 1 / 2.4) - 0.055) * 255 + 0.5);
    }

    private static int quantiseAc(double value, double maximumValue) {
        double v = value / maximumValue;
        double signPow = Math.copySign(Math.sqrt(Math.abs(v)), v);
        return (int) Math.max(0, Math.min(18, Math.floor(signPow * 9 + 9.5)));
    }

    private static void appendBase83(StringBuilder out, int value, int length) {
        for (int i = 1; i <= length; i++) {
            int divisor = 1;
            for (int k = 0; k < length - i; k++) {
                divisor *= 83;
            }
            out.append(BASE83.charAt((value / divisor) % 83));
        }
    }
}
