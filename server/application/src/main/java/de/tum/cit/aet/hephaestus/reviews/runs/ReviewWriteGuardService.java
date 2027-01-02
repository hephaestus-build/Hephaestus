package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWriteGuard;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewWriteGuardService implements ReviewWriteGuard {
    private final ReviewRepository reviews;
    private final ItemIndexService items;
    private final SubmittedVersions versions;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdsEndedVersion(long workspaceId, UUID reviewId) {
        // A review that is gone is refused by the lock that follows.
        var facts = reviews.findVersionFacts(workspaceId, reviewId).orElse(null);
        if (facts == null) return false;
        var item = items.find(workspaceId, facts.itemId())
                .map(ItemIndexService.IndexedItem::ref)
                .orElse(null);
        boolean submitted = facts.versionKind() == ReviewVersionKind.SUBMITTED_VERSION;
        // Either mark makes it submitted work: a review of a submitted item that says it reads something else stores
        // nothing.
        if (!submitted && (item == null || !item.kind().isCapturedWork())) return false;
        var version = submitted && item != null
                ? SubmittedVersions.Ref.of(
                        items.submissionId(workspaceId, item.itemId()).orElse(null), facts.itemVersion())
                : null;
        return version == null || versions.hold(workspaceId, version) != SubmittedVersions.State.AVAILABLE;
    }
}
