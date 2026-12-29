package de.tum.cit.aet.hephaestus.mentor.feedback.text;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import java.util.Collection;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Main's feedback text policy for the texts of one review, for the composition evaluation. The case's cited quotes
 * supply links, as in preparation.
 */
public final class FeedbackTextCheck {
    private FeedbackTextCheck() {}

    /**
     * The refusal that preparation raises for the first text, by field, that breaks the policy; null when none does.
     */
    public static @Nullable FeedbackTextRefusedException refusal(
            Map<String, String> textsByField, Collection<String> quotes) {
        var refusal = FeedbackTextPolicy.suppliedBy(quotes).refusal(textsByField);
        return refusal == null ? null : new FeedbackTextRefusedException(FeedbackDestination.ON_WORK, refusal);
    }
}
