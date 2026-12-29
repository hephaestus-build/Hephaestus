package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Finds the frozen assignment that a candidate answers, and refuses a candidate that answers another one. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class CandidateAssignments {
    private final ReviewItemRepository items;
    private final ReviewAssignmentQuery assignments;

    /** The locked assignment. The caller holds the lock of the review. */
    ReviewItem lock(long workspaceId, Review review, UUID jobId, ResultCandidate c) {
        var id = new ReviewAssignmentId(review.getId(), c.practiceId(), c.itemId());
        var member = items.lockAssignment(workspaceId, review.getId(), c.practiceId(), c.itemId())
                .orElseThrow(() -> conflict("The candidate has no frozen assignment."));
        var assignment = assignments
                .find(workspaceId, id)
                .orElseThrow(() -> conflict("The assignment has no verifiable pinned facts."));
        if (!jobId.equals(member.getJobId())
                || c.practiceVersionId() != assignment.practice().practiceVersionId()
                || !c.itemVersion().equals(assignment.version().value())
                || (c.developerId() == null
                        ? !assignment.people().isEmpty()
                        : !assignment.people().contains(c.developerId())))
            throw conflict("The candidate does not match its frozen assignment.");
        if (assignment.practice().checksMembers()) {
            var item = assignment.item();
            if (review.getKind() != ReviewKind.SCAN
                    || item.workspaceId() != workspaceId
                    || item.itemId() != c.itemId()
                    || !Long.valueOf(review.getItemId()).equals(item.parentId())
                    || !assignment.practice().scans(item.kind()))
                throw conflict("The file is outside the pinned scan.");
        }
        return member;
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
