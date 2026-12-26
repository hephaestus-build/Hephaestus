package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Admits a review request against its workspace, or returns the review that an earlier request with the same request
 * key or event already recorded. It refuses a request with a conflicting body, one that the request policy, the
 * workspace state, the gate, an active trial or scan, or the budget refuses.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewRequestAdmission {
    private final ReviewRepository reviews;
    private final ReviewRequestPolicy policy;
    private final ReviewGate gate;
    private final PracticeTrialProperties trials;
    private final ReviewBudget budget;
    private final ProductItemQuery items;
    private final ReviewModelBindings bindings;
    private final WorkspaceQueries workspaces;

    sealed interface Admission {
        record Replay(UUID reviewId) implements Admission {}

        record Admitted(ItemRef item) implements Admission {}
    }

    /**
     * Why the workspace itself refuses every request for a review of an item, whoever asks and whoever wrote the item.
     * The caller asks before its pin: the pin of a document or a thread already fails for a writer who chose No AI, and
     * the answer must not depend on a person's choice (ADR 0125 decision 1).
     *
     * @throws ReviewRequestRejected when no review model is ready
     */
    Optional<ReviewRequestReason> refusalOfTheWorkspace(long workspaceId) {
        var workspace = workspaces.findById(workspaceId).orElseThrow();
        requireReadyModel(workspace, ReviewOrigin.REQUEST);
        return gate.refusal(workspace, ReviewOrigin.REQUEST).map(GateDecision.Skip::eventReason);
    }

    /** What the gate refuses comes first, because a ready model would not change it. */
    private void requireReadyModel(ReviewWorkspace workspace, ReviewOrigin origin) {
        if (gate.refusal(workspace, origin).isEmpty() && bindings.noModelReady(workspace.id()))
            throw ReviewRequestRejected.modelUnavailable();
    }

    Optional<UUID> replay(long workspaceId, UUID key, @Nullable String digest, ReviewKind kind) {
        return reviews.findByWorkspaceIdAndRequestKey(workspaceId, key).map(existing -> {
            if (!Objects.equals(existing.getRequestDigest(), digest)) throw replayConflict(existing, kind);
            return existing.getId();
        });
    }

    /** Runs before the pin of the item, and again under the workspace lock. */
    Admission admit(ReviewRequest request, ReviewWorkspace workspace) {
        if (request.requestKey() != null) {
            var prior = replay(request.workspaceId(), request.requestKey(), request.requestDigest(), request.kind());
            if (prior.isPresent()) return new Admission.Replay(prior.orElseThrow());
        }
        if (request.eventId() != null) {
            var prior = reviews.findByWorkspaceIdAndEventId(request.workspaceId(), request.eventId());
            if (prior.isPresent())
                return new Admission.Replay(prior.orElseThrow().getId());
        }
        if (request.kind().checksOneItem()) requireReadyModel(workspace, request.origin());
        if (request.origin() == ReviewOrigin.REQUEST && request.kind() == ReviewKind.ITEM) {
            long requester = Objects.requireNonNull(request.requestedById());
            boolean captured = items.find(request.workspaceId(), request.itemId())
                    .filter(item -> item.kind().isCapturedWork())
                    .isPresent();
            // Captured work belongs to one member, so a request for any other audience is answered as for unknown work.
            // Only PrivateReviewRequestService makes a personal request for it, after it checked whose work it is.
            if (captured && request.audience() != ReviewAudience.PERSONAL)
                throw new EntityNotFoundException("Item", Long.toString(request.itemId()));
            // One review of each version and set of practices replaces the cooldown and the duplicate check, as for a
            // team. The plan refuses what the requester's own AI choice does not allow, with a reason they can read.
            if (request.audience() == ReviewAudience.TEAM || captured) {
                if (policy.quotaExhausted(request.workspaceId(), requester))
                    throw new ReviewRequestRejected(
                            ReviewRequestRejected.Reason.REQUESTER_QUOTA_EXHAUSTED,
                            "You asked for as many reviews in the last hour as one person may. Try again later.",
                            ReviewRequestReason.REQUESTER_QUOTA_EXHAUSTED);
            } else {
                policy.refusal(workspace, request.itemId(), requester).ifPresent(reason -> {
                    throw new ReviewRequestRefused(reason);
                });
            }
        }
        if (!workspace.active())
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.WORKSPACE_INACTIVE, "The workspace is inactive.");
        gate.refusal(workspace, request.origin()).ifPresent(skip -> {
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE, skip.refusal(), skip.eventReason());
        });
        if (request.kind() == ReviewKind.TRIAL
                && reviews.countByWorkspaceIdAndKindAndStatusIn(
                                request.workspaceId(),
                                ReviewKind.TRIAL,
                                List.of(ReviewStatus.QUEUED, ReviewStatus.RUNNING))
                        >= trials.maxActive()) {
            // Before the lock, another request can commit between the key lookup and the count.
            var prior = replay(
                    request.workspaceId(),
                    Objects.requireNonNull(request.requestKey()),
                    request.requestDigest(),
                    request.kind());
            if (prior.isPresent()) return new Admission.Replay(prior.orElseThrow());
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.TRIAL_ACTIVE,
                    "Another trial is still running in this workspace. Try again when it ends.");
        }
        if (request.kind() == ReviewKind.SCAN) {
            var active = reviews.findFirstByWorkspaceIdAndKindAndStatusInOrderByCreatedAtAsc(
                    request.workspaceId(), ReviewKind.SCAN, List.of(ReviewStatus.QUEUED, ReviewStatus.RUNNING));
            if (active.isPresent()) {
                var refusal = new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.SCAN_ACTIVE,
                        "A repository review is already active in this workspace.");
                refusal.getBody()
                        .setProperty("activeReviewId", active.orElseThrow().getId());
                throw refusal;
            }
        }
        if (!budget.canRequest(request.workspaceId(), request.kind(), request.budgetUsd()))
            throw ReviewRequestRejected.budgetUnavailable();
        return new Admission.Admitted(items.require(request.workspaceId(), request.itemId()));
    }

    private static ReviewRequestRejected replayConflict(Review prior, ReviewKind kind) {
        if (kind == ReviewKind.TRIAL) return ReviewRequestRejected.trialRefused(TrialRefusal.REQUEST_CONFLICT);
        var refusal = new ReviewRequestRejected(
                ReviewRequestRejected.Reason.REQUEST_CONFLICT, "This request key has a different body.");
        if (prior.getKind() == ReviewKind.SCAN) refusal.getBody().setProperty("reviewId", prior.getId());
        return refusal;
    }
}
