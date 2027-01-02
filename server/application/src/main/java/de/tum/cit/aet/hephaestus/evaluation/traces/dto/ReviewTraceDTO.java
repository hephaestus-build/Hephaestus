package de.tum.cit.aet.hephaestus.evaluation.traces.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** One review from the event that started it to the comments on the work, as staff may read it. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewTraceDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID reviewId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewAudience audience,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewStatus status,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The start of the UTC day of the review")
        Instant day,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "HIDDEN: a personal review or a board review.")
        ReviewContentState contentState,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Null unless contentState is SHOWN")
        @Nullable
        ReviewTraceContentDTO content) {
    public ReviewTraceDTO {
        if ((contentState == ReviewContentState.SHOWN) != (content != null)) {
            throw new IllegalArgumentException("Only a shown review has content");
        }
    }
}
