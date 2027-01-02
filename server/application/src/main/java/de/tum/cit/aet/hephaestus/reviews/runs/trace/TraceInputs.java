package de.tum.cit.aet.hephaestus.reviews.runs.trace;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.version.ReviewOn;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewRefDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewPractice;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * @param checks null when no review reached the practice, and for a personal review, whose checks staff do not read
 */
record TraceInputs(
        String practiceSlug,
        ReviewOn reviewOn,
        @Nullable AboutRole about,
        boolean definitionKnown,
        FeedbackMode feedbackMode,
        @Nullable ReviewRefDTO review,
        @Nullable ReviewPractice assignment,
        @Nullable String candidateRefusal,
        @Nullable List<ReviewCheck> checks) {
    public TraceInputs {
        checks = checks == null ? null : List.copyOf(checks);
    }
}
