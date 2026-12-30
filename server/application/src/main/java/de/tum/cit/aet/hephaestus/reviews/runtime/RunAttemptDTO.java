package de.tum.cit.aet.hephaestus.reviews.runtime;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record RunAttemptDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        UUID id,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        String call,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attempt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        Instant startedAt,

        @Nullable Instant dispatchedAt,
        @Nullable Instant endedAt,
        @Nullable String end,
        @Nullable String model,
        @Nullable BigDecimal costUsd,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long inputTokens,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long outputTokens) {}
