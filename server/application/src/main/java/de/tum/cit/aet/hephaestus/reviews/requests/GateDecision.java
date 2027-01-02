package de.tum.cit.aet.hephaestus.reviews.requests;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowInUse;
import java.util.List;

public sealed interface GateDecision permits GateDecision.Run, GateDecision.Skip {
    record Run(List<WorkflowInUse> workflows) implements GateDecision {
        public Run {
            workflows = List.copyOf(workflows);
        }
    }

    /** @param refusal what a refused request reads */
    record Skip(ReviewRefusal refusal, ReviewRequestReason eventReason) implements GateDecision {}
}
