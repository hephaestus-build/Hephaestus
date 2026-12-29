package de.tum.cit.aet.hephaestus.practices.catalog.dto;

import de.tum.cit.aet.hephaestus.practices.version.Publication.TestState;
import de.tum.cit.aet.hephaestus.practices.version.dto.VersionWorkflowDTO;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record PracticeReleasePreviewTargetDTO(
        @NonNull String practiceSlug,
        @NonNull String name,
        @NonNull String expectedVersionId,
        @NonNull VersionWorkflowDTO before,
        @NonNull VersionWorkflowDTO after,
        @NonNull TestState testState,
        boolean needsExpectation,
        boolean mixed,
        boolean selected,
        @Nullable String blockedReason) {}
