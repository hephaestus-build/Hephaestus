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
 * changes. PostgreSQL refuses a null character in text, and a lone surrogate is the {@link WellFormedText} rule.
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

        // Unicode's Default_Ignorable_Code_Point set, as first and last code point of each range. A renderer shows
        // nothing for these, such as the variation selectors, the Hangul fillers and the combining grapheme joiner.
        // The JDK reads no such property, so this table comes from DerivedCoreProperties.txt of Unicode 16.0, the JDK's
        // Unicode version. The browser reads the same set as \p{Default_Ignorable_Code_Point}.
        private static final int[] DEFAULT_IGNORABLE = {
            0x00AD, 0x00AD, 0x034F, 0x034F, 0x061C, 0x061C, 0x115F, 0x1160, 0x17B4, 0x17B5, 0x180B, 0x180F,
            0x200B, 0x200F, 0x202A, 0x202E, 0x2060, 0x206F, 0x3164, 0x3164, 0xFE00, 0xFE0F, 0xFEFF, 0xFEFF,
            0xFFA0, 0xFFA0, 0xFFF0, 0xFFF8, 0x1BCA0, 0x1BCA3, 0x1D173, 0x1D17A, 0xE0000, 0xE0FFF
        };

        // The Braille blank shows nothing, but Unicode counts it as a symbol and not as ignorable.
        private static final int BRAILLE_BLANK = 0x2800;

        @Override
        public boolean isValid(@Nullable String words, ConstraintValidatorContext context) {
            // Missing words are for the field's own rule, and words of these spaces only are the pattern's to refuse.
            if (words == null || words.chars().allMatch(c -> PATTERN_SPACES.indexOf(c) >= 0)) return true;
            return words.codePoints().noneMatch(Validator::unstorable)
                    && words.codePoints().anyMatch(Validator::visible);
        }

        private static boolean defaultIgnorable(int codePoint) {
            for (int i = 0; i < DEFAULT_IGNORABLE.length; i += 2) {
                if (codePoint >= DEFAULT_IGNORABLE[i] && codePoint <= DEFAULT_IGNORABLE[i + 1]) return true;
            }
            return false;
        }

        private static boolean unstorable(int codePoint) {
            return codePoint == 0 || WellFormedText.Validator.loneSurrogate(codePoint);
        }

        // A space, a control character, a format character, a default-ignorable code point or the Braille blank shows
        // nothing alone. A lone surrogate is already refused as unstorable.
        private static boolean visible(int codePoint) {
            if (Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)) return false;
            if (codePoint == BRAILLE_BLANK || defaultIgnorable(codePoint)) return false;
            int type = Character.getType(codePoint);
            return type != Character.CONTROL && type != Character.FORMAT;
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
