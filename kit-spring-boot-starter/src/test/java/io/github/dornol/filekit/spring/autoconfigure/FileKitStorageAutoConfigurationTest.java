package io.github.dornol.filekit.spring.autoconfigure;

import io.github.dornol.filekit.delete.FileDeleteService;
import io.github.dornol.filekit.domain.FileFormat;
import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.domain.FileSource;
import io.github.dornol.filekit.download.FileDownloadService;
import io.github.dornol.filekit.download.ZipDownloadService;
import io.github.dornol.filekit.event.FileEventPublisher;
import io.github.dornol.filekit.quota.QuotaChecker;
import io.github.dornol.filekit.scan.ScanResult;
import io.github.dornol.filekit.scan.VirusScanner;
import io.github.dornol.filekit.spi.ChecksumCalculator;
import io.github.dornol.filekit.spi.FileEventListener;
import io.github.dornol.filekit.spi.FileFormatExtractor;
import io.github.dornol.filekit.spi.FileMetadataRepository;
import io.github.dornol.filekit.spi.QuotaPolicy;
import io.github.dornol.filekit.spi.QuotaUsageProvider;
import io.github.dornol.filekit.spring.download.SpringDownloadService;
import io.github.dornol.filekit.storage.FileStorage;
import io.github.dornol.filekit.storage.FileStorageResolver;
import io.github.dornol.filekit.storage.FileUploadCommand;
import io.github.dornol.filekit.orphan.OrphanScanner;
import io.github.dornol.filekit.transfer.FileTransferService;
import io.github.dornol.filekit.upload.FileUploadService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.ClassUtils;

import java.time.Duration;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class FileKitStorageAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FileKitAutoConfiguration.class));

    enum TestStorageType { LOCAL }

    // Referenced by name: FileKitStorageHealthIndicator implements the Boot 4-only
    // health API and cannot be loaded when these tests run on Spring Boot 3.
    private static final String HEALTH_INDICATOR_BEAN = "fileKitStorageHealthIndicator";
    private static final boolean BOOT4_HEALTH_PRESENT = ClassUtils.isPresent(
            "org.springframework.boot.health.contributor.HealthIndicator",
            FileKitStorageAutoConfigurationTest.class.getClassLoader());

    @Test
    void storageBeans_notRegistered_whenNoPortBeans() {
        contextRunner.run(context -> {
            assertThat(context).doesNotHaveBean(FileStorageResolver.class);
            assertThat(context).doesNotHaveBean(FileUploadService.class);
            assertThat(context).doesNotHaveBean(FileDownloadService.class);
            assertThat(context).doesNotHaveBean(ZipDownloadService.class);
            assertThat(context).doesNotHaveBean(FileDeleteService.class);
            assertThat(context).doesNotHaveBean(SpringDownloadService.class);
            assertThat(context).doesNotHaveBean(HEALTH_INDICATOR_BEAN);
        });
    }

    @Test
    void storageBeans_notRegistered_whenNoFileStorageBean() {
        contextRunner
                .withUserConfiguration(AllPortsConfig.class)
                .run(context -> {
                    assertThat(context).doesNotHaveBean(FileStorageResolver.class);
                    assertThat(context).doesNotHaveBean(FileUploadService.class);
                    assertThat(context).doesNotHaveBean(FileDownloadService.class);
                    assertThat(context).doesNotHaveBean(FileDeleteService.class);
                    assertThat(context).doesNotHaveBean(SpringDownloadService.class);
                });
    }

    @Test
    void allStorageBeans_registered_whenPortsAndStoragePresent() {
        contextRunner
                .withUserConfiguration(AllPortsConfig.class, FileStorageConfig.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(FileStorageResolver.class);
                    assertThat(context).hasSingleBean(FileUploadService.class);
                    assertThat(context).hasSingleBean(FileDownloadService.class);
                    assertThat(context).hasSingleBean(FileDeleteService.class);
                    assertThat(context).hasSingleBean(SpringDownloadService.class);
                    if (BOOT4_HEALTH_PRESENT) {
                        assertThat(context).hasBean(HEALTH_INDICATOR_BEAN);
                    } else {
                        // Boot 3: the Boot 4 health API is absent, so the indicator must be skipped
                        assertThat(context).doesNotHaveBean(HEALTH_INDICATOR_BEAN);
                    }
                });
    }

    @Test
    void downloadBeans_registered_withOnlyRepositoryAndStorage() {
        contextRunner
                .withUserConfiguration(RepositoryOnlyConfig.class, FileStorageConfig.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(FileStorageResolver.class);
                    assertThat(context).hasSingleBean(FileDownloadService.class);
                    assertThat(context).hasSingleBean(ZipDownloadService.class);
                    assertThat(context).hasSingleBean(FileDeleteService.class);
                    assertThat(context).hasSingleBean(SpringDownloadService.class);
                    assertThat(context).doesNotHaveBean(FileUploadService.class);
                });
    }

    @Test
    void uploadService_registeredWithoutVirusScanner() {
        contextRunner
                .withUserConfiguration(AllPortsConfig.class, FileStorageConfig.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(FileUploadService.class);
                    assertThat(context).doesNotHaveBean(VirusScanner.class);
                });
    }

    @Test
    void uploadService_registeredWithVirusScanner() {
        contextRunner
                .withUserConfiguration(AllPortsConfig.class, FileStorageConfig.class, VirusScannerConfig.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(FileUploadService.class);
                    assertThat(context).hasSingleBean(VirusScanner.class);
                });
    }

    @Test
    void transferService_registered_whenPortsAndStoragePresent() {
        contextRunner
                .withUserConfiguration(AllPortsConfig.class, FileStorageConfig.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(FileTransferService.class);
                });
    }

    @Test
    void transferService_notRegistered_whenNoPortBeans() {
        contextRunner.run(context -> {
            assertThat(context).doesNotHaveBean(FileTransferService.class);
        });
    }

    @Test
    void transferService_notRegistered_whenOnlyRepositoryPresent() {
        contextRunner
                .withUserConfiguration(RepositoryOnlyConfig.class)
                .run(context -> {
                    assertThat(context).doesNotHaveBean(FileTransferService.class);
                });
    }

    @Test
    void transferService_registered_withRepositoryAndStorage() {
        contextRunner
                .withUserConfiguration(RepositoryOnlyConfig.class, FileStorageConfig.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(FileTransferService.class);
                });
    }

    @Test
    void orphanScanner_registered_withRepositoryAndStorage_defaultGracePeriod() {
        contextRunner
                .withUserConfiguration(RepositoryOnlyConfig.class, FileStorageConfig.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(OrphanScanner.class);
                    assertThat(context.getBean(OrphanScanner.class).gracePeriod())
                            .isEqualTo(OrphanScanner.DEFAULT_GRACE_PERIOD);
                });
    }

    @Test
    void orphanScanner_usesConfiguredGracePeriod() {
        contextRunner
                .withUserConfiguration(RepositoryOnlyConfig.class, FileStorageConfig.class)
                .withPropertyValues("file-kit.orphan-grace-period=3h")
                .run(context -> assertThat(context.getBean(OrphanScanner.class).gracePeriod())
                        .isEqualTo(Duration.ofHours(3)));
    }

    @Test
    void orphanScanner_negativeGracePeriod_failsStartup() {
        contextRunner
                .withUserConfiguration(RepositoryOnlyConfig.class, FileStorageConfig.class)
                .withPropertyValues("file-kit.orphan-grace-period=-1h")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void orphanScanner_notRegistered_withoutStorage() {
        contextRunner
                .withUserConfiguration(RepositoryOnlyConfig.class)
                .run(context -> assertThat(context).doesNotHaveBean(OrphanScanner.class));
    }

    // ── QuotaChecker bean conditions ────────────────────────────────

    @Test
    void quotaChecker_notRegistered_whenNoPolicyOrProvider() {
        contextRunner.run(context -> {
            assertThat(context).doesNotHaveBean(QuotaChecker.class);
        });
    }

    @Test
    void quotaChecker_notRegistered_whenOnlyPolicyPresent() {
        contextRunner
                .withUserConfiguration(QuotaPolicyOnlyConfig.class)
                .run(context -> {
                    assertThat(context).doesNotHaveBean(QuotaChecker.class);
                });
    }

    @Test
    void quotaChecker_registered_whenPolicyAndProviderPresent() {
        contextRunner
                .withUserConfiguration(QuotaConfig.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(QuotaChecker.class);
                });
    }

    // ── FileEventPublisher bean ─────────────────────────────────────

    @Test
    void eventPublisher_alwaysRegistered() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(FileEventPublisher.class);
        });
    }

    @Test
    void eventPublisher_registeredWithZeroListeners() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(FileEventPublisher.class);
            assertThat(context).doesNotHaveBean(FileEventListener.class);
        });
    }

    @Test
    void eventPublisher_registeredWithListeners() {
        contextRunner
                .withUserConfiguration(EventListenerConfig.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(FileEventPublisher.class);
                    assertThat(context).hasSingleBean(FileEventListener.class);
                });
    }

    // ── Service beans include quota and event ───────────────────────

    @Test
    void serviceBeans_createdWithQuotaAndEvent() {
        contextRunner
                .withUserConfiguration(AllPortsConfig.class, FileStorageConfig.class,
                        QuotaConfig.class, EventListenerConfig.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(FileUploadService.class);
                    assertThat(context).hasSingleBean(FileDownloadService.class);
                    assertThat(context).hasSingleBean(FileDeleteService.class);
                    assertThat(context).hasSingleBean(FileTransferService.class);
                    assertThat(context).hasSingleBean(QuotaChecker.class);
                    assertThat(context).hasSingleBean(FileEventPublisher.class);
                });
    }

    // ── Deduplication property ──────────────────────────────────────

    private static final FileMetadata EXISTING = new FileMetadata("existing-key", "other-user.bin", 4, "checksum",
            new FileFormat("application/octet-stream", "bin", "application"),
            new FileLocation("bucket", "existing-key", TestStorageType.LOCAL));

    private static FileSource source(String name) {
        byte[] bytes = {1, 2, 3, 4};
        return new FileSource() {
            @Override public String getOriginalFilename() { return name; }
            @Override public InputStream getInputStream() { return new ByteArrayInputStream(bytes); }
            @Override public long getSize() { return bytes.length; }
            @Override public boolean isEmpty() { return false; }
        };
    }

    @Test
    void deduplication_disabledByDefault_uploadStoresNewFileEvenIfChecksumExists() {
        contextRunner
                .withUserConfiguration(ExistingChecksumPortsConfig.class, FileStorageConfig.class)
                .run(context -> {
                    assertThat(context.getBean(FileKitProperties.class).isDeduplicationEnabled()).isFalse();

                    FileMetadata result = context.getBean(FileUploadService.class)
                            .upload(source("mine.bin"), TestStorageType.LOCAL, "bucket");

                    assertThat(result.key()).isNotEqualTo("existing-key");
                    assertThat(result.name()).isEqualTo("mine.bin");
                });
    }

    @Test
    void deduplication_enabledByProperty_returnsExistingMetadata() {
        contextRunner
                .withUserConfiguration(ExistingChecksumPortsConfig.class, FileStorageConfig.class)
                .withPropertyValues("file-kit.deduplication-enabled=true")
                .run(context -> {
                    FileMetadata result = context.getBean(FileUploadService.class)
                            .upload(source("mine.bin"), TestStorageType.LOCAL, "bucket");

                    assertThat(result).isEqualTo(EXISTING);
                });
    }

    @Test
    void deduplication_explicitFalse_storesNewFile() {
        contextRunner
                .withUserConfiguration(ExistingChecksumPortsConfig.class, FileStorageConfig.class)
                .withPropertyValues("file-kit.deduplication-enabled=false")
                .run(context -> assertThat(context.getBean(FileUploadService.class)
                        .upload(source("mine.bin"), TestStorageType.LOCAL, "bucket").key())
                        .isNotEqualTo("existing-key"));
    }

    // ── temp-directory property ─────────────────────────────────────

    @Test
    void tempDirectory_usedByUploadServiceForBuffering(@TempDir Path dir) {
        contextRunner
                .withUserConfiguration(AllPortsConfig.class, FileStorageConfig.class)
                .withPropertyValues("file-kit.temp-directory=" + dir)
                .run(context -> {
                    assertThat(context.getBean(FileKitProperties.class).getTempDirectory()).isEqualTo(dir);
                    AtomicLong filesDuringUpload = new AtomicLong(-1);
                    byte[] bytes = {1, 2, 3, 4};
                    FileSource observing = new FileSource() {
                        @Override public String getOriginalFilename() { return "a.bin"; }
                        @Override public InputStream getInputStream() {
                            return new ByteArrayInputStream(bytes) {
                                @Override public synchronized int read(byte[] b, int off, int len) {
                                    filesDuringUpload.compareAndSet(-1, countFiles(dir));
                                    return super.read(b, off, len);
                                }
                            };
                        }
                        @Override public long getSize() { return bytes.length; }
                        @Override public boolean isEmpty() { return false; }
                    };

                    context.getBean(FileUploadService.class).upload(observing, TestStorageType.LOCAL, "bucket");

                    assertThat(filesDuringUpload.get()).isEqualTo(1); // the buffer lived in dir
                    assertThat(countFiles(dir)).isZero();             // and was removed
                });
    }

    @Test
    void tempDirectory_missing_failsStartup(@TempDir Path dir) {
        contextRunner
                .withUserConfiguration(AllPortsConfig.class, FileStorageConfig.class)
                .withPropertyValues("file-kit.temp-directory=" + dir.resolve("does-not-exist"))
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("file-kit.temp-directory"));
    }

    @Test
    void tempDirectory_unset_defaultsToNull() {
        contextRunner
                .withUserConfiguration(AllPortsConfig.class, FileStorageConfig.class)
                .run(context -> assertThat(context.getBean(FileKitProperties.class).getTempDirectory()).isNull());
    }

    private static long countFiles(Path dir) {
        try (Stream<Path> files = Files.list(dir)) {
            return files.count();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ── Test configurations ─────────────────────────────────────────

    /** Every checksum lookup finds {@link #EXISTING}. */
    @Configuration
    static class ExistingChecksumPortsConfig {
        @Bean ChecksumCalculator checksumCalculator() { return bytes -> "checksum"; }
        @Bean FileMetadataRepository fileMetadataRepository() {
            return new FileMetadataRepository() {
                @Override public FileMetadata findByChecksum(String checksum) { return EXISTING; }
                @Override public FileMetadata findByKey(String key) { return null; }
                @Override public FileMetadata save(FileMetadata metadata) { return metadata; }
                @Override public void deleteByKey(String key) {}
            };
        }
        @Bean FileFormatExtractor fileFormatExtractor() {
            return is -> new FileFormat("application/octet-stream", "bin", "application");
        }
    }

    @Configuration
    static class AllPortsConfig {
        @Bean ChecksumCalculator checksumCalculator() { return bytes -> "checksum"; }
        @Bean FileMetadataRepository fileMetadataRepository() {
            return new FileMetadataRepository() {
                @Override public FileMetadata findByChecksum(String checksum) { return null; }
                @Override public FileMetadata findByKey(String key) { return null; }
                @Override public FileMetadata save(FileMetadata metadata) { return metadata; }
                @Override public void deleteByKey(String key) {}
            };
        }
        @Bean FileFormatExtractor fileFormatExtractor() {
            return is -> new FileFormat("application/octet-stream", "bin", "application");
        }
    }

    @Configuration
    static class RepositoryOnlyConfig {
        @Bean FileMetadataRepository fileMetadataRepository() {
            return new FileMetadataRepository() {
                @Override public FileMetadata findByChecksum(String checksum) { return null; }
                @Override public FileMetadata findByKey(String key) { return null; }
                @Override public FileMetadata save(FileMetadata metadata) { return metadata; }
                @Override public void deleteByKey(String key) {}
            };
        }
    }

    @Configuration
    static class VirusScannerConfig {
        @Bean VirusScanner virusScanner() {
            return bytes -> ScanResult.clean();
        }
    }

    @Configuration
    static class FileStorageConfig {
        @Bean FileStorage testFileStorage() {
            return new FileStorage() {
                @Override public Enum<?> getStorageType() { return TestStorageType.LOCAL; }
                @Override public FileLocation upload(FileUploadCommand command) {
                    return new FileLocation("bucket", command.key(), TestStorageType.LOCAL);
                }
                @Override public void delete(FileMetadata metadata) {}
                @Override public InputStream load(FileMetadata metadata) {
                    return InputStream.nullInputStream();
                }
                @Override public String resolveUri(FileMetadata metadata) { return ""; }
            };
        }
    }

    @Configuration
    static class QuotaPolicyOnlyConfig {
        @Bean QuotaPolicy quotaPolicy() {
            return (storageType, bucket) -> 1000L;
        }
    }

    @Configuration
    static class QuotaConfig {
        @Bean QuotaPolicy quotaPolicy() {
            return (storageType, bucket) -> 1000L;
        }
        @Bean QuotaUsageProvider quotaUsageProvider() {
            return (storageType, bucket) -> 0L;
        }
    }

    @Configuration
    static class EventListenerConfig {
        @Bean FileEventListener testListener() {
            return new FileEventListener() {};
        }
    }

}
