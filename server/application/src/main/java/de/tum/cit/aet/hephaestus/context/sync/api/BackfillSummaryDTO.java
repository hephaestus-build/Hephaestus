package de.tum.cit.aet.hephaestus.context.sync.api;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.BackfillSummary;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "Connection-level backfill rollup")
public record BackfillSummaryDTO(
        @NonNull @Schema(description = "Integration-defined backfill state string")
        String state,

        @Schema(description = "0-100 completion estimate, if computable") @Nullable
        Integer percent) {
    public static BackfillSummaryDTO from(BackfillSummary summary) {
        return new BackfillSummaryDTO(summary.state(), summary.percent());
    }
}
