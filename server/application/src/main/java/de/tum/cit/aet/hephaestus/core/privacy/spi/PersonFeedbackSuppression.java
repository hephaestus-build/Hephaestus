package de.tum.cit.aet.hephaestus.core.privacy.spi;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** The feedback that an active erasure froze, for the reads that show a feedback's words to someone else. */
public interface PersonFeedbackSuppression {
    /**
     * The feedback among {@code feedbackIds} that an erasure froze for deletion, from its admission until it completes,
     * also while it stopped (#5622). The erasure deletes a feedback's basis before the feedback, so a read through the
     * basis to {@link PersonProcessingSuppression#suppressedResults} cannot find a feedback between those steps.
     */
    Set<UUID> suppressedFeedback(Collection<UUID> feedbackIds);
}
