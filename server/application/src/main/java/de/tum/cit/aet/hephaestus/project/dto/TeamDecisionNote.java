package de.tum.cit.aet.hephaestus.project.dto;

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
 * A team decision's note, stored as sent: it holds a character that a reader sees, and no null character, which
 * PostgreSQL refuses in text. The published pattern cannot say this for every Unicode space, so the server checks it
 * here.
 */
@Documented
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = TeamDecisionNote.Validator.class)
public @interface TeamDecisionNote {

    String message() default "Write a note with a visible character and no null character, or leave it out.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<TeamDecisionNote, String> {

        @Override
        public boolean isValid(@Nullable String note, ConstraintValidatorContext context) {
            // A missing note is the member's choice.
            if (note == null) return true;
            return note.indexOf('\0') < 0
                    && note.codePoints().anyMatch(codePoint -> !Character.isWhitespace(codePoint)
                            && !Character.isSpaceChar(codePoint));
        }
    }
}
