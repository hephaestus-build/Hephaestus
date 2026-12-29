package de.tum.cit.aet.hephaestus.aimodels.usage;

import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelScope;
import java.math.BigDecimal;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Closed calls in the last seven days. Only calls with a recorded end contribute to the mean. */
public record RecentModelUsageDTO(
        @NonNull LlmModelScope scope,
        @NonNull Long modelId,
        @Nullable String model,
        @NonNull Instant day,
        @NonNull String operation,
        @NonNull Long inputTokens,
        @NonNull Long outputTokens,
        @NonNull Long cacheReadTokens,
        @NonNull Long cacheWriteTokens,
        @NonNull Long timedCalls,
        @NonNull Long calls,
        @NonNull Long failures,
        @Nullable BigDecimal meanSeconds,
        @NonNull BigDecimal costUsd,
        @NonNull Boolean incompleteCost) {}
