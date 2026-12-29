package de.tum.cit.aet.hephaestus.aimodels.usage;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Confirmed charges, grouped by payer and model. No turn, account or request identifiers. */
public record PeriodUsageDTO(
        @NonNull Instant from,
        @NonNull Instant to,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Earlier ledger rows may have expired.")
        boolean partialHistory,

        @NonNull List<Total> totals,
        @NonNull List<Model> models) {

    @Schema(name = "PeriodFundingTotalDTO")
    public record Total(
            @NonNull String funding,
            @NonNull BigDecimal confirmedUsd,
            @NonNull Long unmeasured) {}

    @Schema(name = "PeriodModelUsageDTO")
    public record Model(
            @Schema(description = "Start of the UTC day or requested hour. Board activity stays at UTC midnight.")
            @NonNull
            Instant day,

            @NonNull String operation,
            @NonNull String funding,
            @Nullable String model,
            @Nullable String practice,
            @Nullable String itemKind,
            @Nullable UUID reviewId,
            @Nullable BigDecimal failedUsd,
            @Nullable BigDecimal cancelledUsd,
            @NonNull BigDecimal confirmedUsd,
            @NonNull Long unmeasured,
            @NonNull Long inputTokens,
            @NonNull Long outputTokens,
            @NonNull Long cacheReadTokens,
            @NonNull Long cacheWriteTokens,

            @Schema(description = "Reasoning tokens already included in output.") @NonNull
            Long reasoningTokens) {}
}
