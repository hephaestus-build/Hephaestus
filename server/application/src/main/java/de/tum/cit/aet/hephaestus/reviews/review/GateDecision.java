package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import java.util.List;
import org.jspecify.annotations.Nullable;

public sealed interface GateDecision permits GateDecision.Run, GateDecision.Skip {
    record Run(
            ReviewWorkspace workspace, List<PracticeFacts> matchedPractices, long rolloutRevision, ReviewOrigin origin)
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
