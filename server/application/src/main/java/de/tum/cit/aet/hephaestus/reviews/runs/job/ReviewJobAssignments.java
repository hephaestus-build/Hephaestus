package de.tum.cit.aet.hephaestus.reviews.runs.job;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.runs.job.preparation.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewSnapshotQuery;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "jobs", propagate = false)
public class ReviewJobAssignments {
    private final ReviewSnapshotQuery reviews;
    private final ReviewAssignmentQuery assignments;

    public List<ReviewAssignmentSnapshot> load(long workspaceId, UUID reviewId, ReviewJobInput input) {
        ReviewSnapshot review = reviews.find(workspaceId, reviewId)
                .orElseThrow(() -> invalid("The review is unavailable in this workspace"));
        if (input.assignments().stream().anyMatch(id -> !id.reviewId().equals(reviewId)))
            throw invalid("The frozen assignment does not match the job input");
        var byPractice = assignments.findForItem(
                workspaceId,
                reviewId,
                input.itemId(),
                input.assignments().stream().map(ReviewAssignmentId::practiceId).toList());
        return input.assignments().stream()
                .map(id -> {
                    var assignment = byPractice.get(id.practiceId());
                    if (assignment == null) throw invalid("A frozen review assignment is unavailable");
                    if (!assignment.id().equals(id)
                            || !id.reviewId().equals(review.id())
                            || id.itemId() != input.itemId()
                            || assignment.item().workspaceId() != workspaceId
                            || assignment.item().itemId() != id.itemId()
                            || assignment.practice().practiceId() != id.practiceId()
                            || assignment.version() == null
                            || assignment.version().value().isBlank()
                            || assignment.practiceSlug().isBlank()) {
                        throw invalid("The frozen assignment does not match the job input");
                    }
                    boolean pinned = review.practices().stream()
                            .anyMatch(practice -> practice.practiceId()
                                            == assignment.practice().practiceId()
                                    && practice.practiceVersionId()
                                            == assignment.practice().practiceVersionId()
                                    && practice.reviewDigest()
                                            .equals(assignment.practice().reviewDigest())
                                    && practice.method()
                                            .equals(assignment.practice().method()));
                    if (!pinned)
                        throw invalid("The assignment's practice version or method is not pinned by the review");
                    return assignment;
                })
                .toList();
    }

    private static JobPreparationException invalid(String message) {
        return new JobPreparationException(JobPreparationException.Reason.INPUT_CONTRACT_INVALID, message);
    }
}
