package de.tum.cit.aet.hephaestus.delivery.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.CapabilityImplementation;

public interface SummaryCommentWriter extends CapabilityImplementation {
    @Override
    default Capability capability() {
        return Capability.FEEDBACK_DELIVERY;
    }

    CopyUpdateReceipt updateSummary(CommentTarget target, SummaryReceipt existing, SummaryComment content);
}
