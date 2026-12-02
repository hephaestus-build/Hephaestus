package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemEventService;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.practices.PracticeItemOptions;
import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.practices.spi.Currentness;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackRepair;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewFreshness;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceQueries;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
    private final FeedbackRepair repairs;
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
    public boolean replaceByNewerOccasion(long workspaceId, UUID reviewId) {
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
        if (review.getStatus() != ReviewStatus.QUEUED
                || review.getChecks().has("startedAt")
                || review.getKind() != ReviewKind.ITEM
                || review.getOrigin() != ReviewOrigin.EVENT
                || review.isCancelRequested()) return false;
        var kind = items.find(workspaceId, review.getItemId()).map(ItemRef::kind);
        if (kind.isEmpty()) return false;
        var newer = events.open(workspaceId, review.getItemId()).stream()
                .filter(waiting -> waiting.itemVersion() != null
                        && waiting.occurredAt().isAfter(review.getOrderedAt())
                        && itemOptions
                                .occasion(kind.orElseThrow(), waiting.name())
                                .joinsWindow())
                .map(ItemEventService.Open::name)
                .toList();
        if (newer.isEmpty() || membership.capturedCurrentness(workspaceId, reviewId) != Currentness.STALE) return false;
        closure.replace(review, kind.orElseThrow(), newer, clock.instant());
        return true;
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
        var workspace = workspaces.findById(workspaceId).orElseThrow();
        if (workspace.reviewSettings().rolloutRevision() != review.getRolloutRevision()) {
            closure.close(review, ReviewStatus.CANCELLED, ReviewStopReason.STALE_ROLLOUT_REVISION, at);
            return ReviewStopReason.STALE_ROLLOUT_REVISION;
        }
        // One read of all sources first: a review whose sources are current, the usual case, reads nothing more.
        if (membership.capturedCurrentness(workspaceId, reviewId) != Currentness.STALE) return null;
        var listed =
                memberships.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspaceId, reviewId).stream()
                        .filter(member -> member.getState() == ReviewItemState.LISTED)
                        .toList();
        if (listed.isEmpty()) return null;
        List<Map.Entry<ReviewItem, ReviewStopReason>> moved = new ArrayList<>();
        for (var member : listed) {
            var id = new ReviewAssignmentId(reviewId, member.getPracticeId(), member.getItemId());
            if (membership.startCurrentness(workspaceId, id).currentness() != Currentness.STALE) return null;
            moved.add(Map.entry(
                    member,
                    reviews.existsNewerReviewTakingOverPractice(workspaceId, reviewId, member.getPracticeId())
                            ? ReviewStopReason.REPLACED
                            : ReviewStopReason.SOURCES_MOVED));
        }
        // The same withholdings as each practice's start (ReviewFreshnessService.start), without the sandbox.
        Map<Long, ReviewStopReason> byPractice = new HashMap<>();
        for (var entry : moved) {
            var member = entry.getKey();
            var reason = entry.getValue();
            member.withhold(
                    reason.name(),
                    reason == ReviewStopReason.REPLACED
                            ? "A newer review of the work replaces this practice."
                            : "A source that this practice reads changed before it started.",
                    at);
            byPractice.merge(
                    member.getPracticeId(),
                    reason,
                    (first, second) -> first == ReviewStopReason.SOURCES_MOVED ? first : second);
        }
        for (var assignment : assignments.lockAssignments(workspaceId, reviewId)) {
            var reason = byPractice.get(assignment.getPracticeId());
            if (reason != null && assignment.getStatus() == ReviewPracticeStatus.QUEUED)
                assignment.withhold(reason.name());
        }
        var stop = byPractice.containsValue(ReviewStopReason.SOURCES_MOVED)
                ? ReviewStopReason.SOURCES_MOVED
                : ReviewStopReason.REPLACED;
        closure.close(review, ReviewStatus.CANCELLED, stop, at);
        return stop;
    }
}
