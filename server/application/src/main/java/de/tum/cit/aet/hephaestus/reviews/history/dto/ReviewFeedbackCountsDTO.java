package de.tum.cit.aet.hephaestus.reviews.history.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/** The feedback of one review that reached the work ({@code ReviewFeedbackCounts}). */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewFeedbackCountsDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int delivered) {
    /** A review without feedback that the reader may see. */
    public static final ReviewFeedbackCountsDTO NONE = new ReviewFeedbackCountsDTO(0);

    public static ReviewFeedbackCountsDTO from(@Nullable Integer delivered) {
        return delivered == null ? NONE : new ReviewFeedbackCountsDTO(delivered);
    }
}
