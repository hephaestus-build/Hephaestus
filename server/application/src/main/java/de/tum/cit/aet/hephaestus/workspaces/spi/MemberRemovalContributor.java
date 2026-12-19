package de.tum.cit.aet.hephaestus.workspaces.spi;

/**
 * A module that records an admin's removal of a member from the workspace, in the removal's transaction. A member's
 * own leave and a provider departure do not call it.
 */
public interface MemberRemovalContributor {
    /**
     * The admin removed the account from the workspace, or confirmed a removal that ended the membership before. The
     * caller holds the workspace row locked for update until its transaction ends.
     */
    void removedByAdmin(long workspaceId, long accountId);
}
