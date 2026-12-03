package io.github.dornol.filekit.example.infra;

import io.github.dornol.filekit.orphan.OrphanScanner;
import io.github.dornol.filekit.storage.FileStorage;
import io.github.dornol.filekit.storage.FileStorageException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.List;

/**
 * Deletes orphans (stored objects without metadata) found by file-kit's
 * {@link OrphanScanner} in the configured buckets of every registered storage.
 *
 * <p>Opt-in ({@code app.orphan-cleanup.enabled=true}). Objects younger than
 * {@code file-kit.orphan-grace-period} (default 24h) are never touched. With
 * several application instances, run this on one only (or add a lock such as
 * ShedLock).</p>
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "app.orphan-cleanup", name = "enabled", havingValue = "true")
public class OrphanCleanupService {

    private static final Logger log = LoggerFactory.getLogger(OrphanCleanupService.class);

    private final OrphanScanner scanner;
    private final List<FileStorage> storages;
    private final List<String> buckets;

    public OrphanCleanupService(OrphanScanner scanner, List<FileStorage> storages,
                                @Value("${app.orphan-cleanup.buckets:uploads}") List<String> buckets) {
        this.scanner = scanner;
        this.storages = List.copyOf(storages);
        this.buckets = List.copyOf(buckets);
    }

    /** Runs the cleanup on the configured fixed delay. */
    @Scheduled(fixedDelayString = "${app.orphan-cleanup.fixed-delay-ms:3600000}")
    public void scheduledCleanup() {
        CleanupResult result = cleanup();
        if (result.deleted() > 0 || result.failed() > 0) {
            log.info("Orphan cleanup: {}", result);
        }
    }

    /**
     * Scans every configured bucket of every storage once and deletes the
     * orphans found. A storage that cannot list objects is skipped; a failure
     * in one bucket does not stop the others.
     *
     * @return counts of scanned objects, deleted orphans and failures
     */
    public CleanupResult cleanup() {
        long scanned = 0;
        long deleted = 0;
        long failed = 0;
        for (FileStorage storage : storages) {
            for (String bucket : buckets) {
                long[] counts = new long[2];
                try {
                    scanned += scanner.scan(storage.getStorageType(), bucket, orphan -> {
                        try {
                            if (scanner.deleteIfOrphan(orphan)) {
                                counts[0]++;
                            }
                        } catch (FileStorageException e) {
                            counts[1]++;
                            log.warn("Orphan delete failed: {}", orphan.location(), e);
                        }
                    }).scanned();
                } catch (UnsupportedOperationException e) {
                    log.debug("Storage {} cannot list objects; skipped", storage.getStorageType());
                } catch (RuntimeException e) {
                    counts[1]++;
                    log.warn("Orphan scan failed: storageType={}, bucket={}", storage.getStorageType(), bucket, e);
                }
                deleted += counts[0];
                failed += counts[1];
            }
        }
        return new CleanupResult(scanned, deleted, failed);
    }

    /** Result of one cleanup pass. */
    public record CleanupResult(long scanned, long deleted, long failed) {
    }
}
