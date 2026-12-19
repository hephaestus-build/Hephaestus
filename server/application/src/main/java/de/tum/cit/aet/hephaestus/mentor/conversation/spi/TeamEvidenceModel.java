package de.tum.cit.aet.hephaestus.mentor.conversation.spi;

/**
 * Whether a person's turn would run on the model that may read their team's evidence. Team work uses only the
 * course-approved model: the workspace's conversation model without a person. The module that routes models
 * implements it.
 */
public interface TeamEvidenceModel {

    /** Whether a turn of the account, admitted now, would run on that model. */
    boolean admitsNow(long workspaceId, long accountId);
}
