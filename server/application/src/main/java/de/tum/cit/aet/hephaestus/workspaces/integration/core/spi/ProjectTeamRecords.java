package de.tum.cit.aet.hephaestus.workspaces.integration.core.spi;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * References to a project team's decision records (ADR 0165). The module that owns teams implements this port.
 * The reads lock nothing.
 */
public interface ProjectTeamRecords {

    /** The ids among {@code recordIds} of the team's decision records that nothing supersedes. */
    Set<UUID> latestDecisions(long workspaceId, UUID teamId, Collection<UUID> recordIds);

    /** The submitted version of each named decision record, including records that have a successor. */
    Map<UUID, UUID> decisionVersions(long workspaceId, UUID teamId, Collection<UUID> recordIds);
}
