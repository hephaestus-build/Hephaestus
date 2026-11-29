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
 * A team project's name: 1 to 100 characters, counted as code points like the column, with something visible among
 * them and without control characters or line breaks. PostgreSQL stores no U+0000.
 */
@Documented
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = TeamProjectName.Validator.class)
public @interface TeamProjectName {

    int MAX_CHARACTERS = 100;

    String message() default "Enter a name of up to 100 characters, without line breaks or control characters.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<TeamProjectName, String> {

        /** Removes the spaces around the name, also the ones that {@link String#strip} keeps, such as U+00A0. */
        static String trim(String name) {
            int start = 0;
            int end = name.length();
            while (start < end && isSpace(name.codePointAt(start))) {
                start += Character.charCount(name.codePointAt(start));
            }
            while (end > start && isSpace(name.codePointBefore(end))) {
                end -= Character.charCount(name.codePointBefore(end));
            }
            return name.substring(start, end);
        }

        private static boolean isSpace(int codePoint) {
            return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint);
        }

        @Override
        public boolean isValid(@Nullable String name, ConstraintValidatorContext context) {
            if (name == null) return true; // @NotNull reports it
            return name.codePointCount(0, name.length()) <= MAX_CHARACTERS
                    && name.codePoints().noneMatch(Validator::isRefused)
                    && name.codePoints().anyMatch(Validator::isVisible);
        }

        private static boolean isRefused(int codePoint) {
            return switch (Character.getType(codePoint)) {
                case Character.CONTROL,
                        Character.SURROGATE,
                        Character.LINE_SEPARATOR,
                        Character.PARAGRAPH_SEPARATOR -> true;
                default -> false;
            };
        }

        private static boolean isVisible(int codePoint) {
            return !isSpace(codePoint)
                    && Character.getType(codePoint) != Character.FORMAT
                    && Character.isDefined(codePoint);
        }
    }
}
