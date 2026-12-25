package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.delivery.spi.WorkDeliveryTarget;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.contract.Evidence;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Delivery is below Work and cannot ask it, so the Mentor answers from {@link Evidence}. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkDeliveryTargetAdapter implements WorkDeliveryTarget {
    private final Evidence evidence;

    @Override
    public boolean isReachable(long workspaceId, long itemId) {
        return evidence.work(workspaceId, itemId).isPresent();
    }
}
