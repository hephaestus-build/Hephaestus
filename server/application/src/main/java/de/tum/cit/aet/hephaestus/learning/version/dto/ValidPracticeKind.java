package de.tum.cit.aet.hephaestus.learning.version.dto;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.constraints.NotNull;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.jspecify.annotations.Nullable;

@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = ValidPracticeKind.Validator.class)
@NotNull
public @interface ValidPracticeKind {
    String message() default "Use a valid practice item kind.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    final class Validator implements ConstraintValidator<ValidPracticeKind, String> {
        private final ItemDescriptorRegistry items;

        public Validator(ItemDescriptorRegistry items) {
            this.items = items;
        }

        @Override
        public boolean isValid(@Nullable String value, ConstraintValidatorContext context) {
            if (value == null) return true;
            PracticeKind kind;
            try {
                kind = new PracticeKind(value);
            } catch (IllegalArgumentException malformed) {
                return false;
            }
            return !items.reviewable(kind.value()).isEmpty();
        }
    }
}
