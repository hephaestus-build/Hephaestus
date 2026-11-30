package de.tum.cit.aet.hephaestus.core.privacy.spi;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** The feedback that an active erasure froze, and the answers that showed it, for the reads that export their words. */
public interface PersonFeedbackSuppression {
    /**
     * The feedback among {@code feedbackIds} that an erasure froze for deletion, from its admission until it completes,
     * also while it stopped (#5622). The erasure deletes a feedback's basis before the feedback, so a read through the
     * basis to {@link PersonProcessingSuppression#suppressedResults} cannot find a feedback between those steps.
     */
    Set<UUID> suppressedFeedback(Collection<UUID> feedbackIds);

    /**
     * The answers among {@code entryIds} that showed feedback which an active erasure froze. The erasure redacts them in
     * a later step; until then they repeat that feedback's words. Answers that only read such an answer are not in the
     * frozen selection (#5668).
     */
    Set<UUID> suppressedFeedbackAnswers(Collection<UUID> entryIds);
}
