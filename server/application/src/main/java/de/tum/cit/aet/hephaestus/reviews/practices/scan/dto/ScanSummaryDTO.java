package de.tum.cit.aet.hephaestus.reviews.practices.scan.dto;

import de.tum.cit.aet.hephaestus.accounts.core.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record ScanSummaryDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewContentState contentState,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ItemRefDTO repository,
        @Nullable String ref,
        @Nullable String itemVersion,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewOrigin origin,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewStatus status,

        @Nullable AccountRefDTO requestedBy,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,

        @Nullable Instant startedAt,

        @Nullable Instant completedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int practiceCount,

        @Schema(description = "The scan's counts; absent unless contentState is SHOWN") @Nullable
        ScanCountsDTO counts,

        @Nullable UUID baselineScanId,

        @Nullable ReviewStopReason stopReason) {}
