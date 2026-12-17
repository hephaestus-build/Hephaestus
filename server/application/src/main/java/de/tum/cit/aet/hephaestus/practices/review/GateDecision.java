package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.integration.core.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceQueries.ReviewWorkspace;
import java.util.List;
import org.jspecify.annotations.Nullable;

public sealed interface GateDecision permits GateDecision.Run, GateDecision.Skip {
    record Run(ReviewWorkspace workspace, List<Practice> matchedPractices, long rolloutRevision, ReviewOrigin origin)
            implements GateDecision {
        public Run {
            matchedPractices = List.copyOf(matchedPractices);
        }
    }

    /** @param trialRefusal why a trial cannot run, or null for a skip that is no trial refusal */
    record Skip(
            String reason,
            ReviewRequestReason eventReason,
            @Nullable TrialRefusal trialRefusal) implements GateDecision {
        public Skip(String reason, ReviewRequestReason eventReason) {
            this(reason, eventReason, null);
        }

        static Skip trial(TrialRefusal refusal) {
            return new Skip(refusal.label().text(), ReviewRequestReason.NO_ACTIVE_PRACTICE, refusal);
        }
    }
}
