package de.tum.cit.aet.hephaestus.delivery.integration.core.spi;

import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;

public interface SummaryWriter {
    IntegrationKind kind();

    CopyUpdateReceipt updateSummary(FeedbackTarget target, SummaryHandle existing, SummaryContent content);
}
