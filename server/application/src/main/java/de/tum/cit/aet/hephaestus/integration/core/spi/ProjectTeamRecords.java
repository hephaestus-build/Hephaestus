package de.tum.cit.aet.hephaestus.integration.core.spi;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * Which of a project team's decision records are the latest of their chains (ADR 0165). The module that owns teams
 * implements it, so a writer of team guidance does not depend on that module. The read locks nothing.
 */
public interface ProjectTeamRecords {

    /** The ids among {@code recordIds} of the team's decision records that nothing supersedes. */
    Set<UUID> latestDecisions(long workspaceId, UUID teamId, Collection<UUID> recordIds);
}
