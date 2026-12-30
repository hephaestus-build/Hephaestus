package de.tum.cit.aet.hephaestus.reviews.runtime;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record RunAttemptDTO(
        @NonNull UUID id,
        @NonNull String call,
        int attempt,
        @NonNull Instant startedAt,
        @Nullable Instant dispatchedAt,
        @Nullable Instant endedAt,
        @Nullable String end,
        @Nullable String model,
        @Nullable BigDecimal costUsd,
        long inputTokens,
        long outputTokens) {}
