package de.tum.cit.aet.hephaestus.evaluation.traces;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.version.ReviewOn;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSummaryQueryService.Assignment;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewRefDTO;
import org.jspecify.annotations.Nullable;

/**
 * @param assignment null when no review reached the practice. Personal assignments omit check counts.
 */
record TraceInputs(
        String practiceSlug,
        ReviewOn reviewOn,
        @Nullable AboutRole about,
        boolean definitionKnown,
        FeedbackMode feedbackMode,
        @Nullable ReviewRefDTO review,
        @Nullable Assignment assignment) {}
