package io.github.dornol.filekit.orphan;

/**
 * Counts from one {@link OrphanScanner#scan OrphanScanner scan} of a bucket.
 *
 * @param scanned    objects listed in the bucket
 * @param referenced objects that file metadata refers to
 * @param recent     objects skipped because they are younger than the grace period
 * @param orphans    objects reported as orphans
 * @since 0.2.4
 */
public record OrphanScanSummary(long scanned, long referenced, long recent, long orphans) {
}
