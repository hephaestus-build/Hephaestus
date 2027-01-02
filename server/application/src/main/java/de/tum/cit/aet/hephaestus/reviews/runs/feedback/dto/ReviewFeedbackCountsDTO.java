package de.tum.cit.aet.hephaestus.reviews.runs.feedback.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewFeedbackCounts;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/** The feedback of one review or check, per state. The personal counts it ({@code ReviewFeedbackCounts}). */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewFeedbackCountsDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int ready,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int delivered,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int unconfirmed,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int withheld,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int rejected,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int replaced,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int failed) {
    /** A review or check without feedback that the reader may see. */
    public static final ReviewFeedbackCountsDTO NONE = new ReviewFeedbackCountsDTO(0, 0, 0, 0, 0, 0, 0);

    public static ReviewFeedbackCountsDTO from(ReviewFeedbackCounts.@Nullable Counts counts) {
        return counts == null
                ? NONE
                : new ReviewFeedbackCountsDTO(
                        counts.ready(),
                        counts.delivered(),
                        counts.unconfirmed(),
                        counts.withheld(),
                        counts.rejected(),
                        counts.replaced(),
                        counts.failed());
    }
}
