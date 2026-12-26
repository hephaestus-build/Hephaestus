package de.tum.cit.aet.hephaestus.work.contract;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Which submitted versions belong to a team's work. The answer grants no access. */
public interface SubmittedTeamItems {
    /**
     * Maps version ids to the id of the indexed item ({@code item.id}). The team item has a separate id.
     * Includes ended versions and removed items. Omits versions of another team or workspace.
     * The writer must refuse a version absent from the answer. The caller holds the submitted version
     * while it writes. This read takes no lock and makes no query for an empty request.
     */
    Map<UUID, Long> ofTeam(long workspaceId, UUID teamId, Set<UUID> versionIds);
}
