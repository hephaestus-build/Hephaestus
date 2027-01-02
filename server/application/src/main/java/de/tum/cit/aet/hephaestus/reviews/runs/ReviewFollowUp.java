package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.queries.ItemEventService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The one follow-up of a version whose reviews left Workflows without an answer, inside the caller's locked transaction. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewFollowUp {
    private final ReviewRepository reviews;
    private final OwedWorkflows owed;
    private final ProductItemQuery items;
    private final ItemIndexService itemLocks;
    private final ItemEventService itemEvents;
    private final ReviewOccasions occasions;

    /**
     * The last review of a version to end, with no occasion of that version still waiting, asks for one follow-up
     * occasion of its item at that version when the version still owes Workflows: their newest review withheld them
     * because the sources moved, they never ran, or a newer review took them over and ended without an answer. No
     * provider event would start them before the work changes. A cancellation decides nothing about a Workflow, so
     * the review before it does. The occasion selects nothing itself, so its readiness edge runs only the carried
     * Workflows, and it reads the newest event occasion of the version, under that occasion's expiry. An occasion is
     * unique per item, name and version, so a version gets one follow-up: a Workflow that does not fit again stays
     * carried until a real event. A version with no event review, or whose work moved on, asks for none.
     */
    void askIfOwed(Review review) {
        var version = review.getItemVersion();
        // A trial measures nothing for the work, so it owes nothing and decides no follow-up.
        if (review.getKind() != ReviewKind.ITEM || version == null) return;
        // An erasure asks for nothing new, and its transaction cannot read the Workflows of the workspace.
        if (review.getStopReason() == ReviewStopReason.PERSON_DATA_ERASED) return;
        long workspace = review.getWorkspaceId();
        long itemId = review.getItemId();
        // The item lock orders the ends of the version's reviews, so exactly the last one sees that none is open.
        itemLocks.lock(workspace, itemId);
        reviews.flush();
        // A review still open, or an occasion still waiting, at this version ends later and decides then.
        if (reviews.existsOtherOpenReviewAtVersion(workspace, itemId, version, review.getId())
                || occasions.pendingAt(workspace, itemId, version)
                || owed.atVersion(workspace, itemId, version, ReviewWithholdings.FOLLOW_UP)
                        .isEmpty()) return;
        var occasion =
                reviews.newestEventOccasionAtVersion(workspace, itemId, version).orElse(null);
        if (occasion == null
                || !(items.currentWorkVersion(workspace, itemId)
                        instanceof ProductItemQuery.CurrentWorkVersion.Known(String current))
                || !current.equals(version)) return;
        var item = items.find(workspace, itemId).orElse(null);
        if (item == null) return;
        itemEvents.record(new ItemEventInput(
                workspace,
                item.itemId(),
                ItemEventName.carried(item.kind()),
                version,
                null,
                null,
                FoundBy.SCHEDULE,
                null,
                null,
                null,
                ItemEventService.carriedFrom(occasion),
                null));
    }
}
