package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCompleted;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewEnded;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflowState;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflows;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** The end of a review and its children, inside the caller's locked transaction. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewClosure {
    private final ReviewItemRepository memberships;
    private final ReviewPracticeRepository assignments;
    private final ReviewOutcomeMeters outcomes;
    private final ApplicationEventPublisher events;
    private final ProductItemQuery items;
    private final FollowUp followUp;
    private final ReviewEnded ended;
    private final CriterionChecks checks;
    private final ReviewWorkflows workflows;
    private final WorkReads reads;

    /** Decides on the next occasion before the transaction that ends this item review commits. */
    public interface FollowUp {
        void askIfOwed(long workspaceId, long itemId, String version, UUID reviewId);
    }

    public void close(Review review, ReviewStatus status, @Nullable ReviewStopReason reason, Instant at) {
        close(review, status, reason, at, false);
    }

    /** @param completedAndSealed whether the review stored a check, so that a practice without one is no failed review */
    public void close(
            Review review,
            ReviewStatus status,
            @Nullable ReviewStopReason reason,
            Instant at,
            boolean completedAndSealed) {
        finish(review, status, reason, at);
        tellEnded(review, completedAndSealed);
    }

    public void finish(Review review, ReviewStatus status, @Nullable ReviewStopReason reason, Instant at) {
        review.end(status, reason, at);
        reads.endTrace(review.getWorkspaceId(), review.getId());
        closeMembers(review, at);
        long workspace = review.getWorkspaceId();
        var id = review.getId();
        // A trial is no production review: it has its own signal and stays out of the review outcome meters.
        if (review.getKind() == ReviewKind.TRIAL) outcomes.trialEnded(review);
        else outcomes.ended(review);
        if ((status == ReviewStatus.COMPLETE || status == ReviewStatus.PARTIAL)
                && workflows.of(workspace, id).stream()
                        .anyMatch(workflow -> workflow.state() == ReviewWorkflowState.ANSWERED))
            events.publishEvent(new ReviewCompleted(id, workspace));
        // Trials settle no work. Erasure must neither read the workspace's workflows nor start a review.
        var version = review.getItemVersion();
        if (review.getKind() == ReviewKind.ITEM && version != null && reason != ReviewStopReason.PERSON_DATA_ERASED)
            followUp.askIfOwed(workspace, review.getItemId(), version, id);
    }

    void stopOpenFeedback(Review review) {
        ended.stopOpenFeedback(review.getWorkspaceId(), review.getId());
    }

    private void tellEnded(Review review, boolean completedAndSealed) {
        // Neither gives anybody feedback, so neither has a record of what Hephaestus said.
        if (review.getKind() != ReviewKind.ITEM) return;
        long workspace = review.getWorkspaceId();
        var id = review.getId();
        var people = new TreeSet<>(memberships.people(workspace, id));
        var notMet = completedAndSealed ? checks.peopleOfNotMet(workspace, id) : Set.<Long>of();
        ended.reviewEnded(new ReviewEnded.End(
                workspace,
                id,
                review.getItemId(),
                review.getAudience() == ReviewAudience.BOARD,
                items.find(workspace, review.getItemId())
                        .map(item -> item.kind())
                        .orElse(null),
                review.getStatus(),
                review.getStopReason(),
                completedAndSealed,
                people,
                notMet,
                completedAndSealed && review.getOrigin() == ReviewOrigin.BACKFILL,
                review.command().orElse(null)));
    }

    /** Ends a queued event review that newer occasions of its item replace before it starts. */
    ReviewStopReason replace(Review review, Instant at) {
        close(review, ReviewStatus.CANCELLED, ReviewStopReason.REPLACED, at);
        return ReviewStopReason.REPLACED;
    }

    /** Ends what the closed review still holds open, for the reason that the review stopped. */
    private void closeMembers(Review review, Instant at) {
        long workspaceId = review.getWorkspaceId();
        var reason = ReviewWithholdings.unmeasured(
                        Objects.requireNonNullElse(review.getStopReason(), ReviewStopReason.EXECUTION_INCOMPLETE))
                .name();
        if (review.getKind() == ReviewKind.ITEM) {
            workflows.withholdOpen(workspaceId, review.getId(), reason);
            return;
        }
        var members =
                memberships.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspaceId, review.getId());
        for (var member : members) {
            if (member.getState() != ReviewItemState.LISTED) continue;
            member.withhold(reason, "The trial ended before this practice was measured.", at);
        }
        var byPractice = members.stream().collect(Collectors.groupingBy(ReviewItem::getPracticeId));
        for (var assignment : assignments.lockAssignments(workspaceId, review.getId())) {
            var status = assignment.getStatus();
            if (status == ReviewPracticeStatus.DONE
                    || status == ReviewPracticeStatus.WITHHELD
                    || status == ReviewPracticeStatus.FAILED) continue;
            // A queued practice follows the same rule: a failed preparation or an ended version can withhold its
            // membership before capture decides the practice.
            var own = byPractice.getOrDefault(assignment.getPracticeId(), List.of());
            if (own.stream().anyMatch(ReviewItem::producedCandidate)) assignment.finish();
            else
                assignment.withhold(own.stream()
                        .map(ReviewItem::getReason)
                        .filter(Objects::nonNull)
                        .findFirst()
                        .orElse(reason));
        }
    }
}
