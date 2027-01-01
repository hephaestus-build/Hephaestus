package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Days of research releases that the workspace has no receipt for. All dates are half-open UTC dates. */
public interface RecoveredResearchPeriods {
    /** @param first null when the period has no lower bound */
    record Period(long workspaceId, @Nullable LocalDate first, LocalDate until) {}

    /** The reserved periods of every workspace, ordered by workspace and day. */
    List<Period> all();

    /** A journal entry without dates has no lower bound. */
    void reserve(long workspaceId, @Nullable LocalDate first, LocalDate until);

    /** @return false, with nothing changed, when a day of the period is not reserved */
    boolean release(long workspaceId, @Nullable LocalDate first, LocalDate until);

    boolean overlaps(long workspaceId, LocalDate first, LocalDate until);
}
