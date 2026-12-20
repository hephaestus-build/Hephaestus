package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.time.LocalDate;

/** Dates of research releases that the restored workspace has no receipt for. */
public interface RecoveredResearchPeriods {
    void reserveThrough(long workspaceId, LocalDate releasedOn);

    boolean blocksExport(long workspaceId);
}
