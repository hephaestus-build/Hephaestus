package de.tum.cit.aet.hephaestus.mentor.agent.job;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.agent.job.HandoffExpiry;
import java.time.Instant;
import org.springframework.stereotype.Component;

/** Review retention's handoff expiry, over the work place's handoff rows. */
@Component
@ConditionalOnServerRole
class WorkPlaceHandoffExpiry implements HandoffExpiry {
    private final WorkPlaceHandoffRepository handoffs;

    WorkPlaceHandoffExpiry(WorkPlaceHandoffRepository handoffs) {
        this.handoffs = handoffs;
    }

    @Override
    public int deleteExpired(Instant now, int batchSize) {
        return handoffs.deleteExpired(now, batchSize);
    }
}
