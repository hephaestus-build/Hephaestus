package de.tum.cit.aet.hephaestus.aimodels.usage;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Workspace mentoring charges by account. No account, turn or request identifiers. */
public record MentoringUsageDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Earlier ledger rows may have expired.")
        boolean partialHistory,

        @NonNull List<Row> rows,
        @NonNull Total total) {

    @Schema(name = "MentoringUsageTotalDTO")
    public record Total(
            @NonNull Long runs,
            @NonNull Long tokens,
            @NonNull BigDecimal confirmedUsd,
            @NonNull Long unmeasured) {}

    @Schema(name = "MentoringUsageRowDTO")
    public record Row(
            @Nullable String person,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Automatic feedback after a review.")
            boolean afterReview,

            @NonNull Long runs,
            @NonNull Long tokens,
            @NonNull BigDecimal confirmedUsd,
            @NonNull Long unmeasured,
            @NonNull Instant lastRun) {}
}
