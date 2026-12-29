package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewQueueItemDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID jobId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID reviewId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewJobStatus status,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean heldForBudget,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ItemRefDTO item,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant since,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewProgressDTO progress,

        @Schema(description = "The operation for this visible work. No private conversation is included.") @Nullable
        Operation operation,

        @Nullable List<ReviewPersonDTO> people,
        @Nullable String delayReason,
        @Nullable Integer attempt,
        @Nullable String models,
        @Nullable Long tokens) {
    @Schema(name = "WorkspaceRunOperation")
    public enum Operation {
        REVIEW,
        MENTORING,
        CALIBRATION
    }
}
