package de.tum.cit.aet.hephaestus.context.commands.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;

public interface SummaryCommentWriter {
    IntegrationKind kind();

    CopyUpdateReceipt updateSummary(CommentTarget target, SummaryReceipt existing, SummaryComment content);
}
