package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCancellationRequested;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflowState;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflows;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Completes and cancels a review under its row lock, inside the transaction of the caller: the terminal status and
 * stop reason that completion closes it with, and the cancellation request that it records and publishes.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewTermination {
    private final ReviewRepository reviews;
    private final ReviewItemRepository memberships;
    private final ReviewWorkflows workflows;
    private final ReviewReadinessEdge readinessEdge;
    private final ReviewClosure closure;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    @Transactional(propagation = Propagation.MANDATORY)
    public void complete(long workspaceId, UUID reviewId, ReviewCompletion completion) {
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
        if (review.getStatus().isTerminal()) return;
        if (!completion.status().isTerminal())
            throw new IllegalArgumentException("Completion requires a terminal status.");
        if (readinessEdge.hasOpenRun(workspaceId, reviewId))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.REQUEST_CONFLICT, "The open run must end before the review closes.");
        var ends = ends(review);
        boolean incomplete = ends.stream().anyMatch(end -> !end.answered());
        boolean cancellationRequested = review.isCancelRequested();
        var status = cancellationRequested
                ? ReviewStatus.CANCELLED
                : completion.status() == ReviewStatus.COMPLETE && incomplete
                        ? ReviewStatus.PARTIAL
                        : completion.status();
        // A cancellation that nobody requested keeps the runtime's recorded reason.
        var reason = status == ReviewStatus.COMPLETE
                ? null
                : status == ReviewStatus.CANCELLED
                        ? cancellationRequested || completion.reason() == null
                                ? ReviewStopReason.CANCELLED
                                : completion.reason()
                        : completion.reason() == null ? unansweredReason(ends) : completion.reason();
        // The job knows only its own assignments. Another practice can have a result.
        if (reason == ReviewStopReason.LINKED_WORK_NOT_ACCESSIBLE
                && ends.stream().anyMatch(End::answered)) reason = ReviewStopReason.EXECUTION_INCOMPLETE;
        closure.close(review, status, reason, completion.completedAt(), completion.completedAndSealed());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean cancel(long workspaceId, UUID reviewId) {
        return end(workspaceId, reviewId, ReviewStopReason.CANCELLED);
    }

    /** @param reason why Hephaestus cancels the review */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean cancel(long workspaceId, UUID reviewId, ReviewStopReason reason) {
        return end(workspaceId, reviewId, reason);
    }

    private boolean end(long workspaceId, UUID reviewId, ReviewStopReason reason) {
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
        if (review.getStatus().isTerminal()) return false;
        if (!review.requestCancel()) return true;
        events.publishEvent(new ReviewCancellationRequested(reviewId, workspaceId, reason));
        if (!readinessEdge.hasOpenRun(workspaceId, reviewId))
            closure.close(review, ReviewStatus.CANCELLED, reason, clock.instant());
        return true;
    }

    /** @param reason why there is no answer, or null while it is open */
    private record End(boolean answered, @Nullable String reason) {}

    private List<End> ends(Review review) {
        long workspaceId = review.getWorkspaceId();
        if (review.getKind() == ReviewKind.ITEM)
            return workflows.of(workspaceId, review.getId()).stream()
                    .map(workflow -> new End(workflow.state() == ReviewWorkflowState.ANSWERED, workflow.reason()))
                    .toList();
        return memberships
                .findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspaceId, review.getId())
                .stream()
                .map(member -> new End(
                        member.getState() != ReviewItemState.LISTED && member.getState() != ReviewItemState.WITHHELD,
                        member.getState() == ReviewItemState.WITHHELD ? member.getReason() : null))
                .toList();
    }

    private static ReviewStopReason unansweredReason(List<End> ends) {
        var reasons = new HashSet<@Nullable String>();
        for (var end : ends) if (!end.answered()) reasons.add(end.reason());
        return unmeasuredReason(reasons);
    }

    /**
     * Why a review whose runs ended without a reason of their own left something without an answer. The board review
     * switch names the review, whatever withheld the rest. Otherwise, when Hephaestus withheld each of them on purpose
     * ({@link ReviewWithholdings#DELIBERATE}), the review was not ready. What a run left open, or withheld for a fault,
     * is execution that did not finish. Answers count neither way.
     */
    public static ReviewStopReason unmeasuredReason(Set<@Nullable String> withheld) {
        // The board review switch refuses a whole review, so it names the review even beside a practice that a fault
        // withheld.
        if (withheld.contains(ReviewStopReason.BOARD_REVIEWS_OFF.name())) return ReviewStopReason.BOARD_REVIEWS_OFF;
        if (withheld.contains(ReviewStopReason.LINKED_WORK_NOT_ACCESSIBLE.name()))
            return withheld.size() == 1
                    ? ReviewStopReason.LINKED_WORK_NOT_ACCESSIBLE
                    : ReviewStopReason.EXECUTION_INCOMPLETE;
        if (withheld.isEmpty()
                || !withheld.stream()
                        .allMatch(reason -> reason != null && ReviewWithholdings.DELIBERATE.contains(reason)))
            return ReviewStopReason.EXECUTION_INCOMPLETE;
        if (withheld.equals(Set.of(ReviewStopReason.REPLACED.name()))) return ReviewStopReason.REPLACED;
        if (Set.of(ReviewStopReason.REPLACED.name(), ReviewStopReason.SOURCES_MOVED.name())
                .containsAll(withheld)) return ReviewStopReason.SOURCES_MOVED;
        if (withheld.equals(Set.of(ReviewWithholdings.STALE_ROLLOUT_REVISION)))
            return ReviewStopReason.STALE_ROLLOUT_REVISION;
        return ReviewStopReason.READINESS_REFUSED;
    }
}
