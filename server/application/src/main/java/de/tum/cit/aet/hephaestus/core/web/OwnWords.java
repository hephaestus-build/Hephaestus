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
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/**
 * A person's own words, stored as sent: they hold a character that a reader sees, and nothing that storage refuses or
 * changes. PostgreSQL refuses a null character in text, and the driver turns a lone surrogate into a question mark.
 *
 * <p>The field also publishes the pattern {@code [\\s\\S]*\\S[\\s\\S]*} with the same message. On the server that pattern
 * sees only ASCII spaces, so this checks the other spaces and the invisible characters, and the answer names each
 * problem once. The length and whether the words may be missing are the field's own rules.
 */
@Documented
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = OwnWords.Validator.class)
public @interface OwnWords {

    String message();

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<OwnWords, String> {

        // The characters that the published pattern counts as space when Java reads it. JavaScript counts every
        // Unicode space, so only the server needs this check.
        private static final String PATTERN_SPACES = " \t\n\u000B\f\r";

        // The Braille blank and the Hangul fillers.
        private static final String BLANK_FILLERS = "\u2800\u115F\u1160\u3164\uFFA0";

        @Override
        public boolean isValid(@Nullable String words, ConstraintValidatorContext context) {
            // Missing words are for the field's own rule, and words of these spaces only are the pattern's to refuse.
            if (words == null || words.chars().allMatch(c -> PATTERN_SPACES.indexOf(c) >= 0)) return true;
            return words.codePoints().noneMatch(Validator::unstorable)
                    && words.codePoints().anyMatch(Validator::visible);
        }

        private static boolean variationSelector(int codePoint) {
            return (codePoint >= 0xFE00 && codePoint <= 0xFE0F) || (codePoint >= 0xE0100 && codePoint <= 0xE01EF);
        }

        private static boolean unstorable(int codePoint) {
            return codePoint == 0 || Character.getType(codePoint) == Character.SURROGATE;
        }

        // A space, a control character or a format character, such as a zero-width space, shows nothing alone. So do a
        // variation selector and the blank fillers, which Unicode counts as letters or symbols.
        private static boolean visible(int codePoint) {
            if (Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)) return false;
            if (BLANK_FILLERS.indexOf(codePoint) >= 0 || variationSelector(codePoint)) return false;
            int type = Character.getType(codePoint);
            return type != Character.CONTROL && type != Character.FORMAT && type != Character.SURROGATE;
        }
    }

    /** Reads the words only from a JSON string: Jackson would otherwise store {@code true} or {@code 123} as text. */
    class Text extends ValueDeserializer<String> {

        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.currentToken() != JsonToken.VALUE_STRING)
                return context.reportInputMismatch(String.class, "The text is a JSON string.");
            return parser.getString();
        }
    }
}
