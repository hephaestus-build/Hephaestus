package de.tum.cit.aet.hephaestus.reviews.runs.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemActions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRequestService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Whether the reader can request a review of the item, by the check that the request itself makes. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewItemActions implements ItemActions {
    static final String REQUEST_REVIEW = "REQUEST_REVIEW";

    private final ProductItemQuery items;
    private final ReviewRequestService requests;

    /** A board has no such action: a person asks for the review of one version of it, on the page of that version. */
    @Override
    public List<ItemAction> forReader(long workspaceId, long accountId, long itemId) {
        var item = items.require(workspaceId, itemId);
        if (item.kind().isCapturedWork()) return List.of();
        var refusal = requests.refusal(item, accountId).orElse(null);
        return List.of(new ItemAction(REQUEST_REVIEW, refusal == null, refusal));
    }
}
