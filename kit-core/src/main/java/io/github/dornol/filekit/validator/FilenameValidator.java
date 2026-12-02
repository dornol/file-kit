package io.github.dornol.filekit.validator;

import org.jspecify.annotations.Nullable;

/**
 * Shared filename validation logic used by both annotation-based validators
 * and the upload service.
 */
public final class FilenameValidator {

    /** Maximum allowed filename length. */
    public static final int MAX_FILENAME_LENGTH = 200;

    private FilenameValidator() {
    }

    /**
     * Returns {@code true} if the filename is safe (not null, not blank,
     * within length limit, no path separators, not made only of dots and
     * spaces, no control characters).
     *
     * @param filename the filename to validate
     * @return {@code true} if safe
     */
    public static boolean isSafe(@Nullable String filename) {
        if (filename == null || filename.isBlank()) {
            return false;
        }
        if (filename.length() > MAX_FILENAME_LENGTH) {
            return false;
        }
        return !containsTraversalCharacters(filename)
                && filename.chars().noneMatch(Character::isISOControl);
    }

    /**
     * Returns {@code true} if the filename could address another directory:
     * it contains a path separator ({@code /} or {@code \}), or it consists only
     * of dots and spaces ({@code .}, {@code ..}, {@code ...}, {@code ".. "}).
     * The latter also covers Windows, which strips trailing dots and spaces
     * from path components.
     *
     * <p>Consecutive dots inside a name (e.g. {@code report..final.pdf},
     * {@code wait....png}) are allowed since 0.2.4: without a separator they
     * cannot form a traversal sequence, and such names are common.</p>
     *
     * @param filename the filename to check (must not be null)
     * @return {@code true} if dangerous characters are present
     */
    public static boolean containsTraversalCharacters(String filename) {
        return filename.indexOf('/') >= 0
                || filename.indexOf('\\') >= 0
                || (!filename.isEmpty() && filename.chars().allMatch(c -> c == '.' || c == ' '));
    }
}
