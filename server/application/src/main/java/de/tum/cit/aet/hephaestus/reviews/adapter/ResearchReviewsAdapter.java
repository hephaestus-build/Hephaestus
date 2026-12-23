package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchDatasetSource;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.FeedbackRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.ResultRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.ReviewPracticeRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.ReviewRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchWindow;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The reviews, and the practices that each review ran, of the results and the feedback that the export holds. A review
 * enters through those rows only, so none of a team review does.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ResearchReviewsAdapter implements ResearchDatasetSource {
    private final ResearchRowsRepository rows;

    @Override
    public Phase phase() {
        return Phase.REVIEWS;
    }

    @Override
    public ResearchRows read(ResearchWindow window, ResearchRows earlier) {
        UUID[] reviewIds = Stream.concat(
                        earlier.results().stream().map(ResultRow::reviewId),
                        earlier.feedback().stream().map(FeedbackRow::reviewId))
                .distinct()
                .toArray(UUID[]::new);
        return earlier.withReviews(rows.reviews(window.workspaceId(), reviewIds).stream()
                        .map(row -> new ReviewRow(
                                row.getId(),
                                row.getKind(),
                                row.getOrigin(),
                                row.getStatus(),
                                row.getOrderedAt(),
                                row.getCompletedAt()))
                        .toList())
                .withReviewPractices(rows.reviewPractices(window.workspaceId(), reviewIds).stream()
                        .map(row -> new ReviewPracticeRow(
                                row.getReviewId(),
                                row.getPracticeId(),
                                row.getPracticeVersionId(),
                                row.getStatus(),
                                // The reason can be about a person who gave no research consent. So the file has only
                                // what staff read on a personal review, whoever reads this one.
                                ReviewWithholdings.shownOnAPersonalReview(row.getReason(), ResearchRows.UNLISTED_CODE)))
                        .toList());
    }
}
