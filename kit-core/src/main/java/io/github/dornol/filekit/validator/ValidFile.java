package io.github.dornol.filekit.validator;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/**
 * Jakarta Validation constraint annotation for validating uploaded files.
 *
 * <p>This is the framework-agnostic annotation for use with {@code FileSource}.
 * For Spring's {@code MultipartFile}, use
 * {@code ValidMultipartFile} from the Spring module instead.</p>
 *
 * <p>Supported validation checks:</p>
 * <ul>
 *   <li>Media type detection against allowed types</li>
 *   <li>File emptiness</li>
 *   <li>Maximum file size</li>
 *   <li>Filename safety (path traversal, length)</li>
 *   <li>Extension-to-content consistency</li>
 *   <li>Image dimensions (width/height min/max)</li>
 * </ul>
 */
@Target({TYPE, METHOD, FIELD, PARAMETER})
@Retention(RUNTIME)
@Constraint(validatedBy = {FileSourceValidator.class, FileSourceArrayValidator.class, FileSourceCollectionValidator.class})
@Documented
public @interface ValidFile {
    /**
     * Fallback message; each failed check reports its own message key instead.
     *
     * @return the message template
     */
    String message() default "Invalid file";

    /**
     * Maximum allowed file size in bytes. {@code 0} means no limit.
     *
     * @return the limit in bytes
     */
    long maxSize() default 0L;

    /**
     * Minimum required image width in pixels. {@code 0} means no limit.
     * Only applied to image files; non-image files fail validation if any dimension constraint is set.
     *
     * @return pixels
     */
    int minWidth() default 0;

    /**
     * Maximum allowed image width in pixels. {@code 0} means no limit.
     *
     * @return pixels
     */
    int maxWidth() default 0;

    /**
     * Minimum required image height in pixels. {@code 0} means no limit.
     *
     * @return pixels
     */
    int minHeight() default 0;

    /**
     * Maximum allowed image height in pixels. {@code 0} means no limit.
     *
     * @return pixels
     */
    int maxHeight() default 0;

    /**
     * Enum classes implementing {@link SafeMediaType} that define the allowed media types.
     *
     * @return the enum classes; empty allows any type
     */
    Class<? extends Enum<? extends SafeMediaType>>[] value() default {};

    /**
     * Validation groups, as in Jakarta Validation.
     *
     * @return the groups
     */
    Class<?>[] groups() default {};

    /**
     * Payload, as in Jakarta Validation.
     *
     * @return the payload types
     */
    Class<? extends Payload>[] payload() default {};
}
