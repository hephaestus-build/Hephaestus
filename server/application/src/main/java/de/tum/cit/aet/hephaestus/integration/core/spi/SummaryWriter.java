package de.tum.cit.aet.hephaestus.integration.core.spi;

public interface SummaryWriter {
    IntegrationKind kind();

    CopyUpdateReceipt updateSummary(FeedbackTarget target, SummaryHandle existing, SummaryContent content);
}
