package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/** Dates of research releases that the restored workspace has no receipt for. */
public interface RecoveredResearchPeriods {
    /** Half-open UTC dates. A journal entry without dates has no lower bound. */
    void reserve(long workspaceId, @Nullable LocalDate first, LocalDate until);

    boolean overlaps(long workspaceId, LocalDate first, LocalDate until);
}
