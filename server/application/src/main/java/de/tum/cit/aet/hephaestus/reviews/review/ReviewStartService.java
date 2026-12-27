package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewFeedbackRepairs;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewFreshness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.settings.WorkspaceReviewScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewStartService implements ReviewStart {
    private final ReviewRepository reviews;
    private final ProductItemQuery items;
    private final ItemDescriptorRegistry itemOptions;
    private final ItemEventService events;
    private final Clock clock;
    private final ReviewFeedbackRepairs repairs;
    private final ReviewFreshness membership;
    private final ReviewClosure closure;
    private final ReviewItemRepository memberships;
    private final ReviewPracticeRepository assignments;
    private final WorkspaceQueries workspaces;
    private final PracticeReviewCoverageService coverage;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean start(long workspaceId, UUID reviewId) {
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
        return startLocked(review);
    }

    private boolean startLocked(Review review) {
        return review.start(clock.instant());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requeue(long workspaceId, UUID reviewId) {
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
        review.requeue();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean compose(long workspaceId, UUID reviewId) {
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
        if (!review.getStatus().isTerminal()) return startLocked(review);
        return (review.getStatus() == ReviewStatus.COMPLETE || review.getStatus() == ReviewStatus.PARTIAL)
                && !review.isCancelRequested()
                && repairs.pending(workspaceId, reviewId);
    }

    // A person's request stays. Only a newer waiting occasion with changed readable sources replaces an event review.
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public @Nullable ReviewStopReason replaceByNewerOccasion(long workspaceId, UUID reviewId) {
        return endReplaced(workspaceId, reviewId);
    }

    private @Nullable ReviewStopReason endReplaced(long workspaceId, UUID reviewId) {
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
        if (review.getStatus() != ReviewStatus.QUEUED
                || review.getChecks().has("startedAt")
                || review.getKind() != ReviewKind.ITEM
                || review.getOrigin() != ReviewOrigin.EVENT
                || review.isCancelRequested()) return null;
        var kind = items.find(workspaceId, review.getItemId()).map(ItemRef::kind);
        if (kind.isEmpty()) return null;
        var newer = events.open(workspaceId, review.getItemId()).stream()
                .filter(waiting -> waiting.itemVersion() != null
                        && waiting.occurredAt().isAfter(review.getOrderedAt())
                        && itemOptions
                                .occasion(kind.orElseThrow(), waiting.name())
                                .joinsWindow())
                .map(ItemEventService.Open::name)
                .toList();
        if (newer.isEmpty() || membership.capturedCurrentness(workspaceId, reviewId) != Currentness.STALE) return null;
        return closure.replace(review, kind.orElseThrow(), newer, clock.instant());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public @Nullable ReviewStopReason stopReason(long workspaceId, UUID reviewId) {
        return reviews.lockByIdAndWorkspaceId(reviewId, workspaceId)
                .map(review -> review.getStatus() == ReviewStatus.CANCELLED
                        ? review.getStopReason()
                        : review.isCancelRequested() ? ReviewStopReason.CANCELLED : null)
                .orElse(null);
    }

    private @Nullable ReviewStopReason endBeforeStart(long workspaceId, UUID reviewId) {
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
        if (review.getStatus() != ReviewStatus.QUEUED
                || review.getChecks().has("startedAt")
                || review.getKind() != ReviewKind.ITEM
                || review.getOrigin() != ReviewOrigin.EVENT
                || review.isCancelRequested()) return null;
        var at = clock.instant();
        // An inactive workspace is left to admission, which names it.
        var workspace = workspaces.findById(workspaceId).orElseThrow();
        if (!workspace.active()) return null;
        var listed =
                memberships.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspaceId, reviewId).stream()
                        .filter(member -> member.getState() == ReviewItemState.LISTED)
                        .toList();
        if (listed.isEmpty()) return null;
        // Out of scope: admission would withhold each listed practice for the same reason after the run. A review with
        // one practice still in scope runs.
        var scope = coverage.scope(workspace);
        if (!coverage.admitsWork(workspaceId, scope, review.getItemId())
                || listed.stream().allMatch(member -> namesPersonOutside(member, scope)))
            return end(
                    review,
                    listed,
                    ReviewStopReason.STALE_ROLLOUT_REVISION,
                    ReviewWithholdings.OUTSIDE_REVIEW_SCOPE,
                    "The review scope changed before this review started, and it no longer covers this practice's work.",
                    at);
        // Superseded: a newer review of the item measured each listed practice or can still measure it. The sources are
        // not compared here: the run captures them again, so a change since the review was queued alone does not make
        // it obsolete.
        if (!listed.stream()
                .allMatch(member ->
                        reviews.existsNewerReviewTakingOverPractice(workspaceId, reviewId, member.getPracticeId())))
            return null;
        return end(
                review,
                listed,
                ReviewStopReason.REPLACED,
                ReviewStopReason.REPLACED.name(),
                "A newer review of the work replaces this practice.",
                at);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public @Nullable ReviewStopReason endIfUnwanted(long workspaceId, UUID reviewId) {
        var replaced = endReplaced(workspaceId, reviewId);
        return replaced != null ? replaced : endBeforeStart(workspaceId, reviewId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean endForHiddenPeople(long workspaceId, UUID reviewId) {
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
        if (review.getStatus().isTerminal() || review.isCancelRequested()) return false;
        var listed =
                memberships.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspaceId, reviewId).stream()
                        .filter(member -> member.getState() == ReviewItemState.LISTED)
                        .toList();
        if (review.getStatus() != ReviewStatus.QUEUED || review.getChecks().has("startedAt") || listed.isEmpty())
            throw new IllegalStateException("Only a review that never started and lists a practice ends here");
        end(
                review,
                listed,
                ReviewStatus.PARTIAL,
                ReviewStopReason.READINESS_REFUSED,
                ReviewWithholdings.ROLE_UNAVAILABLE,
                "The person whose work this practice reads is not reviewed in this workspace.",
                clock.instant());
        return true;
    }

    private ReviewStopReason end(
            Review review, List<ReviewItem> listed, ReviewStopReason stop, String reason, String message, Instant at) {
        return end(review, listed, ReviewStatus.CANCELLED, stop, reason, message, at);
    }

    private ReviewStopReason end(
            Review review,
            List<ReviewItem> listed,
            ReviewStatus status,
            ReviewStopReason stop,
            String reason,
            String message,
            Instant at) {
        for (var member : listed) member.withhold(reason, message, at);
        var withheld = listed.stream().map(ReviewItem::getPracticeId).collect(Collectors.toSet());
        for (var assignment : assignments.lockAssignments(review.getWorkspaceId(), review.getId()))
            if (withheld.contains(assignment.getPracticeId()) && assignment.getStatus() == ReviewPracticeStatus.QUEUED)
                assignment.withhold(reason);
        closure.close(review, status, stop, at);
        return stop;
    }

    private static boolean namesPersonOutside(ReviewItem member, WorkspaceReviewScope scope) {
        var detail = member.getDetail();
        if (detail == null) return false;
        var developer = detail.path("developerId");
        return developer.isIntegralNumber() && !scope.admitsPerson(developer.longValue());
    }

    @Override
    public @Nullable SourceWait sourceWait(long workspaceId, long itemId) {
        var item = items.find(workspaceId, itemId).orElse(null);
        if (item == null) return null;
        if (items.toolPaused(item)) return SourceWait.PAUSED;
        return items.refusedForNow(item) ? SourceWait.REFUSED : null;
    }
}
