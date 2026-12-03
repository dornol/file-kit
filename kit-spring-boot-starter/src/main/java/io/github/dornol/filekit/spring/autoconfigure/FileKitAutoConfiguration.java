package io.github.dornol.filekit.spring.autoconfigure;

import io.github.dornol.filekit.archive.ArchiveMetadataExtractor;
import io.github.dornol.filekit.archive.ZipArchiveMetadataExtractor;
import io.github.dornol.filekit.delete.FileDeleteService;
import io.github.dornol.filekit.download.FileDownloadService;
import io.github.dornol.filekit.download.ZipDownloadService;
import io.github.dornol.filekit.metadata.FileRenameService;
import io.github.dornol.filekit.orphan.OrphanScanner;
import io.github.dornol.filekit.event.FileEventPublisher;
import io.github.dornol.filekit.image.DefaultThumbnailGenerator;
import io.github.dornol.filekit.image.ExifStripper;
import io.github.dornol.filekit.image.ImageFormatConverter;
import io.github.dornol.filekit.image.ImageIOExifStripper;
import io.github.dornol.filekit.image.ImageIOFormatConverter;
import io.github.dornol.filekit.image.ImageIOPlaceholderGenerator;
import io.github.dornol.filekit.image.ImagePlaceholderGenerator;
import io.github.dornol.filekit.image.ImageIOMetadataExtractor;
import io.github.dornol.filekit.image.ImageIOResizer;
import io.github.dornol.filekit.image.ImageIOWatermarker;
import io.github.dornol.filekit.image.ImageMetadataExtractor;
import io.github.dornol.filekit.image.ImageCropper;
import io.github.dornol.filekit.image.ImageIOCropper;
import io.github.dornol.filekit.image.ImageIORotator;
import io.github.dornol.filekit.image.ImageResizer;
import io.github.dornol.filekit.image.ImageRotator;
import io.github.dornol.filekit.image.ImageWatermarker;
import io.github.dornol.filekit.image.ThumbnailGenerator;
import io.github.dornol.filekit.quota.QuotaChecker;
import io.github.dornol.filekit.transfer.FileTransferService;
import io.github.dornol.filekit.scan.VirusScanner;
import io.github.dornol.filekit.spi.ChecksumCalculator;
import io.github.dornol.filekit.spi.FileEncryptor;
import io.github.dornol.filekit.spi.FileEventListener;
import io.github.dornol.filekit.spi.FileFormatExtractor;
import io.github.dornol.filekit.spi.FileMetadataRepository;
import io.github.dornol.filekit.spi.NoOpFileEncryptor;
import io.github.dornol.filekit.spi.QuotaPolicy;
import io.github.dornol.filekit.spi.QuotaUsageProvider;
import io.github.dornol.filekit.spi.Sha256ChecksumCalculator;
import io.github.dornol.filekit.spring.download.SpringDownloadService;
import io.github.dornol.filekit.spring.upload.ReactiveFileUploadService;
import io.github.dornol.filekit.spring.actuate.FileKitStorageHealthIndicator;
import io.github.dornol.filekit.spring.validator.MultipartFileArrayValidator;
import io.github.dornol.filekit.spring.validator.MultipartFileCollectionValidator;
import io.github.dornol.filekit.spring.validator.MultipartFileValidator;
import io.github.dornol.filekit.spring.validator.TikaMediaTypeDetector;
import io.github.dornol.filekit.storage.FileStorage;
import io.github.dornol.filekit.storage.FileStorageResolver;
import io.github.dornol.filekit.upload.FileUploadService;
import io.github.dornol.filekit.validator.DefaultMediaTypeDetector;
import io.github.dornol.filekit.validator.FileValidationHelper;
import io.github.dornol.filekit.validator.MediaTypeDetector;
import io.micrometer.core.instrument.MeterRegistry;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.ClassUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Spring Boot auto-configuration for file-kit.
 *
 * <p>Automatically registers the following beans:</p>
 * <ul>
 *   <li>{@link MediaTypeDetector} &mdash; Tika-based (if on classpath), otherwise Java built-in</li>
 *   <li>{@link FileValidationHelper}</li>
 *   <li>{@link MultipartFileValidator}, {@link MultipartFileArrayValidator},
 *       {@link MultipartFileCollectionValidator}</li>
 *   <li>{@link FileStorageResolver}, {@link FileUploadService}, {@link FileDownloadService},
 *       {@link FileDeleteService}, {@link SpringDownloadService} &mdash; when port beans are available</li>
 *   <li>{@link QuotaChecker} &mdash; when both {@link QuotaPolicy} and {@link QuotaUsageProvider} are available</li>
 *   <li>{@link FileEventPublisher} &mdash; always registered, with any available {@link FileEventListener}s</li>
 * </ul>
 *
 * <p>All beans are {@code @ConditionalOnMissingBean}, so user-defined beans always take priority.</p>
 *
 * <p>Ordered after Spring Boot's meter-registry auto-configuration (referenced by
 * name for both Boot 3 and Boot 4) so that {@link FileKitMetrics}'s
 * {@code @ConditionalOnBean(MeterRegistry)} sees the actuator-provided registry.</p>
 *
 * @see FileKitProperties
 */
@AutoConfiguration(afterName = {
        // Spring Boot 4 (spring-boot-micrometer-metrics)
        "org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration",
        // Spring Boot 3 (spring-boot-actuator-autoconfigure)
        "org.springframework.boot.actuate.autoconfigure.metrics.CompositeMeterRegistryAutoConfiguration"
})
@EnableConfigurationProperties(FileKitProperties.class)
public class FileKitAutoConfiguration {

    /** Creates the configuration; instantiated by Spring. */
    public FileKitAutoConfiguration() {
    }

    private static final Logger log = LoggerFactory.getLogger(FileKitAutoConfiguration.class);

    /**
     * Media type detector: {@link TikaMediaTypeDetector} when Apache Tika is on the classpath, otherwise {@link DefaultMediaTypeDetector}.
     *
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public MediaTypeDetector mediaTypeDetector() {
        if (ClassUtils.isPresent("org.apache.tika.Tika", getClass().getClassLoader())) {
            log.info("Registering TikaMediaTypeDetector (Apache Tika detected on classpath)");
            return new TikaMediaTypeDetector();
        }
        log.warn("Registering DefaultMediaTypeDetector (Java URLConnection-based). "
                + "For better accuracy, add Apache Tika to your classpath.");
        return new DefaultMediaTypeDetector();
    }

    /**
     * Default {@link FileValidationHelper}.
     *
     * @param detector detects media types
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public FileValidationHelper fileValidationHelper(MediaTypeDetector detector) {
        log.debug("Registering FileValidationHelper with {}", detector.getClass().getSimpleName());
        return new FileValidationHelper(detector);
    }

    /**
     * Default {@link MultipartFileValidator}.
     *
     * @param helper shared validation checks
     * @param properties file-kit configuration properties
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public MultipartFileValidator multipartFileValidator(FileValidationHelper helper, FileKitProperties properties) {
        return new MultipartFileValidator(helper, properties.getMaxUploadSize());
    }

    /**
     * Default {@link MultipartFileArrayValidator}.
     *
     * @param helper shared validation checks
     * @param properties file-kit configuration properties
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public MultipartFileArrayValidator multipartFileArrayValidator(FileValidationHelper helper, FileKitProperties properties) {
        return new MultipartFileArrayValidator(helper, properties.getMaxUploadSize());
    }

    /**
     * Default {@link MultipartFileCollectionValidator}.
     *
     * @param helper shared validation checks
     * @param properties file-kit configuration properties
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public MultipartFileCollectionValidator multipartFileCollectionValidator(FileValidationHelper helper, FileKitProperties properties) {
        return new MultipartFileCollectionValidator(helper, properties.getMaxUploadSize());
    }

    /**
     * SHA-256 checksum calculator.
     *
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public ChecksumCalculator checksumCalculator() {
        log.debug("Registering default Sha256ChecksumCalculator");
        return new Sha256ChecksumCalculator();
    }

    /**
     * Resolves storage backends; registered when at least one {@link FileStorage} bean exists.
     *
     * @param storages the registered storage backends
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(FileStorage.class)
    public FileStorageResolver fileStorageResolver(List<FileStorage> storages) {
        log.info("Registering FileStorageResolver with {} storage(s)", storages.size());
        return new FileStorageResolver(storages);
    }

    /**
     * Pass-through {@link NoOpFileEncryptor} used when the application registers no encryptor.
     *
     * @param properties file-kit configuration properties
     * @return the bean
     * @throws IllegalStateException if {@code file-kit.encryption-required} is true
     */
    @Bean
    @ConditionalOnMissingBean
    public FileEncryptor fileEncryptor(FileKitProperties properties) {
        if (properties.isEncryptionRequired()) {
            throw new IllegalStateException("file-kit.encryption-required=true but no FileEncryptor bean is configured");
        }
        log.warn("File-kit at-rest encryption is disabled; configure a FileEncryptor or set encryption-required=false explicitly");
        log.debug("Registering default NoOpFileEncryptor");
        return new NoOpFileEncryptor();
    }

    /**
     * Quota checker; registered when both a {@link QuotaPolicy} and a {@link QuotaUsageProvider} bean exist.
     *
     * @param policy the quota limit
     * @param provider the current quota usage
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({QuotaPolicy.class, QuotaUsageProvider.class})
    public QuotaChecker quotaChecker(QuotaPolicy policy, QuotaUsageProvider provider) {
        log.info("Registering QuotaChecker");
        return new QuotaChecker(policy, provider);
    }

    /**
     * Publishes lifecycle events to every {@link FileEventListener} bean.
     *
     * @param listeners event listeners, in their declared order
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public FileEventPublisher fileEventPublisher(ObjectProvider<FileEventListener> listeners) {
        List<FileEventListener> list = listeners.orderedStream().toList();
        log.info("Registering FileEventPublisher with {} listener(s)", list.size());
        return new FileEventPublisher(list);
    }

    /**
     * Default {@link FileUploadService}.
     *
     * @param checksumCalculator computes content checksums
     * @param metadataRepository the application's metadata repository
     * @param formatExtractor detects the stored file format
     * @param storageResolver finds the storage backend for a storage type
     * @param properties file-kit configuration properties
     * @param virusScannerProvider optional virus scanner
     * @param fileEncryptor at-rest encryption
     * @param quotaCheckerProvider optional quota checker
     * @param eventPublisher publishes lifecycle events
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({FileMetadataRepository.class, FileFormatExtractor.class, FileStorageResolver.class})
    public FileUploadService fileUploadService(ChecksumCalculator checksumCalculator,
                                               FileMetadataRepository metadataRepository,
                                               FileFormatExtractor formatExtractor,
                                               FileStorageResolver storageResolver,
                                               FileKitProperties properties,
                                               ObjectProvider<VirusScanner> virusScannerProvider,
                                               FileEncryptor fileEncryptor,
                                               ObjectProvider<QuotaChecker> quotaCheckerProvider,
                                               FileEventPublisher eventPublisher) {
        long maxUploadSize = properties.getMaxUploadSize();
        VirusScanner virusScanner = virusScannerProvider.getIfAvailable();
        QuotaChecker quotaChecker = quotaCheckerProvider.getIfAvailable();
        boolean deduplication = properties.isDeduplicationEnabled();
        log.info("Registering FileUploadService (maxUploadSize={}, virusScanner={}, encryption={}, quota={}, deduplication={})",
                maxUploadSize == 0 ? "unlimited" : maxUploadSize,
                virusScanner != null ? virusScanner.getClass().getSimpleName() : "none",
                fileEncryptor.getClass().getSimpleName(),
                quotaChecker != null ? "enabled" : "none",
                deduplication);
        return FileUploadService.builder(checksumCalculator, metadataRepository, formatExtractor, storageResolver)
                .maxUploadSize(maxUploadSize)
                .virusScanner(virusScanner)
                .fileEncryptor(fileEncryptor)
                .quotaChecker(quotaChecker)
                .eventPublisher(eventPublisher)
                .deduplication(deduplication)
                .tempDirectory(tempDirectory(properties))
                .build();
    }

    /**
     * WebFlux upload adapter; registered when WebFlux is on the classpath.
     *
     * @param fileUploadService the blocking upload service to delegate to
     * @param properties file-kit configuration properties
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnClass(name = {
            "org.springframework.http.codec.multipart.FilePart",
            "reactor.core.publisher.Mono"
    })
    @ConditionalOnBean(FileUploadService.class)
    public ReactiveFileUploadService reactiveFileUploadService(FileUploadService fileUploadService,
                                                               FileKitProperties properties) {
        return new ReactiveFileUploadService(fileUploadService, properties.getMaxUploadSize(),
                tempDirectory(properties));
    }

    /**
     * Default {@link FileDownloadService}.
     *
     * @param metadataRepository the application's metadata repository
     * @param storageResolver finds the storage backend for a storage type
     * @param fileEncryptor at-rest encryption
     * @param eventPublisher publishes lifecycle events
     * @param checksumCalculator computes content checksums
     * @param properties file-kit configuration properties
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({FileMetadataRepository.class, FileStorageResolver.class})
    public FileDownloadService fileDownloadService(FileMetadataRepository metadataRepository,
                                                   FileStorageResolver storageResolver,
                                                   FileEncryptor fileEncryptor,
                                                   FileEventPublisher eventPublisher,
                                                   ChecksumCalculator checksumCalculator,
                                                   FileKitProperties properties) {
        log.info("Registering FileDownloadService (checksumVerify={}, maxPresignedExpiration={})",
                properties.isVerifyChecksumOnDownload(),
                properties.getMaxPresignedExpiration());
        FileDownloadService.Builder builder = FileDownloadService.builder(metadataRepository, storageResolver)
                .fileEncryptor(fileEncryptor)
                .eventPublisher(eventPublisher)
                .tempDirectory(tempDirectory(properties));
        if (properties.isVerifyChecksumOnDownload()) {
            builder.checksumCalculator(checksumCalculator);
        }
        if (properties.getMaxPresignedExpiration() != null) {
            builder.maxPresignedExpiration(properties.getMaxPresignedExpiration());
        }
        return builder.build();
    }

    /**
     * Default {@link ZipDownloadService}, reading files through the
     * {@link FileDownloadService} bean.
     *
     * @param downloadService opens each file's content
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({FileMetadataRepository.class, FileStorageResolver.class})
    public ZipDownloadService zipDownloadService(FileDownloadService downloadService) {
        log.debug("Registering ZipDownloadService");
        return new ZipDownloadService(downloadService);
    }

    /**
     * Default {@link FileDeleteService}.
     *
     * @param metadataRepository the application's metadata repository
     * @param storageResolver finds the storage backend for a storage type
     * @param eventPublisher publishes lifecycle events
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({FileMetadataRepository.class, FileStorageResolver.class})
    public FileDeleteService fileDeleteService(FileMetadataRepository metadataRepository,
                                               FileStorageResolver storageResolver,
                                               FileEventPublisher eventPublisher) {
        log.info("Registering FileDeleteService");
        return FileDeleteService.builder(metadataRepository, storageResolver)
                .eventPublisher(eventPublisher)
                .build();
    }

    /**
     * Default {@link OrphanScanner}. Scanning never deletes; schedule it and
     * decide about deletion in the application.
     *
     * @param metadataRepository the application's metadata repository
     * @param storageResolver resolves storage backends
     * @param properties file-kit properties ({@code orphan-grace-period})
     * @return the bean
     * @since 0.2.4
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({FileMetadataRepository.class, FileStorageResolver.class})
    public OrphanScanner orphanScanner(FileMetadataRepository metadataRepository,
                                       FileStorageResolver storageResolver,
                                       FileKitProperties properties) {
        return OrphanScanner.builder(metadataRepository, storageResolver)
                .gracePeriod(properties.getOrphanGracePeriod())
                .build();
    }

    /**
     * Default {@link FileRenameService}.
     *
     * @param metadataRepository the application's metadata repository
     * @param eventPublisher publishes lifecycle events
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(FileMetadataRepository.class)
    public FileRenameService fileRenameService(FileMetadataRepository metadataRepository,
                                               FileEventPublisher eventPublisher) {
        log.info("Registering FileRenameService");
        return FileRenameService.builder(metadataRepository)
                .eventPublisher(eventPublisher)
                .build();
    }

    /**
     * Default {@link SpringDownloadService}.
     *
     * @param metadataRepository the application's metadata repository
     * @param storageResolver finds the storage backend for a storage type
     * @param fileEncryptor at-rest encryption
     * @param properties file-kit configuration properties
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({FileMetadataRepository.class, FileStorageResolver.class})
    public SpringDownloadService springDownloadService(FileMetadataRepository metadataRepository,
                                                       FileStorageResolver storageResolver,
                                                       FileEncryptor fileEncryptor,
                                                       FileKitProperties properties) {
        log.info("Registering SpringDownloadService");
        return SpringDownloadService.builder(metadataRepository, storageResolver)
                .fileEncryptor(fileEncryptor)
                .tempDirectory(tempDirectory(properties))
                .build();
    }

    /**
     * Default {@link ImageMetadataExtractor}.
     *
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public ImageMetadataExtractor imageMetadataExtractor() {
        log.debug("Registering default ImageIOMetadataExtractor");
        return new ImageIOMetadataExtractor();
    }

    /**
     * Default {@link ImageResizer}.
     *
     * @param metadataExtractor reads image dimensions and format
     * @param properties file-kit configuration properties
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public ImageResizer imageResizer(ImageMetadataExtractor metadataExtractor, FileKitProperties properties) {
        log.debug("Registering default ImageIOResizer");
        return new ImageIOResizer(metadataExtractor, properties.getImageMaxPixels());
    }

    /**
     * Default {@link ImageWatermarker}.
     *
     * @param metadataExtractor reads image dimensions and format
     * @param properties file-kit configuration properties
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public ImageWatermarker imageWatermarker(ImageMetadataExtractor metadataExtractor, FileKitProperties properties) {
        log.debug("Registering default ImageIOWatermarker");
        return new ImageIOWatermarker(metadataExtractor, properties.getImageMaxPixels());
    }

    /**
     * Default {@link ImageRotator}.
     *
     * @param metadataExtractor reads image dimensions and format
     * @param properties file-kit configuration properties
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public ImageRotator imageRotator(ImageMetadataExtractor metadataExtractor, FileKitProperties properties) {
        log.debug("Registering default ImageIORotator");
        return new ImageIORotator(metadataExtractor, properties.getImageMaxPixels());
    }

    /**
     * Default {@link ImageCropper}.
     *
     * @param metadataExtractor reads image dimensions and format
     * @param properties file-kit configuration properties
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public ImageCropper imageCropper(ImageMetadataExtractor metadataExtractor, FileKitProperties properties) {
        log.debug("Registering default ImageIOCropper");
        return new ImageIOCropper(metadataExtractor, properties.getImageMaxPixels());
    }

    /**
     * Default {@link ThumbnailGenerator}.
     *
     * @param imageResizer resizes images
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public ThumbnailGenerator thumbnailGenerator(ImageResizer imageResizer) {
        log.debug("Registering default DefaultThumbnailGenerator");
        return new DefaultThumbnailGenerator(imageResizer);
    }

    /**
     * Default {@link ArchiveMetadataExtractor}.
     *
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public ArchiveMetadataExtractor archiveMetadataExtractor() {
        log.debug("Registering default ZipArchiveMetadataExtractor");
        return new ZipArchiveMetadataExtractor();
    }

    /**
     * Default {@link ExifStripper}.
     *
     * @param metadataExtractor reads image dimensions and format
     * @param properties file-kit configuration properties
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public ExifStripper exifStripper(ImageMetadataExtractor metadataExtractor, FileKitProperties properties) {
        log.debug("Registering default ImageIOExifStripper");
        return new ImageIOExifStripper(metadataExtractor, properties.getImageMaxPixels());
    }

    /**
     * Default {@link ImageFormatConverter}.
     *
     * @param properties file-kit configuration properties
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public ImageFormatConverter imageFormatConverter(FileKitProperties properties) {
        log.debug("Registering default ImageIOFormatConverter");
        return new ImageIOFormatConverter(properties.getImageMaxPixels());
    }

    /**
     * Default {@link ImagePlaceholderGenerator} (dominant color and BlurHash).
     *
     * @param properties file-kit configuration properties
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public ImagePlaceholderGenerator imagePlaceholderGenerator(FileKitProperties properties) {
        log.debug("Registering default ImageIOPlaceholderGenerator");
        return new ImageIOPlaceholderGenerator(properties.getImageMaxPixels());
    }

    /**
     * Default {@link FileTransferService}.
     *
     * @param metadataRepository the application's metadata repository
     * @param storageResolver finds the storage backend for a storage type
     * @param quotaCheckerProvider optional quota checker
     * @param eventPublisher publishes lifecycle events
     * @param properties file-kit configuration properties
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({FileMetadataRepository.class, FileStorageResolver.class})
    public FileTransferService fileTransferService(FileMetadataRepository metadataRepository,
                                                    FileStorageResolver storageResolver,
                                                    ObjectProvider<QuotaChecker> quotaCheckerProvider,
                                                    FileEventPublisher eventPublisher,
                                                    FileKitProperties properties) {
        QuotaChecker quotaChecker = quotaCheckerProvider.getIfAvailable();
        log.info("Registering FileTransferService (quota={})", quotaChecker != null ? "enabled" : "none");
        return FileTransferService.builder(metadataRepository, storageResolver)
                .quotaChecker(quotaChecker)
                .eventPublisher(eventPublisher)
                .tempDirectory(tempDirectory(properties))
                .build();
    }

    /** The configured temp directory, checked at startup rather than on the first upload. */
    private static @Nullable Path tempDirectory(FileKitProperties properties) {
        Path dir = properties.getTempDirectory();
        if (dir != null && (!Files.isDirectory(dir) || !Files.isWritable(dir))) {
            throw new IllegalStateException(
                    "file-kit.temp-directory must be an existing, writable directory: " + dir);
        }
        return dir;
    }

    @Configuration
    @ConditionalOnClass(name = "io.micrometer.core.instrument.MeterRegistry")
    static class MetricsConfiguration {

        /**
         * Default {@link FileKitMetrics}.
         *
         * @param meterRegistry the actuator meter registry
         * @param properties file-kit configuration properties
         * @return the bean
         */
        @Bean
        @ConditionalOnMissingBean
        @ConditionalOnBean(type = "io.micrometer.core.instrument.MeterRegistry")
        public FileKitMetrics fileKitMetrics(MeterRegistry meterRegistry,
                                             FileKitProperties properties) {
            log.info("Registering FileKitMetrics (Micrometer, includeBucket={})", properties.isMetricsIncludeBucket());
            return new FileKitMetrics(meterRegistry, properties.isMetricsIncludeBucket());
        }

    }

    @Configuration
    @ConditionalOnClass(name = "org.springframework.boot.health.contributor.HealthIndicator")
    static class StorageHealthConfiguration {

        /**
         * Default {@link FileKitStorageHealthIndicator}.
         *
         * @param storages the registered storage backends
         * @return the bean
         */
        @Bean
        @ConditionalOnMissingBean(FileKitStorageHealthIndicator.class)
        @ConditionalOnBean(FileStorage.class)
        public FileKitStorageHealthIndicator fileKitStorageHealthIndicator(List<FileStorage> storages) {
            return new FileKitStorageHealthIndicator(storages);
        }
    }

}
