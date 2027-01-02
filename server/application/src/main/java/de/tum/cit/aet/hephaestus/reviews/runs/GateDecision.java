package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import java.util.List;
import org.jspecify.annotations.Nullable;

public sealed interface GateDecision permits GateDecision.Run, GateDecision.Skip {
    record Run(ReviewWorkspace workspace, List<PracticeFacts> matchedPractices, ReviewOrigin origin)
            implements GateDecision {
        public Run {
            matchedPractices = List.copyOf(matchedPractices);
        }
    }

    /**
     * @param refusal what a refused request reads
     * @param trialRefusal why a trial cannot run, or null for a skip that is no trial refusal; a trial reads it instead
     */
    record Skip(
            ReviewRefusal refusal,
            ReviewRequestReason eventReason,
            @Nullable TrialRefusal trialRefusal) implements GateDecision {
        public Skip(ReviewRefusal refusal, ReviewRequestReason eventReason) {
            this(refusal, eventReason, null);
        }

        static Skip trial(TrialRefusal refusal) {
            return new Skip(ReviewRefusal.NO_PRACTICE, ReviewRequestReason.NO_ACTIVE_PRACTICE, refusal);
        }
    }
}
