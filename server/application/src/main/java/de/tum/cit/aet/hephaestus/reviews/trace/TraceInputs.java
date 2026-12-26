package de.tum.cit.aet.hephaestus.reviews.trace;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.version.ReviewOn;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRefDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * @param audience who reads {@code review}; null without a review
 * @param results null when no review reached the practice, and for a personal review, whose results staff do not read
 */
record TraceInputs(
        String practiceSlug,
        ReviewOn reviewOn,
        @Nullable AboutRole about,
        boolean definitionKnown,
        FeedbackMode feedbackMode,
        @Nullable ReviewRefDTO review,
        @Nullable ReviewAudience audience,
        @Nullable ReviewPractice assignment,
        @Nullable String candidateRefusal,
        @Nullable List<Result> results) {
    public TraceInputs {
        results = results == null ? null : List.copyOf(results);
    }
}
