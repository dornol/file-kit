package io.github.dornol.filekit.image;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.Objects;

/**
 * Default {@link ImagePlaceholderGenerator} implementation using ImageIO.
 *
 * <p>The image is decoded (subject to the pixel limit, see
 * {@link ImageIOLimits}) and scaled down so its longer side is at most
 * {@value #SAMPLE_SIZE} pixels; both values are computed from that sample,
 * which keeps the cost independent of the image size after decoding.</p>
 *
 * <ul>
 *   <li><b>Dominant color</b>: pixels are grouped by color (4 bits per
 *       channel) and the average color of the largest group is returned.
 *       Mostly transparent pixels (alpha below 50%) are ignored; a fully
 *       transparent image yields white.</li>
 *   <li><b>BlurHash</b>: encoded per the
 *       <a href="https://github.com/woltapp/blurhash/blob/master/Algorithm.md">BlurHash
 *       algorithm</a>. BlurHash has no alpha channel, so transparent areas
 *       are composited over white first.</li>
 * </ul>
 *
 * <p>Instances are stateless and thread-safe.</p>
 *
 * @since 0.2.4
 */
public class ImageIOPlaceholderGenerator implements ImagePlaceholderGenerator {

    /** Longest side, in pixels, of the sample both values are computed from. */
    static final int SAMPLE_SIZE = 64;

    private final long maxPixels;

    /** Creates a generator with the default pixel limit. */
    public ImageIOPlaceholderGenerator() {
        this(ImageIOLimits.DEFAULT_MAX_PIXELS);
    }

    /**
     * Creates a generator with a custom decoding limit.
     *
     * @param maxPixels maximum width &times; height to decode; larger images are
     *                  rejected with {@link io.github.dornol.filekit.storage.FileStorageException#IMAGE_TOO_LARGE}
     * @throws IllegalArgumentException if {@code maxPixels} is not positive
     */
    public ImageIOPlaceholderGenerator(long maxPixels) {
        this.maxPixels = ImageIOLimits.requirePositive(maxPixels);
    }

    @Override
    public ImagePlaceholder generate(byte[] imageBytes, PlaceholderOption option) {
        Objects.requireNonNull(imageBytes, "imageBytes");
        Objects.requireNonNull(option, "option");
        BufferedImage source = ImageIOUtils.readImage(imageBytes, maxPixels);
        BufferedImage sample = sample(source);
        int w = sample.getWidth();
        int h = sample.getHeight();
        int[] argb = sample.getRGB(0, 0, w, h, null, 0, w);

        return new ImagePlaceholder(
                source.getWidth(), source.getHeight(),
                dominantColor(argb),
                BlurHashEncoder.encode(overWhite(argb), w, h, option.componentsX(), option.componentsY()));
    }

    /** Scales the image down (never up) to at most {@link #SAMPLE_SIZE} pixels on its longer side, as ARGB. */
    static BufferedImage sample(BufferedImage source) {
        int srcW = source.getWidth();
        int srcH = source.getHeight();
        double scale = Math.min(1.0, (double) SAMPLE_SIZE / Math.max(srcW, srcH));
        int w = Math.max(1, (int) Math.round(srcW * scale));
        int h = Math.max(1, (int) Math.round(srcH * scale));
        BufferedImage sample = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = sample.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(source, 0, 0, w, h, null);
        } finally {
            g.dispose();
        }
        return sample;
    }

    /**
     * Returns the average color of the most populated 4-bit-per-channel color
     * bucket among pixels that are at least half opaque, or white if there are none.
     */
    static String dominantColor(int[] argb) {
        int[] count = new int[4096];
        long[] red = new long[4096];
        long[] green = new long[4096];
        long[] blue = new long[4096];
        int best = -1;
        for (int pixel : argb) {
            if ((pixel >>> 24) < 128) {
                continue;
            }
            int r = (pixel >> 16) & 0xFF;
            int g = (pixel >> 8) & 0xFF;
            int b = pixel & 0xFF;
            int bucket = ((r >> 4) << 8) | ((g >> 4) << 4) | (b >> 4);
            count[bucket]++;
            red[bucket] += r;
            green[bucket] += g;
            blue[bucket] += b;
            // Ties go to the bucket that reached the count first: deterministic for a given image.
            if (best < 0 || count[bucket] > count[best]) {
                best = bucket;
            }
        }
        if (best < 0) {
            return "#ffffff";
        }
        int n = count[best];
        return String.format("#%02x%02x%02x",
                Math.round((float) red[best] / n),
                Math.round((float) green[best] / n),
                Math.round((float) blue[best] / n));
    }

    /** Composites non-premultiplied ARGB pixels over white, returning opaque RGB. */
    private static int[] overWhite(int[] argb) {
        int[] rgb = new int[argb.length];
        for (int i = 0; i < argb.length; i++) {
            int pixel = argb[i];
            int a = pixel >>> 24;
            if (a == 255) {
                rgb[i] = pixel & 0xFFFFFF;
                continue;
            }
            int r = blend((pixel >> 16) & 0xFF, a);
            int g = blend((pixel >> 8) & 0xFF, a);
            int b = blend(pixel & 0xFF, a);
            rgb[i] = (r << 16) | (g << 8) | b;
        }
        return rgb;
    }

    private static int blend(int channel, int alpha) {
        return (channel * alpha + 255 * (255 - alpha) + 127) / 255;
    }
}
