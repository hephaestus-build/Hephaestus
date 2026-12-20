package de.tum.cit.aet.hephaestus.platform.web;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.Character.UnicodeScript;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.EnumSet;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * A name that people read in a list, such as the name of a workspace or a team. It refuses the characters that let
 * two different names look the same: hidden formatting, such as direction overrides, isolates and zero-width
 * characters, control characters, line breaks, and letters that render as blank space. It also needs at least one
 * visible character. A zero-width joiner between two emoji stays, because it joins them into one picture, as in
 * 👩‍🔧. A zero-width joiner or non-joiner between two letters of one script stays where it changes how the letters
 * join, as in Persian, Arabic and the Indic scripts. Each name keeps its own length rule.
 */
@Documented
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = ReadableName.Validator.class)
public @interface ReadableName {

    String message() default
            "Enter a name with a visible character, without line breaks, control characters or hidden formatting.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    final class Validator implements ConstraintValidator<ReadableName, String> {

        /**
         * Letters and marks that render as blank space: the Hangul fillers, the braille blank, the combining grapheme
         * joiner and the Khmer inherent vowels.
         */
        private static final Set<Integer> BLANK =
                Set.of(0x034F, 0x115F, 0x1160, 0x17B4, 0x17B5, 0x2800, 0x3164, 0xFFA0);

        private static final int ZERO_WIDTH_NON_JOINER = 0x200C;
        private static final int ZERO_WIDTH_JOINER = 0x200D;
        private static final int EMOJI_PRESENTATION = 0xFE0F;

        /**
         * Scripts in which a joiner or non-joiner between letters changes their shape: the joining scripts and the
         * Indic scripts. In every other script it renders as nothing, so "Cu" U+200C "ps" would look like "Cups".
         */
        private static final Set<UnicodeScript> JOINER_SHOWS = EnumSet.of(
                UnicodeScript.ARABIC,
                UnicodeScript.SYRIAC,
                UnicodeScript.NKO,
                UnicodeScript.MONGOLIAN,
                UnicodeScript.ADLAM,
                UnicodeScript.DEVANAGARI,
                UnicodeScript.BENGALI,
                UnicodeScript.GURMUKHI,
                UnicodeScript.GUJARATI,
                UnicodeScript.ORIYA,
                UnicodeScript.TAMIL,
                UnicodeScript.TELUGU,
                UnicodeScript.KANNADA,
                UnicodeScript.MALAYALAM,
                UnicodeScript.SINHALA);

        /**
         * Whether a reader cannot see the character but a renderer acts on it: a format character (Unicode category
         * Cf, which holds the direction controls and the zero-width characters), a control character, or half of a
         * surrogate pair without its other half.
         */
        public static boolean isHidden(int codePoint) {
            return switch (Character.getType(codePoint)) {
                case Character.FORMAT, Character.CONTROL, Character.SURROGATE -> true;
                default -> false;
            };
        }

        /** Removes the spaces around the name, also the ones that {@link String#strip} keeps, such as U+00A0. */
        public static String trim(String name) {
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

        public static boolean isReadable(String name) {
            int[] codePoints = name.codePoints().toArray();
            boolean visible = false;
            for (int i = 0; i < codePoints.length; i++) {
                int codePoint = codePoints[i];
                if (codePoint == ZERO_WIDTH_JOINER && joinsEmoji(codePoints, i)) continue;
                if (joinsLetters(codePoints, i)) continue;
                if (isHidden(codePoint) || isLineBreak(codePoint) || BLANK.contains(codePoint)) return false;
                visible |= !isSpace(codePoint) && Character.isDefined(codePoint);
            }
            return visible;
        }

        @Override
        public boolean isValid(@Nullable String name, ConstraintValidatorContext context) {
            return name == null || isReadable(name); // @NotNull reports null
        }

        private static boolean isSpace(int codePoint) {
            return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint);
        }

        private static boolean isLineBreak(int codePoint) {
            int type = Character.getType(codePoint);
            return type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR;
        }

        /** An emoji, with its skin tone or emoji presentation, before the joiner, and an emoji after it. */
        private static boolean joinsEmoji(int[] codePoints, int joiner) {
            if (joiner + 1 >= codePoints.length || !Character.isExtendedPictographic(codePoints[joiner + 1])) {
                return false;
            }
            int before = joiner - 1;
            if (before >= 0
                    && (codePoints[before] == EMOJI_PRESENTATION || Character.isEmojiModifier(codePoints[before]))) {
                before--;
            }
            return before >= 0 && Character.isExtendedPictographic(codePoints[before]);
        }

        /**
         * A joiner or non-joiner with a letter before and after it, of one script in which a joiner shows. A combining
         * mark counts as a letter of its script, because an Indic joiner follows the virama, as in "क्" U+200D "ष".
         */
        private static boolean joinsLetters(int[] codePoints, int joiner) {
            if (codePoints[joiner] != ZERO_WIDTH_NON_JOINER && codePoints[joiner] != ZERO_WIDTH_JOINER) return false;
            if (joiner == 0 || joiner + 1 >= codePoints.length) return false;
            int before = codePoints[joiner - 1];
            int after = codePoints[joiner + 1];
            if (!isLetterOrMark(before) || !isLetterOrMark(after)) return false;
            UnicodeScript script = UnicodeScript.of(before);
            return script == UnicodeScript.of(after) && JOINER_SHOWS.contains(script);
        }

        private static boolean isLetterOrMark(int codePoint) {
            int type = Character.getType(codePoint);
            return Character.isLetter(codePoint)
                    || type == Character.NON_SPACING_MARK
                    || type == Character.COMBINING_SPACING_MARK;
        }
    }
}
