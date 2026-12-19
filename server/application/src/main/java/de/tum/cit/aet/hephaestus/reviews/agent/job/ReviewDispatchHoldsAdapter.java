package de.tum.cit.aet.hephaestus.reviews.agent.job;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewDispatchHolds;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewHoldReason;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** The pool admission's rule, applied to one workspace's due reviews at call time. */
@Component
@ConditionalOnAgentRuntime
class ReviewDispatchHoldsAdapter implements ReviewDispatchHolds {
    private final ReviewPoolAdmission admission;

    ReviewDispatchHoldsAdapter(ReviewPoolAdmission admission) {
        this.admission = admission;
    }

    @Override
    public Map<ReviewHoldReason, Long> heldByReason(long workspaceId) {
        return admission.heldByReason(workspaceId);
    }

    @Override
    public Optional<Duration> oldestStartingHold(long workspaceId) {
        return admission.oldestStartingHold(workspaceId);
    }
}
