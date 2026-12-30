package de.tum.cit.aet.hephaestus.reviews.runtime;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record RunOutcomeDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        UUID target,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        UUID run,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long practiceId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long practiceVersionId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        String state,

        @Nullable String reason,
        @Nullable UUID resultId,
        @Nullable String verdict,
        @Nullable String practiceName) {}
