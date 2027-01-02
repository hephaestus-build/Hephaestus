package de.tum.cit.aet.hephaestus.plans.programs;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

record ProgramSummaryDTO(
        @NonNull UUID id,

        @Schema(description = "The name in the draft. Absent while the draft has none") @Nullable
        String name,

        @NonNull ProgramStatus status,
        @NonNull ProgramAudience audience,
        @NonNull Instant updatedAt) {}
