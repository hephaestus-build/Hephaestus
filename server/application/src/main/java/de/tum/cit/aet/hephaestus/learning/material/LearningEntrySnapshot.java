package de.tum.cit.aet.hephaestus.learning.material;

import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningState;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** The version stays readable by its number, so the audit does not repeat its words. */
public record LearningEntrySnapshot(
        String entry,
        LearningKind kind,
        LearningState state,
        String name,
        @Nullable Integer version,
        @Nullable String icon,
        @Nullable String color,
        @Nullable String catalogEntry,
        List<String> material,
        List<String> competencies)
        implements ConfigAuditSnapshot {}
