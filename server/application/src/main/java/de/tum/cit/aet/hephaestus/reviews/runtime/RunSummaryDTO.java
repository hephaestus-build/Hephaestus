package de.tum.cit.aet.hephaestus.reviews.runtime;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Operational metadata only. Session calls do not identify a person or a conversation. */
public record RunSummaryDTO(
        @NonNull UUID run,
        @NonNull String kind,
        @Nullable UUID reviewId,
        @Nullable String workflow,
        @Nullable String version,
        @NonNull String state,
        @Nullable String reason,
        @NonNull Instant queuedAt,
        @Nullable Instant startedAt,
        @NonNull Instant lastProgressAt,
        @Nullable Instant endedAt,
        @Nullable Long position,
        @Nullable Long attempts,
        @Nullable BigDecimal costUsd) {}
