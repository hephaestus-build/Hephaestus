package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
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
        return ended(workspaceId, reviewId, version -> versions.hold(workspaceId, version));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean versionEnded(long workspaceId, UUID reviewId) {
        return ended(
                workspaceId,
                reviewId,
                version -> versions.states(workspaceId, List.of(version))
                        .getOrDefault(version, SubmittedVersions.State.UNKNOWN));
    }

    private boolean ended(
            long workspaceId, UUID reviewId, Function<SubmittedVersions.Ref, SubmittedVersions.State> state) {
        // A review that is gone is refused by the lock that follows.
        var facts = reviews.findVersionFacts(workspaceId, reviewId).orElse(null);
        if (facts == null) return false;
        var item = items.find(workspaceId, facts.itemId())
                .map(ItemIndexService.IndexedItem::ref)
                .orElse(null);
        boolean submitted = facts.versionKind() == ReviewVersionKind.SUBMITTED_VERSION;
        // Either mark makes it submitted work: a review of a submitted item that says it reads something else stores
        // nothing.
        if (!submitted && (item == null || !item.kind().isSubmittedWork())) return false;
        var version = submitted && item != null ? SubmittedVersions.Ref.of(item.sourceId(), facts.itemVersion()) : null;
        return version == null || state.apply(version) != SubmittedVersions.State.AVAILABLE;
    }
}
