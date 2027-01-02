package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.ReviewFreshness;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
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
    private final ReviewEngines engines;
    private final ProductItemQuery items;
    private final ItemDescriptorRegistry itemOptions;
    private final ReviewOccasions events;
    private final Clock clock;
    private final ReviewFreshness membership;
    private final ReviewClosure closure;
    private final ReviewItemRepository memberships;
    private final WorkspaceQueries workspaces;
    private final PracticeReviewCoverageService coverage;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean start(long workspaceId, UUID reviewId) {
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
        if (review.getStatus().isTerminal() || review.isCancelRequested()) return false;
        engines.pin(review);
        return review.start(clock.instant());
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
                        && waiting.recordedAt().isAfter(review.getOrderedAt())
                        && itemOptions
                                .occasion(kind.orElseThrow(), waiting.name())
                                .joinsWindow())
                .map(ReviewOccasions.Open::name)
                .toList();
        if (newer.isEmpty() || membership.capturedCurrentness(workspaceId, reviewId) != Currentness.STALE) return null;
        return closure.replace(review, kind.orElseThrow(), newer, clock.instant());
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
        // All people in the shared prompt must still be in scope.
        var scope = coverage.scope(workspace);
        if (!coverage.admitsWork(workspaceId, scope, review.getItemId())
                || memberships.people(workspaceId, reviewId).stream().anyMatch(account -> !scope.admitsPerson(account)))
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
        closure.withholdListed(review, listed, reason, message, at);
        closure.close(review, status, stop, at);
        return stop;
    }
}
