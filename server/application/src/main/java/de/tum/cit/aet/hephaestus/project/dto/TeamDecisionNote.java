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
 * PostgreSQL refuses in text. On the server the published pattern sees only ASCII spaces, so this checks the other
 * Unicode spaces and the null character, with the pattern's message, and the answer names each problem once.
 */
@Documented
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = TeamDecisionNote.Validator.class)
public @interface TeamDecisionNote {

    String message() default "Write a note, or leave it out.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<TeamDecisionNote, String> {

        // The characters that the published pattern counts as space when Java reads it. JavaScript counts every
        // Unicode space, so only the server needs this check.
        private static final String PATTERN_SPACES = " \t\n\u000B\f\r";

        @Override
        public boolean isValid(@Nullable String note, ConstraintValidatorContext context) {
            // A missing note is the member's choice, and a note of these spaces only is the pattern's to refuse.
            if (note == null || note.chars().allMatch(c -> PATTERN_SPACES.indexOf(c) >= 0)) return true;
            return note.indexOf('\0') < 0
                    && note.codePoints()
                            .anyMatch(codePoint ->
                                    !Character.isWhitespace(codePoint) && !Character.isSpaceChar(codePoint));
        }
    }
}
