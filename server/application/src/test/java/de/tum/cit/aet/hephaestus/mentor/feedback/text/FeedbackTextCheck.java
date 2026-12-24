package de.tum.cit.aet.hephaestus.mentor.feedback.text;

import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Main's feedback text policy for the texts of one review, for the composition evaluation. The case's cited quotes
 * supply links, and its quotes and the observations of each text supply numbers, as in preparation.
 */
public final class FeedbackTextCheck {
    private FeedbackTextCheck() {}

    /**
     * The refusal that preparation raises for the first text, by field, that breaks the policy; null when none does.
     * {@code verified} holds the counts that the server computed from the review's own rows.
     */
    public static @Nullable FeedbackTextRefusedException refusal(
            Map<String, FeedbackTextPolicy.ComposedText> textsByField,
            Collection<String> quotes,
            Set<String> verified) {
        var refusal = FeedbackTextPolicy.suppliedBy(quotes).refusal(textsByField, verified);
        return refusal == null
                ? null
                : new FeedbackTextRefusedException(
                        FeedbackDestination.ON_WORK, refusal.rule().name(), refusal.field(), refusal.kind());
    }
}
