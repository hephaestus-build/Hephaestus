package de.tum.cit.aet.hephaestus.delivery.spi;

import de.tum.cit.aet.hephaestus.connections.provider.Capability;
import de.tum.cit.aet.hephaestus.connections.provider.CapabilityImplementation;

public interface SummaryWriter extends CapabilityImplementation {
    @Override
    default Capability capability() {
        return Capability.FEEDBACK_DELIVERY;
    }

    CopyUpdateReceipt updateSummary(FeedbackTarget target, SummaryHandle existing, SummaryContent content);
}
