package de.tum.cit.aet.hephaestus.agentruns.practices.spi;

/** The fence around what a workspace's conversation turns may read. Mentor implements this port. */
public interface ConversationContextShare {
    /**
     * Shares the workspace's context fence until the caller's transaction ends, without waiting; {@code false} while an
     * erasure of what its turns read holds it.
     */
    boolean tryShare(long workspaceId);
}
