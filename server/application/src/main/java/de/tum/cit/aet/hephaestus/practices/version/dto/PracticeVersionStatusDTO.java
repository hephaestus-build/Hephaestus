package de.tum.cit.aet.hephaestus.practices.version.dto;

import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionState;
import de.tum.cit.aet.hephaestus.practices.version.Publication.TestState;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "Where a practice version stands between a draft and its use")
public record PracticeVersionStatusDTO(
        @NonNull PracticeVersionState state,
        @NonNull TestState testState,

        @Schema(description = "The newest test of the same check, whoever started it; absent when nobody started one")
        @Nullable
        UUID lastTrialId,

        @NonNull VersionWorkflowDTO workflow,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Whether the publication needs an answer to the question if the expectation is the same")
        boolean needsExpectation,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Whether the content was removed. The version can then not be used")
        boolean removed,

        @Schema(description = "Why this version cannot be published or used; absent when nothing prevents it") @Nullable
        String blockedReason) {}
