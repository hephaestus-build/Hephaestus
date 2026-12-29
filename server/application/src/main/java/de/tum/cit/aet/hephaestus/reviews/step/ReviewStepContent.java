package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.Nullable;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;

/** What the database can store of a step. A {@code jsonb} value has no NUL, no half of a character pair and no infinity. */
final class ReviewStepContent {
    private static final char REPLACEMENT = '\uFFFD';

    private ReviewStepContent() {}

    /** The parser bounds how deep a value is nested, so this ends. */
    static boolean isStorable(JsonNode value) {
        if (value.isString()) return isStorable(value.asString());
        if (value.isFloatingPointNumber()) return Double.isFinite(value.doubleValue());
        if (value.isArray()) return value.valueStream().allMatch(ReviewStepContent::isStorable);
        return value.properties().stream()
                .allMatch(field -> isStorable(field.getKey()) && isStorable(field.getValue()));
    }

    static boolean isStorable(String text) {
        return text.indexOf('\0') < 0 && text.codePoints().noneMatch(ReviewStepContent::isHalf);
    }

    /** One line that staff may read: a program can put a key that it found, or text of any form, into its error. */
    static @Nullable String error(@Nullable String text) {
        if (!StringUtils.hasText(text)) return null;
        String masked =
                CredentialForm.withoutValues(text).replaceAll("\\s+", " ").strip();
        var kept = new StringBuilder();
        masked.codePoints()
                .limit(ReviewStepLimits.ERROR)
                .forEach(each -> kept.appendCodePoint(each == 0 || isHalf(each) ? REPLACEMENT : each));
        return kept.toString();
    }

    static int bytes(@Nullable String text) {
        return text == null ? 0 : text.getBytes(StandardCharsets.UTF_8).length;
    }

    private static boolean isHalf(int codePoint) {
        return codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE;
    }
}
