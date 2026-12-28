package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Completion comes from backfill checkpoints, not the presence of ledger events. */
public record ActivityCoverageDTO(
        @Nullable Instant since,
        @Schema(requiredMode = RequiredMode.REQUIRED) long completeRepositories,
        @Schema(requiredMode = RequiredMode.REQUIRED) long totalRepositories) {

    public boolean covers(TimeRange range) {
        return since != null && !since.isAfter(range.from()) && completeRepositories == totalRepositories;
    }
}
