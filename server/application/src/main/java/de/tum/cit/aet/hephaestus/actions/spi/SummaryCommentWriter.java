package de.tum.cit.aet.hephaestus.actions.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;

public interface SummaryCommentWriter {
    IntegrationKind kind();

    CopyUpdateReceipt updateSummary(CommentTarget target, SummaryReceipt existing, SummaryComment content);
}
