package de.tum.cit.aet.hephaestus.mentoring;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidenceQuery;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.CheckHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAssignmentQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NullMarked;

@NullMarked
public record AssessmentReadFixture(CheckHistoryQuery history, CheckEvidenceQuery evidence, ReviewRepository reviews) {
    public void read(EntityManager entities, long workspace, long account, UUID review) {
        history.forDeveloper(workspace, account, Instant.EPOCH, 1);
        evidence.problemCitations(workspace, List.of(review));
        reviews.findById(review);
        entities.find(Review.class, review);
    }

    public void readReviewStatus(ReviewAssignmentQuery assignments, long workspace, long account, UUID review) {
        assignments.recordedForDeveloper(
                workspace, account, List.of(new ReviewAssignmentQuery.ReviewedItem(review, 1)));
    }

    public void readConcreteReviewStatus(
            ReviewAssignmentQueryService assignments, long workspace, long account, UUID review) {
        assignments.recordedForDeveloper(
                workspace, account, List.of(new ReviewAssignmentQuery.ReviewedItem(review, 1)));
    }
}
