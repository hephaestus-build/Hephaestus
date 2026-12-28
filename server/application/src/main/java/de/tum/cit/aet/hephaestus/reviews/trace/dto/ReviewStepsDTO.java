package de.tum.cit.aet.hephaestus.reviews.trace.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/** The steps of a review, as its reader may read them. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewStepsDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID reviewId,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "HIDDEN: a review whose team the reader may not read, or a personal review. UNAVAILABLE:"
                        + " the submitted version that the review read is no longer available. Both list no steps.")
        ReviewContentState contentState,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Every step, in the order in which they began. Empty when the review"
                        + " has no stored steps, and unless contentState is SHOWN.")
        List<ReviewStepDTO> steps) {}
