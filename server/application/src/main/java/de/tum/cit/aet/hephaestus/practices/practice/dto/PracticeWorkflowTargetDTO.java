package de.tum.cit.aet.hephaestus.practices.practice.dto;

import de.tum.cit.aet.hephaestus.practices.version.Publication.TestState;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeVersionDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "One practice that a change of a workflow can reach")
public record PracticeWorkflowTargetDTO(
        @NonNull String practiceSlug,

        @NonNull String name,

        @Schema(description = "The current version. Send it with each change") @NonNull
        String expectedVersionId,

        @Schema(description = "The version in use; absent for a draft practice") @Nullable
        PracticeVersionDTO before,

        @Schema(description = "The version to publish or use; absent when this practice has none for the change")
        @Nullable
        PracticeVersionDTO after,

        @NonNull TestState testState,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Whether the publication needs an answer to the question if the expectation is the same")
        boolean needsExpectation,

        @Schema(description = "Why this practice cannot be chosen; absent when it can") @Nullable
        String blockedReason) {}
