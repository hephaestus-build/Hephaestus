package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.dto.LastChangeReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.LastChangeReviewDTO.ChangeReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@ConditionalOnServerRole
@NamedInterface(name = "review", propagate = false)
public class ChangeReviews {
    private final LastChangeReviewRepository changes;
    private final ReviewRequestTransactions transactions;
    private final ProductReferenceQuery references;
    private final OpenableItems access;

    @Transactional(propagation = Propagation.NEVER)
    public LastChangeReviewDTO last(long workspaceId, long connectionId, long accountId) {
        var row = transactions
                .readOfWorkspace(workspaceId, () -> changes.last(workspaceId, connectionId))
                .orElse(null);
        if (row == null) return new LastChangeReviewDTO(null);
        var ids = List.of(row.itemId());
        var opening = access.open(workspaceId, accountId, ids);
        if (!opening.items().contains(row.itemId())) return new LastChangeReviewDTO(null);
        var item = references.items(workspaceId, ids).get(row.itemId());
        if (item == null
                || item.removedAt() != null
                || !(item.reference() instanceof ProviderReference.Visible visible)
                || !"AVAILABLE".equals(visible.availability())
                || !opening.recheck().contains(row.itemId())) return new LastChangeReviewDTO(null);
        var reason = ChangeReviewReason.of(row);
        return new LastChangeReviewDTO(new ChangeReviewDTO(
                row.itemId(),
                visible.title() == null ? visible.noun().one() : visible.title(),
                visible.url(),
                row.seenAt(),
                new ItemEventName(row.event()).common(),
                row.reviewId(),
                row.status() == null ? null : ReviewStatus.valueOf(row.status()),
                reason,
                reason == null ? null : reason.explanation()));
    }
}
