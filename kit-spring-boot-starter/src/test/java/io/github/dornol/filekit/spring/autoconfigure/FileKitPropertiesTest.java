package io.github.dornol.filekit.spring.autoconfigure;

import io.github.dornol.filekit.image.ConvertOption;
import io.github.dornol.filekit.image.CropOption;
import io.github.dornol.filekit.image.ExifStripper;
import io.github.dornol.filekit.image.ImageCropper;
import io.github.dornol.filekit.image.ImageFormatConverter;
import io.github.dornol.filekit.image.ImageIOLimits;
import io.github.dornol.filekit.image.ImageResizer;
import io.github.dornol.filekit.image.ImageRotator;
import io.github.dornol.filekit.image.ImageWatermarker;
import io.github.dornol.filekit.image.ResizeOption;
import io.github.dornol.filekit.image.RotateAngle;
import io.github.dornol.filekit.image.RotateOption;
import io.github.dornol.filekit.image.ThumbnailGenerator;
import io.github.dornol.filekit.image.ThumbnailOption;
import io.github.dornol.filekit.image.WatermarkOption;
import io.github.dornol.filekit.image.WatermarkPosition;
import io.github.dornol.filekit.storage.FileStorageException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileKitPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FileKitAutoConfiguration.class));

    @Test
    void orphanGracePeriod_defaultAndValidation() {
        FileKitProperties props = new FileKitProperties();
        assertThat(props.getOrphanGracePeriod()).isEqualTo(Duration.ofHours(24));
        props.setOrphanGracePeriod(Duration.ZERO);
        assertThat(props.getOrphanGracePeriod()).isZero();
        assertThatThrownBy(() -> props.setOrphanGracePeriod(Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> props.setOrphanGracePeriod(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void defaultMaxUploadSize_isZero() {
        FileKitProperties props = new FileKitProperties();
        assertThat(props.getMaxUploadSize()).isEqualTo(0L);
    }

    @Test
    void setAndGetMaxUploadSize() {
        FileKitProperties props = new FileKitProperties();
        props.setMaxUploadSize(10 * 1024 * 1024);
        assertThat(props.getMaxUploadSize()).isEqualTo(10 * 1024 * 1024);
    }

    @Test
    void negativeMaxUploadSize_throws() {
        FileKitProperties props = new FileKitProperties();
        assertThatThrownBy(() -> props.setMaxUploadSize(-1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be negative");
    }

    @Test
    void zeroMaxUploadSize_isAllowed() {
        FileKitProperties props = new FileKitProperties();
        props.setMaxUploadSize(0);
        assertThat(props.getMaxUploadSize()).isEqualTo(0L);
    }

    @Test
    void propertiesBound_fromApplicationConfig() {
        contextRunner
                .withPropertyValues("file-kit.max-upload-size=52428800")
                .run(context -> {
                    assertThat(context).hasSingleBean(FileKitProperties.class);
                    FileKitProperties props = context.getBean(FileKitProperties.class);
                    assertThat(props.getMaxUploadSize()).isEqualTo(52428800L);
                });
    }

    @Test
    void propertiesBound_defaultWhenNotConfigured() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(FileKitProperties.class);
            FileKitProperties props = context.getBean(FileKitProperties.class);
            assertThat(props.getMaxUploadSize()).isEqualTo(0L);
        });
    }

    // ── verifyChecksumOnDownload ─────────────────────────────────────

    @Test
    void defaultVerifyChecksumOnDownload_isFalse() {
        FileKitProperties props = new FileKitProperties();
        assertThat(props.isVerifyChecksumOnDownload()).isFalse();
    }

    @Test
    void setAndGetVerifyChecksumOnDownload() {
        FileKitProperties props = new FileKitProperties();
        props.setVerifyChecksumOnDownload(true);
        assertThat(props.isVerifyChecksumOnDownload()).isTrue();
    }

    @Test
    void verifyChecksumOnDownload_boundFromConfig() {
        contextRunner
                .withPropertyValues("file-kit.verify-checksum-on-download=true")
                .run(context -> {
                    FileKitProperties props = context.getBean(FileKitProperties.class);
                    assertThat(props.isVerifyChecksumOnDownload()).isTrue();
                });
    }

    // ── maxPresignedExpiration ───────────────────────────────────────

    @Test
    void defaultMaxPresignedExpiration_isNull() {
        FileKitProperties props = new FileKitProperties();
        assertThat(props.getMaxPresignedExpiration()).isNull();
    }

    @Test
    void setAndGetMaxPresignedExpiration() {
        FileKitProperties props = new FileKitProperties();
        props.setMaxPresignedExpiration(Duration.ofHours(24));
        assertThat(props.getMaxPresignedExpiration()).isEqualTo(Duration.ofHours(24));
    }

    @Test
    void maxPresignedExpiration_null_isAllowed() {
        FileKitProperties props = new FileKitProperties();
        props.setMaxPresignedExpiration(Duration.ofHours(1));
        props.setMaxPresignedExpiration(null);
        assertThat(props.getMaxPresignedExpiration()).isNull();
    }

    @Test
    void maxPresignedExpiration_nonPositive_throws() {
        FileKitProperties props = new FileKitProperties();

        assertThatThrownBy(() -> props.setMaxPresignedExpiration(Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("maxPresignedExpiration must be positive");
        assertThatThrownBy(() -> props.setMaxPresignedExpiration(Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("maxPresignedExpiration must be positive");
    }

    @Test
    void maxPresignedExpiration_boundFromConfig() {
        contextRunner
                .withPropertyValues("file-kit.max-presigned-expiration=1h")
                .run(context -> {
                    FileKitProperties props = context.getBean(FileKitProperties.class);
                    assertThat(props.getMaxPresignedExpiration()).isEqualTo(Duration.ofHours(1));
        });
    }

    @Test
    void securityAndMetricsDefaults_areSafe() {
        FileKitProperties props = new FileKitProperties();
        assertThat(props.isEncryptionRequired()).isFalse();
        assertThat(props.isMetricsIncludeBucket()).isFalse();
    }

    @Test
    void securityAndMetricsOptions_bindFromConfig() {
        FileKitProperties props = new FileKitProperties();
        props.setEncryptionRequired(true);
        props.setMetricsIncludeBucket(true);
        assertThat(props.isEncryptionRequired()).isTrue();
        assertThat(props.isMetricsIncludeBucket()).isTrue();
    }

    // ── deduplication-enabled ──

    @Test
    void deduplicationEnabled_defaultsToFalse() {
        assertThat(new FileKitProperties().isDeduplicationEnabled()).isFalse();
    }

    @Test
    void deduplicationEnabled_boundFromProperty() {
        contextRunner
                .withPropertyValues("file-kit.deduplication-enabled=true")
                .run(context -> assertThat(context.getBean(FileKitProperties.class).isDeduplicationEnabled()).isTrue());
    }

    // ── image-max-pixels ──

    @Test
    void imageMaxPixels_defaultsToLibraryDefault() {
        assertThat(new FileKitProperties().getImageMaxPixels())
                .isEqualTo(ImageIOLimits.DEFAULT_MAX_PIXELS);
    }

    @Test
    void imageMaxPixels_nonPositive_throws() {
        FileKitProperties props = new FileKitProperties();
        assertThatThrownBy(() -> props.setImageMaxPixels(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> props.setImageMaxPixels(-1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void imageMaxPixels_invalidConfig_failsStartup() {
        contextRunner
                .withPropertyValues("file-kit.image-max-pixels=0")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void imageMaxPixels_appliedToEveryAutoConfiguredImageOperation() throws Exception {
        byte[] image = png(100, 100); // 10,000 px
        contextRunner
                .withPropertyValues("file-kit.image-max-pixels=9999")
                .run(context -> {
                    assertThat(context.getBean(FileKitProperties.class).getImageMaxPixels()).isEqualTo(9999L);
                    List<ThrowingCallable> calls = List.of(
                            () -> context.getBean(ImageResizer.class).resize(image, ResizeOption.fit(10, 10)),
                            () -> context.getBean(ImageWatermarker.class).apply(image,
                                    WatermarkOption.text("wm", WatermarkPosition.CENTER, 0.5f)),
                            () -> context.getBean(ImageRotator.class).rotate(image, RotateOption.of(RotateAngle.DEGREES_90)),
                            () -> context.getBean(ImageCropper.class).crop(image, CropOption.of(0, 0, 1, 1)),
                            () -> context.getBean(ExifStripper.class).strip(image),
                            () -> context.getBean(ImageFormatConverter.class).convert(image, ConvertOption.of("png")),
                            () -> context.getBean(ThumbnailGenerator.class).generate(image, ThumbnailOption.ofSize(10)));
                    for (ThrowingCallable call : calls) {
                        assertThatThrownBy(call)
                                .isInstanceOf(FileStorageException.class)
                                .extracting(e -> ((FileStorageException) e).getMessageKey())
                                .isEqualTo(FileStorageException.IMAGE_TOO_LARGE);
                    }
                });
    }

    @Test
    void imageMaxPixels_atLimit_imageOperationsWork() throws Exception {
        byte[] image = png(100, 100);
        contextRunner
                .withPropertyValues("file-kit.image-max-pixels=10000")
                .run(context -> assertThat(context.getBean(ImageResizer.class)
                        .resize(image, ResizeOption.fit(10, 10)).metadata().width()).isEqualTo(10));
    }

    private static byte[] png(int width, int height) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }
}
