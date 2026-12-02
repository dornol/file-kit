package io.github.dornol.filekit.validator;

import jakarta.validation.ConstraintValidatorContext;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Shared validation logic used by both {@link AbstractFileValidator} and
 * Spring's {@code AbstractMultipartFileValidator}.
 *
 * <p>Executes each validation check via {@link FileValidationCallbacks} and
 * applies the appropriate constraint violation message on failure.
 * Validation messages use Jakarta Validation's standard message interpolation
 * with keys like {@code {file-kit.validation.unsupported-media-type}}.</p>
 *
 * <p>Validation order: empty &rarr; size &rarr; filename &rarr; media type + extension &rarr; image dimensions.
 * Lightweight checks run first to avoid unnecessary I/O for invalid files.</p>
 *
 * @param <T> the type of value being validated
 */
public class BaseFileValidationSupport<T> {

    private static final Logger log = LoggerFactory.getLogger(BaseFileValidationSupport.class);

    private final FileValidationCallbacks<T> callbacks;
    private Set<SafeMediaType> allowedMediaTypes = Collections.emptySet();
    private long maxSize;
    private int minWidth;
    private int maxWidth;
    private int minHeight;
    private int maxHeight;
    private final long defaultMaxSize;

    /**
     * Creates validation support with no default size limit.
     *
     * @param callbacks delegate that implements the actual validation checks
     */
    public BaseFileValidationSupport(FileValidationCallbacks<T> callbacks) {
        this(callbacks, 0);
    }

    /**
     * Creates validation support with a default size used when the annotation leaves maxSize at zero.
     *
     * @param callbacks      delegate that implements the actual validation checks
     * @param defaultMaxSize size limit in bytes used when the annotation's {@code maxSize} is 0 (0 = no limit)
     * @throws IllegalArgumentException if {@code defaultMaxSize} is negative
     */
    public BaseFileValidationSupport(FileValidationCallbacks<T> callbacks, long defaultMaxSize) {
        this.callbacks = callbacks;
        if (defaultMaxSize < 0) {
            throw new IllegalArgumentException("defaultMaxSize must not be negative");
        }
        this.defaultMaxSize = defaultMaxSize;
    }

    /**
     * Initializes allowed media types and max size from the constraint annotation attributes.
     *
     * @param mediaTypeClasses enum classes implementing {@link SafeMediaType}
     * @param maxSize          maximum file size in bytes (0 = no limit)
     */
    public void init(Class<? extends Enum<? extends SafeMediaType>>[] mediaTypeClasses, long maxSize) {
        init(mediaTypeClasses, maxSize, 0, 0, 0, 0);
    }

    /**
     * Initializes allowed media types, max size, and image dimension constraints.
     *
     * @param mediaTypeClasses enum classes implementing {@link SafeMediaType}
     * @param maxSize          maximum file size in bytes (0 = no limit)
     * @param minWidth         minimum image width in pixels (0 = no limit)
     * @param maxWidth         maximum image width in pixels (0 = no limit)
     * @param minHeight        minimum image height in pixels (0 = no limit)
     * @param maxHeight        maximum image height in pixels (0 = no limit)
     */
    public void init(Class<? extends Enum<? extends SafeMediaType>>[] mediaTypeClasses, long maxSize,
                     int minWidth, int maxWidth, int minHeight, int maxHeight) {
        Set<SafeMediaType> safeMediaTypes = new HashSet<>();

        for (Class<? extends Enum<? extends SafeMediaType>> enumClass : mediaTypeClasses) {
            Enum<?>[] constants = enumClass.getEnumConstants();

            if (constants == null) {
                continue;
            }

            for (Enum<?> constant : constants) {
                safeMediaTypes.add((SafeMediaType) constant);
            }
        }

        this.allowedMediaTypes = Collections.unmodifiableSet(safeMediaTypes);
        this.maxSize = maxSize > 0 ? maxSize : defaultMaxSize;

        if (minWidth < 0 || maxWidth < 0 || minHeight < 0 || maxHeight < 0) {
            throw new IllegalArgumentException(
                    "Image dimension constraints must not be negative: minWidth=" + minWidth
                            + ", maxWidth=" + maxWidth + ", minHeight=" + minHeight + ", maxHeight=" + maxHeight);
        }
        if (minWidth > 0 && maxWidth > 0 && minWidth > maxWidth) {
            throw new IllegalArgumentException(
                    "minWidth (" + minWidth + ") must not exceed maxWidth (" + maxWidth + ")");
        }
        if (minHeight > 0 && maxHeight > 0 && minHeight > maxHeight) {
            throw new IllegalArgumentException(
                    "minHeight (" + minHeight + ") must not exceed maxHeight (" + maxHeight + ")");
        }

        this.minWidth = minWidth;
        this.maxWidth = maxWidth;
        this.minHeight = minHeight;
        this.maxHeight = maxHeight;

        log.debug("Initialized file validation: allowedMediaTypes={}, maxSize={}, dimensions=[{}x{} ~ {}x{}]",
                safeMediaTypes, maxSize, minWidth, minHeight, maxWidth, maxHeight);
    }

    /**
     * Runs all validation checks against the given value.
     *
     * <p>Validation order: empty &rarr; size &rarr; filename &rarr; media type + extension &rarr; image dimensions.
     * Lightweight checks run first to avoid unnecessary I/O.</p>
     *
     * @param value   the value to validate
     * @param context the constraint validator context
     * @return {@code true} if the value passes all checks
     */
    public boolean isValid(@Nullable T value, ConstraintValidatorContext context) {
        if (value == null || callbacks.isValidationNotRequired(value)) {
            return true;
        }

        if (callbacks.isFileEmpty(value)) {
            log.debug("Validation failed: file is empty");
            applyConstraintViolation(context, ValidationMessageKeys.FILE_EMPTY);
            return false;
        }

        if (callbacks.isFileSizeExceeded(value)) {
            log.debug("Validation failed: file size exceeded (maxSize={})", maxSize);
            applyConstraintViolation(context, ValidationMessageKeys.FILE_TOO_LARGE);
            return false;
        }

        if (!callbacks.isValidFilename(value)) {
            log.debug("Validation failed: invalid filename");
            applyConstraintViolation(context, ValidationMessageKeys.INVALID_FILENAME);
            return false;
        }

        if (!allowedMediaTypes.isEmpty()) {
            String mediaTypeError = callbacks.validateMediaTypeAndExtension(value);
            if (mediaTypeError != null) {
                log.debug("Validation failed: {}", mediaTypeError);
                applyConstraintViolation(context, mediaTypeError);
                return false;
            }
        }

        if (hasDimensionConstraints()) {
            String dimensionError = callbacks.validateImageDimensions(value);
            if (dimensionError != null) {
                log.debug("Validation failed: {}", dimensionError);
                applyConstraintViolation(context, dimensionError);
                return false;
            }
        }

        return true;
    }

    /**
     * Returns the media types allowed by the annotation.
     *
     * @return the allowed types; empty means any type
     */
    public Set<SafeMediaType> getAllowedMediaTypes() {
        return allowedMediaTypes;
    }

    /**
     * Returns the effective size limit.
     *
     * @return the limit in bytes; 0 means none
     */
    public long getMaxSize() {
        return maxSize;
    }

    /**
     * Returns the minimum image width.
     *
     * @return pixels; 0 means none
     */
    public int getMinWidth() {
        return minWidth;
    }

    /**
     * Returns the maximum image width.
     *
     * @return pixels; 0 means none
     */
    public int getMaxWidth() {
        return maxWidth;
    }

    /**
     * Returns the minimum image height.
     *
     * @return pixels; 0 means none
     */
    public int getMinHeight() {
        return minHeight;
    }

    /**
     * Returns the maximum image height.
     *
     * @return pixels; 0 means none
     */
    public int getMaxHeight() {
        return maxHeight;
    }

    private boolean hasDimensionConstraints() {
        return minWidth > 0 || maxWidth > 0 || minHeight > 0 || maxHeight > 0;
    }

    private void applyConstraintViolation(ConstraintValidatorContext context, String messageKey) {
        context.disableDefaultConstraintViolation();
        context.buildConstraintViolationWithTemplate("{" + messageKey + "}").addConstraintViolation();
    }

}
