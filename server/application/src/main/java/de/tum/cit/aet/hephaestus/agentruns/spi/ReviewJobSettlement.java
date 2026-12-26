package de.tum.cit.aet.hephaestus.agentruns.spi;

import java.util.UUID;

/** Settles a job before its removal, outside the transaction that removes it. */
public interface ReviewJobSettlement {
    void settleBeforeRemoval(long workspaceId, UUID reviewId, UUID jobId);
}
