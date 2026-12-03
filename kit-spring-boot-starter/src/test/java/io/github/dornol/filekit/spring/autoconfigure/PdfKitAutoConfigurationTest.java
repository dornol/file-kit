package io.github.dornol.filekit.spring.autoconfigure;

import io.github.dornol.filekit.image.ImageMetadata;
import io.github.dornol.filekit.image.ResizeResult;
import io.github.dornol.filekit.image.ThumbnailOption;
import io.github.dornol.filekit.pdf.PdfBoxMetadataExtractor;
import io.github.dornol.filekit.pdf.PdfMetadata;
import io.github.dornol.filekit.pdf.PdfMetadataExtractor;
import io.github.dornol.filekit.pdf.PdfBoxThumbnailGenerator;
import io.github.dornol.filekit.pdf.PdfThumbnailGenerator;
import io.github.dornol.filekit.storage.FileStorageException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PdfKitAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(PdfKitAutoConfiguration.class));

    @Test
    void registersDefaultPdfMetadataExtractor() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(PdfMetadataExtractor.class);
            assertThat(context.getBean(PdfMetadataExtractor.class))
                    .isInstanceOf(PdfBoxMetadataExtractor.class);
        });
    }

    @Test
    void userDefinedExtractor_takesPriority() {
        contextRunner
                .withUserConfiguration(CustomPdfConfig.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(PdfMetadataExtractor.class);
                    assertThat(context.getBean(PdfMetadataExtractor.class))
                            .isSameAs(context.getBean("customPdfExtractor"));
                });
    }

    @Test
    void registersDefaultPdfThumbnailGenerator() throws IOException {
        byte[] pdf = singlePagePdf();
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(PdfThumbnailGenerator.class);
            PdfThumbnailGenerator generator = context.getBean(PdfThumbnailGenerator.class);
            assertThat(generator).isInstanceOf(PdfBoxThumbnailGenerator.class);
            assertThat(generator.generate(pdf, ThumbnailOption.ofSize(100)).metadata().width())
                    .isEqualTo(100);
        });
    }

    @Test
    void thumbnailGenerator_honorsImageMaxPixels() throws IOException {
        byte[] pdf = singlePagePdf();
        contextRunner
                .withPropertyValues("file-kit.image-max-pixels=9999")
                .run(context -> {
                    PdfThumbnailGenerator generator = context.getBean(PdfThumbnailGenerator.class);
                    assertThatThrownBy(() -> generator.generate(pdf, ThumbnailOption.ofSize(100)))
                            .isInstanceOfSatisfying(FileStorageException.class, e ->
                                    assertThat(e.getMessageKey()).isEqualTo(FileStorageException.IMAGE_TOO_LARGE));
                    assertThat(generator.generate(pdf, ThumbnailOption.ofSize(99)).metadata().height())
                            .isEqualTo(99);
                });
    }

    @Test
    void userDefinedThumbnailGenerator_takesPriority() {
        contextRunner
                .withUserConfiguration(CustomThumbnailConfig.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(PdfThumbnailGenerator.class);
                    assertThat(context.getBean(PdfThumbnailGenerator.class))
                            .isSameAs(context.getBean("customThumbnailGenerator"));
                });
    }

    @Test
    void worksAlongsideFileKitAutoConfiguration() {
        contextRunner
                .withConfiguration(AutoConfigurations.of(FileKitAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(FileKitProperties.class);
                    assertThat(context).hasSingleBean(PdfThumbnailGenerator.class);
                });
    }

    private static byte[] singlePagePdf() throws IOException {
        try (PDDocument document = new PDDocument()) {
            document.addPage(new PDPage(new PDRectangle(100, 100)));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    @Configuration
    static class CustomThumbnailConfig {
        @Bean
        PdfThumbnailGenerator customThumbnailGenerator() {
            return (pdfBytes, pageIndex, option) -> new ResizeResult(new byte[0], new ImageMetadata(1, 1, "png"));
        }
    }

    @Configuration
    static class CustomPdfConfig {
        @Bean
        PdfMetadataExtractor customPdfExtractor() {
            return pdfBytes -> new PdfMetadata(0, null, null, null, null);
        }
    }
}
