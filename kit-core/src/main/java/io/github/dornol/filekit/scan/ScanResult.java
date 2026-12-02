package io.github.dornol.filekit.scan;

import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * Result of a virus scan operation.
 *
 * @param status  the scan outcome
 * @param message optional detail message (e.g. virus name for INFECTED, error detail for ERROR)
 */
public record ScanResult(Status status, @Nullable String message) {

    /**
     * Validates the components.
     *
     * @param status  the scan outcome
     * @param message optional detail message (e.g. virus name for INFECTED, error detail for ERROR)
     * @throws NullPointerException if {@code status} is null
     */
    public ScanResult {
        Objects.requireNonNull(status, "status");
    }

    /** Outcome of a scan. */
    public enum Status {
        /** No threat found. */
        CLEAN,
        /** A threat was found; the message names it. */
        INFECTED,
        /** The scan could not complete; the file must not be treated as clean. */
        ERROR
    }

    /**
     * Returns a CLEAN result with no message.
     *
     * @return a clean result
     */
    public static ScanResult clean() {
        return new ScanResult(Status.CLEAN, null);
    }

    /**
     * Returns an INFECTED result with the given detail message.
     *
     * @param message detail, typically the threat name
     * @return an infected result
     */
    public static ScanResult infected(String message) {
        return new ScanResult(Status.INFECTED, message);
    }

    /**
     * Returns an ERROR result with the given detail message.
     *
     * @param message what went wrong
     * @return an error result
     */
    public static ScanResult error(String message) {
        return new ScanResult(Status.ERROR, message);
    }
}
