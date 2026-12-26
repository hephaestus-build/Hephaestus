package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFreshness;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.OccasionKind;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Steps 1 to 3 of an item's readiness edge: of the practices that an event review's occasions select, those that the
 * review measures now, given the item's earlier reviews and the currentness of its open results. A review with an
 * active or unsettled job is still in progress ({@code REVIEW_IN_PROGRESS}): it holds the edge for the practices that
 * it measures, and it does not close until that job settles.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewReadinessEdge {
    private final ReviewItemRepository memberships;
    private final OwedPractices owed;
    private final OffPracticeMilestones offMilestones;
    private final Clock clock;
    private final ItemEventService itemEvents;
    private final ItemDescriptorRegistry itemOptions;
    private final ResultRepository results;
    private final ResultFreshness freshness;
    private final ReviewRuntimeQuery runtime;
    private final PracticeVersions practiceVersions;

    /**
     * The currentness of the item's open results in the request's lineage, for an event review whose occasions a
     * continuing result can skip. A result that the locked step finds but this read did not judge is not current, so
     * its practice is measured: another lineage's current result never skips one.
     */
    Map<UUID, Currentness> currentness(ReviewRequest request, ItemSnapshot pinned) {
        if (request.origin() != ReviewOrigin.EVENT
                || request.occasions().stream()
                        .anyMatch(name -> itemOptions.occasion(pinned.item().kind(), name) == OccasionKind.MILESTONE))
            return Map.of();
        var claims =
                results.findByWorkspaceIdAndItemIdAndEndedAtIsNull(request.workspaceId(), request.itemId()).stream()
                        .filter(claim -> Objects.equals(claim.getLineageSetupId(), request.setupId()))
                        .toList();
        return freshness.states(request.workspaceId(), claims);
    }

    /**
     * Of the practices the occasions select, those to measure now. Occasions that all continue leave out a practice in
     * feedback mode Off that reviews at a milestone: it waits for that milestone and never follows a newer head. One
     * that this version still owes, such as for its checks or a spent deadline, finishes here. A practice that an
     * earlier review of the item still measures (queued, or running with an unsettled job) holds the whole window until
     * that review ends, so its occasions are never lost. An event review that never started holds a window of
     * occasions that join it whatever it lists. The window's edge has already replaced it if its sources moved
     * ({@link ItemEventReviewListener}), so one that still holds measures current sources, and its claim replaces it if
     * they move later. A continuing occasion leaves out every practice whose result is current; a milestone measures
     * them again.
     */
    List<PracticeFacts> pending(
            ItemSnapshot pinned,
            Set<ItemEventName> occasions,
            List<PracticeFacts> gated,
            Map<UUID, Currentness> currentness) {
        long workspaceId = pinned.item().workspaceId();
        long itemId = pinned.item().itemId();
        var kind = pinned.item().kind();
        var waiting = new HashSet<Long>();
        if (offMilestones.continuing(kind, occasions)) {
            waiting.addAll(offMilestones.waitingForAMilestone(workspaceId, kind, gated));
            waiting.removeAll(
                    owed.atVersion(workspaceId, itemId, pinned.version().value(), ReviewWithholdings.CARRIED));
        }
        var selected = gated.stream().filter(p -> !waiting.contains(p.id())).toList();
        var selectedIds = selected.stream().map(PracticeFacts::id).collect(Collectors.toSet());
        // Starting a review commits before its job is enqueued, so a running review with no job yet still measures.
        // One that never got a job stops holding the window one cap after it started.
        Instant enqueuedBy = clock.instant().minus(itemEvents.quietWindowCap(kind));
        // An event review that never started holds a window whatever it lists: the edge replaced it already if its
        // sources moved, and otherwise its claim replaces it once they move. Only an occasion that joins a window can
        // replace it.
        boolean replaceable = occasions.stream()
                .allMatch(name -> itemOptions.occasion(kind, name).joinsWindow());
        boolean measured = memberships.listedPractices(workspaceId, itemId).stream()
                .anyMatch(listed -> (replaceable
                                && listed.getStatus().equals(ReviewStatus.QUEUED.name())
                                && listed.getStartedAt() == null
                                && listed.getOrigin().equals(ReviewOrigin.EVENT.name()))
                        || (selectedIds.contains(listed.getPracticeId())
                                && (listed.getStatus().equals(ReviewStatus.QUEUED.name())
                                        || hasUnsettledInvocation(workspaceId, listed.getReviewId())
                                        || listed.getStartedAt() == null
                                        || listed.getStartedAt().isAfter(enqueuedBy))));
        if (measured)
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.REQUEST_CONFLICT,
                    "An earlier review of this item still measures a selected practice.",
                    ReviewRequestReason.REVIEW_IN_PROGRESS);
        if (selected.isEmpty() && !waiting.isEmpty())
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                    ReviewRefusal.FEEDBACK_MODE_OFF,
                    ReviewRequestReason.FEEDBACK_MODE_OFF);
        if (occasions.stream().anyMatch(name -> itemOptions.occasion(kind, name) == OccasionKind.MILESTONE))
            return selected;
        var current = results.findByWorkspaceIdAndItemIdAndEndedAtIsNull(workspaceId, itemId).stream()
                .filter(result ->
                        currentness.get(result.getId()) == Currentness.CURRENT && result.getPracticeVersionId() != null)
                .toList();
        // A current result of a version that asks for the same review still answers the current version.
        var reviewed = practiceVersions
                .reviewKeys(
                        workspaceId, current.stream().map(Result::getPracticeId).collect(Collectors.toSet()))
                .alike(current.stream()
                        .map(result -> Objects.requireNonNull(result.getPracticeVersionId()))
                        .collect(Collectors.toSet()));
        var pending = selected.stream()
                .filter(p -> !reviewed.contains(p.current().id()))
                .toList();
        if (pending.isEmpty())
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                    ReviewRefusal.ALREADY_CURRENT,
                    ReviewRequestReason.ALREADY_CURRENT);
        return pending;
    }

    boolean hasUnsettledInvocation(long workspaceId, UUID reviewId) {
        return !runtime.activeJobIds(workspaceId, reviewId).isEmpty()
                || !runtime.unsettledJobIds(workspaceId, reviewId).isEmpty();
    }
}
