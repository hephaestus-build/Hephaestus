package de.tum.cit.aet.hephaestus.workspace.spi;

import java.util.List;
import java.util.Optional;

public interface WorkspaceAdministratorLocks {
    /**
     * Holds active administrators and owners against demotion, departure and account deactivation until commit.
     * If the current set contains an account not held by this call, return empty so the caller can retry.
     */
    Optional<List<Long>> holdAdministratorAccountIds(long workspaceId);
}
