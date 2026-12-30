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
import de.tum.cit.aet.hephaestus.work.spi.ActingItems;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Admits a review request against its workspace, or returns the review that an earlier request with the same request
 * key or event already recorded. It refuses a request with a conflicting body, one that the request policy, the
 * workspace state, the gate, an active scan, or the budget refuses.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewRequestAdmission {
    static final String OWN_QUOTA_EXHAUSTED =
            "You asked for as many reviews in the last hour as one person may. Try again later.";

    private final ReviewRepository reviews;
    private final ReviewRequestPolicy policy;
    private final ReviewGate gate;
    private final ReviewBudget budget;
    private final ProductItemQuery items;
    private final ReviewModelBindings bindings;
    private final WorkspaceQueries workspaces;
    private final ReviewPlanner planner;
    private final ActingItems acting;

    sealed interface Admission {
        record Replay(UUID reviewId) implements Admission {}

        record Admitted(ItemRef item, boolean budgetAvailable) implements Admission {
            ReviewPlanner.Plan checkBudget(ReviewPlanner.Plan plan) {
                if (!budgetAvailable && plan.planned().stream().anyMatch(p -> p.reason() == null && p.needsModel()))
                    throw ReviewRequestRejected.budgetUnavailable();
                return plan;
            }
        }
    }

    /**
     * Why the workspace itself refuses every request for a review of an item, whoever asks and whoever wrote the item.
     * The caller asks before its pin: the pin of a document or a thread already fails for a writer who chose No AI, and
     * the answer must not depend on a person's choice (ADR 0125 decision 1).
     *
     * @throws ReviewRequestRejected when no practice can run without the missing review model
     */
    Optional<ReviewRequestReason> refusalOfTheWorkspace(long workspaceId) {
        var workspace = workspaces.findById(workspaceId).orElseThrow();
        requireReadyModel(workspace, ReviewOrigin.REQUEST);
        return gate.refusal(workspace, ReviewOrigin.REQUEST).map(GateDecision.Skip::eventReason);
    }

    /** What the gate refuses comes first, because a ready model would not change it. */
    private void requireReadyModel(ReviewWorkspace workspace, ReviewOrigin origin) {
        if (gate.refusal(workspace, origin).isEmpty()
                && bindings.noModelReady(workspace.id())
                && !planner.hasProgramPractice(workspace.id())) throw ReviewRequestRejected.modelUnavailable();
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
        // A trial writes nothing to the work, so it can read either import. Under the workspace lock, a change of the
        // connection that acts comes before or after this check, and a review that started keeps its connection.
        if (request.kind() != ReviewKind.TRIAL
                && acting.of(request.workspaceId(), request.itemId())
                        .filter(item -> item == request.itemId())
                        .isEmpty())
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                    ReviewRefusal.OTHER_CONNECTION,
                    ReviewRequestReason.CONCURRENT_DUPLICATE);
        // A trial can name a draft. Only its plan knows whether the pinned version needs a model.
        if (request.kind() == ReviewKind.ITEM) requireReadyModel(workspace, request.origin());
        if (request.origin() == ReviewOrigin.REQUEST && request.kind() == ReviewKind.ITEM) {
            long requester = Objects.requireNonNull(request.requestedById());
            boolean board = items.find(request.workspaceId(), request.itemId())
                    .filter(item -> item.kind().isCapturedWork())
                    .isPresent();
            // Only BoardReviewRequestService asks for a board review, after it checked the member and the version. Any
            // other request for a board is answered as for unknown work.
            if (board && request.audience() != ReviewAudience.BOARD)
                throw new EntityNotFoundException("Item", Long.toString(request.itemId()));
            // One review of each version and set of practices replaces the cooldown and the duplicate check. The
            // plan refuses what the requester's own AI choice does not allow, with a reason they can read.
            if (board) {
                if (policy.quotaExhausted(request.workspaceId(), requester))
                    throw new ReviewRequestRejected(
                            ReviewRequestRejected.Reason.REQUESTER_QUOTA_EXHAUSTED,
                            OWN_QUOTA_EXHAUSTED,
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
            var cap = request.budgetUsd();
            if (cap == null || cap.signum() <= 0) throw ReviewRequestRejected.budgetUnavailable();
        }
        boolean available = budget.canRequest(request.workspaceId(), request.kind(), request.budgetUsd());
        if (!available
                && (request.kind() == ReviewKind.SCAN || request.kind() == ReviewKind.ITEM)
                && !planner.hasProgramPractice(request.workspaceId())) throw ReviewRequestRejected.budgetUnavailable();
        return new Admission.Admitted(items.require(request.workspaceId(), request.itemId()), available);
    }

    /**
     * Refuses as a member's request for {@code pinned} would refuse now, and records nothing. It reads only what is
     * stored, so a hold on the commits or a model that is no longer ready can still refuse the request itself.
     */
    void requireAdmissible(ReviewRequest request, ItemSnapshot pinned) {
        var workspace = workspaces.findById(request.workspaceId()).orElseThrow();
        boolean budgetAvailable =
                !(admit(request, workspace) instanceof Admission.Admitted admitted) || admitted.budgetAvailable();
        switch (gate.evaluate(workspace, pinned, request.origin(), Set.of(), Set.of(), request.practiceIds())) {
            case GateDecision.Skip skip ->
                throw new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.NO_PRACTICE, skip.eventReason());
            case GateDecision.Run run ->
                planner.requireReviewable(
                        workspace,
                        pinned,
                        run.matchedPractices(),
                        Objects.requireNonNull(request.requestedById()),
                        budgetAvailable);
        }
    }

    private static ReviewRequestRejected replayConflict(Review prior, ReviewKind kind) {
        if (kind == ReviewKind.TRIAL) return ReviewRequestRejected.trialRefused(TrialRefusal.REQUEST_CONFLICT);
        var refusal = new ReviewRequestRejected(
                ReviewRequestRejected.Reason.REQUEST_CONFLICT, "This request key has a different body.");
        if (prior.getKind() == ReviewKind.SCAN) refusal.getBody().setProperty("reviewId", prior.getId());
        return refusal;
    }
}
