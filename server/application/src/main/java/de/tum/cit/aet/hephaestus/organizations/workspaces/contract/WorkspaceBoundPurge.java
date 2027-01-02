package de.tum.cit.aet.hephaestus.organizations.workspaces.contract;

/**
 * Deletes rows that row security shows only to their workspace, in the transaction of a workspace purge.
 *
 * <p>Not a {@link WorkspacePurgeContributor}: the erasure of an account runs those too, in a transaction that is bound
 * to the person, which refuses a workspace. A personal space never reaches this contract. The purge calls it after
 * every contributor and the memberships, because an implementation binds the workspace for the rest of the transaction.
 */
public interface WorkspaceBoundPurge {
    void deleteBoundRows(long workspaceId);
}
