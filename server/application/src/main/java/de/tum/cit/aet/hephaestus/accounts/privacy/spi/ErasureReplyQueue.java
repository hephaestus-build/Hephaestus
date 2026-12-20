package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.UUID;

/** Queues the delete of one Slack reply that a person's erasure froze. The delete reports to {@link ErasureReplyRecord}. */
@FunctionalInterface
public interface ErasureReplyQueue {
    /**
     * Enqueues the delete in the caller's transaction, again when an earlier one is gone, for example after a workspace
     * purge deleted it. A reply that still has its delete gets no second one.
     */
    void enqueue(UUID request, UUID reply, long workspaceId);
}
