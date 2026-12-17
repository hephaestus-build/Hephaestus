package de.tum.cit.aet.hephaestus.core.web;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.jspecify.annotations.Nullable;

/**
 * Text that holds no unpaired surrogate. JSON can carry one, as the escape of half of an emoji, and the database
 * driver stores it as a question mark. Text that is stored changed cannot be compared with the text that was sent, so a
 * retry of the same request would look like a different one.
 *
 * <p>This refuses only that. Invisible characters and a null character are for {@link OwnWords}, which builds on this
 * rule.
 */
@Documented
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = WellFormedText.Validator.class)
public @interface WellFormedText {

    String message() default "Remove the broken character from your text. It cannot be stored.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<WellFormedText, String> {

        @Override
        public boolean isValid(@Nullable String text, ConstraintValidatorContext context) {
            return text == null || text.codePoints().noneMatch(Validator::loneSurrogate);
        }

        /** A surrogate that is not half of a pair: Java reads a pair as one supplementary code point. */
        static boolean loneSurrogate(int codePoint) {
            return Character.getType(codePoint) == Character.SURROGATE;
        }
    }
}
