package de.tum.cit.aet.hephaestus.platform.web;

import de.tum.cit.aet.hephaestus.platform.persistence.StorableText;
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
 * Text that the store keeps exactly as sent ({@link StorableText}). Text that is stored changed cannot be compared with
 * the text that was sent, so a retry of the same request would look like a different one.
 *
 * <p>This refuses only that. Invisible characters are for {@link OwnWords}, which builds on the same rule.
 */
@Documented
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = Storable.Validator.class)
public @interface Storable {

    String message() default "A character in your text cannot be stored. Remove it and try again.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<Storable, String> {

        @Override
        public boolean isValid(@Nullable String text, ConstraintValidatorContext context) {
            return text == null || StorableText.isStorable(text);
        }
    }
}
