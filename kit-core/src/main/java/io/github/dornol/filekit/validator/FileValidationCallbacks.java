package io.github.dornol.filekit.validator;

import org.jspecify.annotations.Nullable;

/**
 * Callback interface that defines individual file validation checks.
 *
 * <p>Implemented by concrete validators (e.g. {@link FileSourceValidator})
 * and invoked by {@link BaseFileValidationSupport} during the validation flow.</p>
 *
 * @param <T> the type of value being validated
 */
public interface FileValidationCallbacks<T> {

    /**
     * Returns {@code true} if validation should be skipped (e.g. empty array).
     *
     * @param value the value to validate
     * @return {@code true} to skip validation
     */
    boolean isValidationNotRequired(T value);

    /**
     * Returns {@code true} if the file is empty (zero bytes).
     *
     * @param value the value to validate
     * @return {@code true} if empty
     */
    boolean isFileEmpty(T value);

    /**
     * Returns {@code true} if the file exceeds the configured max size.
     *
     * @param value the value to validate
     * @return {@code true} if too large
     */
    boolean isFileSizeExceeded(T value);

    /**
     * Returns {@code true} if the filename is safe (no path traversal, reasonable length).
     *
     * @param value the value to validate
     * @return {@code true} if the filename is acceptable
     */
    boolean isValidFilename(T value);

    /**
     * Validates both media type and extension in a single pass,
     * detecting the MIME type only once.
     *
     * @param value the value to validate
     * @return {@code null} if valid, or the message key for the failed check
     */
    @Nullable String validateMediaTypeAndExtension(T value);

    /**
     * Validates image dimensions (width/height) against configured constraints.
     * Only called when at least one dimension constraint is set.
     *
     * @param value the value to validate
     * @return {@code null} if valid, or the message key for the failed check
     */
    default @Nullable String validateImageDimensions(T value) {
        return null;
    }

}
