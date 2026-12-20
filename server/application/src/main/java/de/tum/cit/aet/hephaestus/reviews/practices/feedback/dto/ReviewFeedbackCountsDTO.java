package de.tum.cit.aet.hephaestus.reviews.practices.feedback.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.modulith.NamedInterface;

/** The feedback of one review or result, per state. The mentor counts it ({@code ReviewFeedbackCounts}). */
@NamedInterface("review")
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewFeedbackCountsDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int ready,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int delivered,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int unconfirmed,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int withheld,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int rejected,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int replaced,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int failed) {
    /** A review or result without feedback that the reader may see. */
    public static final ReviewFeedbackCountsDTO NONE = new ReviewFeedbackCountsDTO(0, 0, 0, 0, 0, 0, 0);
}
