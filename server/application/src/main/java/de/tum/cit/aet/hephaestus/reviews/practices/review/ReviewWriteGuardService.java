package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.core.exception.InvalidInputException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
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
    public void lock(long workspaceId, UUID reviewId) {
        if (reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).isEmpty())
            throw new InvalidInputException("The review does not belong to this workspace.");
    }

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
        // Either mark makes it team work: a review of a team item that says it reads something else stores nothing.
        if (!submitted && (item == null || !item.kind().isTeamWork())) return false;
        var version = submitted && item != null ? SubmittedVersions.Ref.of(item.sourceId(), facts.itemVersion()) : null;
        return version == null || versions.hold(workspaceId, version) != SubmittedVersions.State.AVAILABLE;
    }
}
