package io.github.dornol.filekit.spring.autoconfigure;

import io.github.dornol.filekit.event.FileEventPublisher;
import io.github.dornol.filekit.spi.FileEventListener;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.ClassUtils;

import java.util.Arrays;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies that {@link FileKitMetrics} is registered when the
 * {@link MeterRegistry} comes from Spring Boot's own metrics
 * auto-configuration (the real actuator setup), not only from a user bean.
 *
 * <p>{@link AutoConfigurations} sorts the classes exactly like a real
 * application, so this catches missing {@code @AutoConfiguration(after=...)}
 * ordering: without it {@code @ConditionalOnBean(MeterRegistry)} is evaluated
 * before the registry bean is defined.</p>
 */
class FileKitMetricsAutoConfigurationTest {

    /** Boot 4 ({@code spring-boot-micrometer-metrics}) and Boot 3 ({@code actuator-autoconfigure}). */
    private static final String[] METRICS_AUTO_CONFIGS = {
            "org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration",
            "org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration",
            "org.springframework.boot.micrometer.metrics.autoconfigure.export.simple.SimpleMetricsExportAutoConfiguration",
            "org.springframework.boot.actuate.autoconfigure.metrics.MetricsAutoConfiguration",
            "org.springframework.boot.actuate.autoconfigure.metrics.CompositeMeterRegistryAutoConfiguration",
            "org.springframework.boot.actuate.autoconfigure.metrics.export.simple.SimpleMetricsExportAutoConfiguration",
    };

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(autoConfigurations()));

    private static Class<?>[] autoConfigurations() {
        ClassLoader loader = FileKitMetricsAutoConfigurationTest.class.getClassLoader();
        Stream<Class<?>> metrics = Arrays.stream(METRICS_AUTO_CONFIGS)
                .filter(name -> ClassUtils.isPresent(name, loader))
                .map(name -> ClassUtils.resolveClassName(name, loader));
        // FileKit listed first on purpose: ordering must come from annotations.
        return Stream.concat(Stream.of(FileKitAutoConfiguration.class), metrics)
                .toArray(Class<?>[]::new);
    }

    @Test
    void metricsAutoConfigurationIsOnTestClasspath() {
        // Guard: the ordering tests below are meaningless without it.
        assertThat(autoConfigurations()).hasSizeGreaterThan(1);
    }

    @Test
    void fileKitMetrics_registered_whenRegistryComesFromBootAutoConfiguration() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(MeterRegistry.class);
            assertThat(context).hasSingleBean(FileKitMetrics.class);
        });
    }

    @Test
    void fileKitMetrics_isWiredIntoEventPublisher() {
        contextRunner.run(context -> {
            FileKitMetrics metrics = context.getBean(FileKitMetrics.class);
            assertThat(context.getBeanProvider(FileEventListener.class).orderedStream())
                    .contains(metrics);
            assertThat(context).hasSingleBean(FileEventPublisher.class);
        });
    }

    @Test
    void fileKitMetrics_honoursIncludeBucketProperty() {
        contextRunner
                .withPropertyValues("file-kit.metrics-include-bucket=true")
                .run(context -> assertThat(context).hasSingleBean(FileKitMetrics.class));
    }

    @Test
    void userDefinedFileKitMetrics_backsOff() {
        contextRunner
                .withUserConfiguration(CustomMetricsConfig.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(FileKitMetrics.class);
                    assertThat(context.getBean(FileKitMetrics.class))
                            .isSameAs(context.getBean("customFileKitMetrics"));
                });
    }

    @Test
    void noRegistry_noFileKitMetrics() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(FileKitAutoConfiguration.class))
                .run(context -> assertThat(context).doesNotHaveBean(FileKitMetrics.class));
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomMetricsConfig {
        @Bean
        FileKitMetrics customFileKitMetrics() {
            return new FileKitMetrics(new SimpleMeterRegistry());
        }
    }
}
