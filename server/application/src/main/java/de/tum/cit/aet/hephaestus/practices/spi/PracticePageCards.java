package de.tum.cit.aet.hephaestus.practices.spi;

import de.tum.cit.aet.hephaestus.practices.feedback.PracticePageFeedbackBody;
import java.text.Normalizer;
import java.util.Collection;
import java.util.Locale;

/**
 * The rules of a card on a person's practice page, in one home for every producer that writes one (ADR 0160, amendment
 * of 2026-12-14, item 6). Each rule takes plain values, so a producer applies it to its own answer shape.
 */
public final class PracticePageCards {
    /** A card names a pattern: NOT_MET results of its practice on at least this many distinct pieces of work. */
    public static final int MIN_DISTINCT_ITEMS = 2;

    /** A quote shorter than this is too common to count as copied from the current work. */
    static final int MIN_COPIED_QUOTE = 12;

    private PracticePageCards() {}

    /** Whether NOT_MET results on {@code distinctItems} pieces of work make a pattern that a card may name. */
    public static boolean supportsPattern(long distinctItems) {
        return distinctItems >= MIN_DISTINCT_ITEMS;
    }

    /** Whether every practice that a card rests on is the card's own: a card addresses one practice. */
    public static boolean addressesOnePractice(String practiceSlug, Collection<String> basedOnPractices) {
        return basedOnPractices.stream().allMatch(practiceSlug::equals);
    }

    /** Whether the card's title, body and next step fit together in the one text that the page stores. */
    public static boolean fits(String title, String body, String nextStep) {
        return PracticePageFeedbackBody.render(title, body, nextStep).length() <= PracticePageFeedbackBody.MAX_LENGTH;
    }

    /**
     * Whether a card's body copies a quote that the current work's citations hold. A card describes a pattern across
     * items, so it never repeats one item's words. Case, quotation marks and runs of whitespace do not count.
     */
    public static boolean copiesCurrentQuote(String body, Collection<String> currentQuotes) {
        String normalizedBody = normalized(body);
        return currentQuotes.stream()
                .map(PracticePageCards::normalized)
                .anyMatch(quote -> quote.length() >= MIN_COPIED_QUOTE && normalizedBody.contains(quote));
    }

    static String normalized(String value) {
        return trimmed(Normalizer.normalize(value, Normalizer.Form.NFKC)
                        .replaceAll("[“”„‟]", "\"")
                        .replaceAll("[‘’‚‛]", "'")
                        .replaceAll("(?U)\\s+", " "))
                .toLowerCase(Locale.ROOT);
    }

    /** After whitespace runs become one space, a byte order mark is the only other edge character to drop. */
    private static String trimmed(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && edge(text.charAt(start))) start++;
        while (end > start && edge(text.charAt(end - 1))) end--;
        return text.substring(start, end);
    }

    private static boolean edge(char c) {
        return c == ' ' || c == '\uFEFF';
    }
}
