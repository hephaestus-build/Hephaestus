package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OccasionKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowInUse;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Of the Workflows that the occasions of an event start, those that review the item now, given its earlier Reviews. A
 * Review with an open run is still in progress ({@code REVIEW_IN_PROGRESS}): it holds the occasions of its Workflows
 * until it ends, so none of them is lost.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewReadinessEdge {
    private final ReviewWorkflows reviewed;
    private final Clock clock;
    private final ReviewWindows windows;
    private final ItemDescriptorRegistry itemOptions;
    private final ReviewRuntimeQuery runtime;

    /**
     * An event Review that never started holds a window of occasions that join it whatever its Workflows are. The edge
     * of the window has already replaced it if its sources moved ({@link ReviewOccasionWorker}), so one that still
     * holds reads current sources. A milestone asks every Workflow. Another occasion leaves out each Workflow whose
     * newest answer comes from a Review that began after the event was recorded, because that Review read its effect.
     */
    List<WorkflowInUse> pending(
            ItemSnapshot pinned, Set<ItemEventName> occasions, List<WorkflowInUse> gated, Instant recordedAt) {
        long workspaceId = pinned.item().workspaceId();
        long itemId = pinned.item().itemId();
        var kind = pinned.item().kind();
        var keys = gated.stream().map(WorkflowInUse::key).collect(Collectors.toSet());
        // Starting a review commits before its run is queued, so a running review with no run yet still answers.
        // One that never got a run stops holding the window one cap after it started.
        Instant enqueuedBy = clock.instant().minus(windows.quietWindowCap(kind));
        boolean replaceable = occasions.stream()
                .allMatch(name -> itemOptions.occasion(kind, name).joinsWindow());
        boolean held = reviewed.waiting(workspaceId, itemId).stream().anyMatch(waiting -> {
            var started = waiting.startedAt();
            if (replaceable && waiting.queued() && started == null && waiting.byEvent()) return true;
            return keys.contains(waiting.key())
                    && (waiting.queued()
                            || started == null
                            || started.isAfter(enqueuedBy)
                            || hasOpenRun(workspaceId, waiting.reviewId()));
        });
        if (held)
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.REQUEST_CONFLICT,
                    "An earlier review of this item still answers a selected Workflow.",
                    ReviewRequestReason.REVIEW_IN_PROGRESS);
        if (occasions.stream().anyMatch(name -> itemOptions.occasion(kind, name) == OccasionKind.MILESTONE))
            return gated;
        var current = reviewed.newestAnswered(workspaceId, itemId).stream()
                .filter(answered -> answered.startedAt().isAfter(recordedAt))
                .map(ReviewWorkflows.Answered::versionId)
                .collect(Collectors.toSet());
        var pending = gated.stream()
                .filter(workflow -> !current.contains(workflow.versionId()))
                .toList();
        if (pending.isEmpty())
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                    ReviewRefusal.ALREADY_CURRENT,
                    ReviewRequestReason.ALREADY_CURRENT);
        return pending;
    }

    boolean hasOpenRun(long workspaceId, UUID reviewId) {
        return !runtime.activeJobIds(workspaceId, reviewId).isEmpty();
    }
}
