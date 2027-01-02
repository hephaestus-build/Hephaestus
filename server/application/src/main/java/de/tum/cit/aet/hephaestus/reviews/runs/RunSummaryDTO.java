package de.tum.cit.aet.hephaestus.reviews.runs;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** A Workflow run for a review or a test. */
@NamedInterface(name = "run-records", propagate = false)
public record RunSummaryDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        UUID run,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        String kind,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        UUID reviewId,

        @Nullable String workflow,
        @Nullable String version,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        String state,

        @Nullable String reason,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        Instant queuedAt,

        @Nullable Instant startedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        Instant lastProgressAt,

        @Nullable Instant endedAt,
        @Nullable Long position,
        @Nullable Long attempts,
        @Nullable BigDecimal costUsd) {}
