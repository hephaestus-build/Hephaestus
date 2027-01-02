package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.history.dto.LastChangeReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.LastChangeReviewDTO.ChangeReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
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
    private final ItemDescriptorRegistry descriptors;
    private final IntegrationManifestRegistry manifests;

    List<String> providerKinds() {
        return descriptors.all().stream()
                .filter(ItemDescriptor::reviewable)
                .filter(descriptor -> manifests
                        .kind(descriptor.kind())
                        .filter(kind -> kind.events().values().stream().anyMatch(event -> !event.byClock()))
                        .isPresent())
                .map(descriptor -> descriptor.kind().value())
                .toList();
    }

    @Transactional(propagation = Propagation.NEVER)
    public LastChangeReviewDTO last(long workspaceId, long connectionId, long accountId) {
        var kinds = providerKinds();
        if (kinds.isEmpty()) return new LastChangeReviewDTO(null);
        var row = transactions
                .readOfWorkspace(workspaceId, () -> changes.last(workspaceId, connectionId, kinds))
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
                row.event(),
                row.reviewId(),
                row.status() == null ? null : ReviewStatus.valueOf(row.status()),
                reason,
                reason == null ? null : reason.explanation()));
    }
}
