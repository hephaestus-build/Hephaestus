package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.PracticeItemOptions;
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
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.time.Clock;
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
    private final PracticeItemOptions itemOptions;
    private final ItemEventService events;
    private final Clock clock;
    private final ReviewFeedbackRepairs repairs;
    private final ReviewFreshness membership;
    private final ReviewClosure closure;
    private final ReviewItemRepository memberships;
    private final ReviewPracticeRepository assignments;
    private final WorkspaceQueries workspaces;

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

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public @Nullable ReviewStopReason endBeforeStart(long workspaceId, UUID reviewId) {
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
        if (review.getStatus() != ReviewStatus.QUEUED
                || review.getChecks().has("startedAt")
                || review.getKind() != ReviewKind.ITEM
                || review.getOrigin() != ReviewOrigin.EVENT
                || review.isCancelRequested()) return null;
        var at = clock.instant();
        // Admission withholds every practice of this review for the same reason after the run (ResultAdmissionPolicy).
        // An inactive workspace is left to admission, which names it.
        var workspace = workspaces.findById(workspaceId).orElseThrow();
        if (!workspace.active()) return null;
        if (workspace.reviewSettings().rolloutRevision() != review.getRolloutRevision()) {
            closure.close(review, ReviewStatus.CANCELLED, ReviewStopReason.STALE_ROLLOUT_REVISION, at);
            return ReviewStopReason.STALE_ROLLOUT_REVISION;
        }
        // Superseded: a newer review of the item measured each listed practice or can still measure it. The sources are
        // not compared here: the run captures them again, so a change since the review was queued alone does not make
        // it obsolete.
        var listed =
                memberships.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspaceId, reviewId).stream()
                        .filter(member -> member.getState() == ReviewItemState.LISTED)
                        .toList();
        if (listed.isEmpty()
                || !listed.stream()
                        .allMatch(member -> reviews.existsNewerReviewTakingOverPractice(
                                workspaceId, reviewId, member.getPracticeId()))) return null;
        var stop = ReviewStopReason.REPLACED;
        for (var member : listed)
            member.withhold(stop.name(), "A newer review of the work replaces this practice.", at);
        var taken = listed.stream().map(ReviewItem::getPracticeId).collect(Collectors.toSet());
        for (var assignment : assignments.lockAssignments(workspaceId, reviewId))
            if (taken.contains(assignment.getPracticeId()) && assignment.getStatus() == ReviewPracticeStatus.QUEUED)
                assignment.withhold(stop.name());
        closure.close(review, ReviewStatus.CANCELLED, stop, at);
        return stop;
    }

    @Override
    public boolean waitsForSource(long workspaceId, long itemId) {
        return items.find(workspaceId, itemId).filter(items::refusedForNow).isPresent();
    }
}
