package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * References to a project team's decision records (ADR 0165). The module that owns teams implements this port.
 * The reads lock nothing.
 */
public interface ProjectTeamRecords {

    /** The submitted version of each named decision record, including records that have a successor. */
    Map<UUID, UUID> decisionVersions(long workspaceId, UUID teamId, Collection<UUID> recordIds);
}
