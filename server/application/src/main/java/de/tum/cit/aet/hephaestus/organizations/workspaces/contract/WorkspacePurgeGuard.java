package de.tum.cit.aet.hephaestus.organizations.workspaces.contract;

import java.util.Optional;

/**
 * Gives the reason to show the owner if erasure must wait, or an empty result if this module is ready.
 * Workspaces refuses erasure with the first reason and rolls back the transaction. A guard that gives a reason
 * may start work after the transaction ends, even after a rollback.
 */
public interface WorkspacePurgeGuard {
    Optional<String> reasonToWait(long workspaceId);
}
