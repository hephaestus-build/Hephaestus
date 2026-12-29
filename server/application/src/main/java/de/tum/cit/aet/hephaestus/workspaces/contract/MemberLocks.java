package de.tum.cit.aet.hephaestus.workspaces.contract;

public interface MemberLocks {
    /**
     * The caller must hold the workspace row in its transaction. Each workspace role change locks that row first.
     * Returns false for an inactive account. Otherwise, holds the account row until the transaction ends and
     * returns true for a workspace admin or owner. An instance admin also qualifies in a team workspace.
     */
    boolean holdAdmin(long workspaceId, long accountId);
}
