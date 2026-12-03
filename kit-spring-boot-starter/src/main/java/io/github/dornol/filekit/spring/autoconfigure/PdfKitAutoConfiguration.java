package io.github.dornol.filekit.spring.autoconfigure;

import io.github.dornol.filekit.pdf.PdfBoxMetadataExtractor;
import io.github.dornol.filekit.pdf.PdfBoxThumbnailGenerator;
import io.github.dornol.filekit.pdf.PdfMetadataExtractor;
import io.github.dornol.filekit.pdf.PdfThumbnailGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Auto-configuration for PDF processing features.
 * Only activated when Apache PDFBox is on the classpath.
 */
@AutoConfiguration
@ConditionalOnClass(name = "org.apache.pdfbox.pdmodel.PDDocument")
@EnableConfigurationProperties(FileKitProperties.class)
public class PdfKitAutoConfiguration {

    /** Creates the configuration; instantiated by Spring. */
    public PdfKitAutoConfiguration() {
    }

    private static final Logger log = LoggerFactory.getLogger(PdfKitAutoConfiguration.class);

    /**
     * Default PDFBox-based {@link PdfMetadataExtractor}.
     *
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public PdfMetadataExtractor pdfMetadataExtractor() {
        log.debug("Registering default PdfBoxMetadataExtractor");
        return new PdfBoxMetadataExtractor();
    }

    /**
     * Default PDFBox-based {@link PdfThumbnailGenerator}, limited to
     * {@code file-kit.image-max-pixels} pixels per thumbnail.
     *
     * @param properties file-kit properties
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public PdfThumbnailGenerator pdfThumbnailGenerator(FileKitProperties properties) {
        log.debug("Registering default PdfBoxThumbnailGenerator");
        return new PdfBoxThumbnailGenerator(properties.getImageMaxPixels());
    }
}
