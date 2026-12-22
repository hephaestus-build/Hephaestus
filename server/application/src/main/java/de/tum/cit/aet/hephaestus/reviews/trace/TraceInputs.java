package de.tum.cit.aet.hephaestus.reviews.trace;

import de.tum.cit.aet.hephaestus.practices.ReviewOn;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRefDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import java.util.List;
import org.jspecify.annotations.Nullable;

record TraceInputs(
        String practiceSlug,
        ReviewOn reviewOn,
        @Nullable AboutRole about,
        boolean definitionKnown,
        FeedbackMode feedbackMode,
        @Nullable ReviewRefDTO review,
        @Nullable ReviewPractice assignment,
        @Nullable String candidateRefusal,
        List<Result> results) {
    public TraceInputs {
        results = List.copyOf(results);
    }
}
