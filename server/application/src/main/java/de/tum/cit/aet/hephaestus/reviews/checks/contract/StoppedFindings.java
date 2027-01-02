package de.tum.cit.aet.hephaestus.reviews.checks.contract;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** Which Findings an admin no longer wants people to be told about. */
public interface StoppedFindings {
    /**
     * Of these versions, those whose Workflow an admin turned off after their Review was asked for. What waits of them
     * stays unsent, also when the Workflow is on again since. The caller has bound the workspace.
     */
    Set<UUID> among(long workspaceId, Collection<UUID> versionIds);
}
