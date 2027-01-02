package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** The version stays readable by its number, so the audit does not repeat its words. */
public record LearningEntrySnapshot(
        String entry,
        LearningType type,
        LearningState state,
        String name,
        @Nullable Integer version,
        @Nullable String icon,
        @Nullable String color,
        @Nullable String catalogEntry,
        List<String> helpsWith,
        List<String> helpedBy)
        implements ConfigAuditSnapshot {}
