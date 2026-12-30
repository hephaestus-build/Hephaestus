package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.CaseAccess.Access;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs.State;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppression;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** What the source permits now, for live work and saved cases. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CaseSource {
    private final List<DiscussionEntries> discussions;
    private final ProductItemQuery items;
    private final List<ItemSourceAccess> permissions;
    private final SourceSuppressions suppressions;

    /** {@code AVAILABLE} says nothing about the reader. {@link CaseAccess} decides that. */
    Access check(ItemRef item, long sourceId, CaseAccess.Dependencies deps) {
        var suppression = item.kind().isDocument()
                ? suppressions.document(item)
                : suppressions.cause(item.workspaceId(), deps.kind(), sourceId);
        if (suppression == SourceSuppression.PERSON_RESTRICTED) return Access.ENDED;
        // A paused connection can still lose a comment in the provider mirror.
        var present = discussions.stream()
                .filter(stored -> stored.kinds().contains(item.kind()))
                .flatMap(stored -> stored.present(item, deps.discussion()).stream())
                .collect(Collectors.toSet());
        if (!present.equals(deps.discussion())) return Access.DISCUSSION_CHANGED;
        if (suppression == SourceSuppression.ATTRIBUTION_UNKNOWN) return Access.PAUSED;
        if (items.toolPaused(item) || items.refusedForNow(item)) return Access.PAUSED;
        return permits(item) ? Access.AVAILABLE : Access.ENDED;
    }

    /** A trial of a pinned tree skips freshness checks. Ordinary reviews check their sources at practice start. */
    State live(Review review) {
        var kind = new ItemKind(review.getItemKind());
        if (kind.isCapturedWork()
                || (kind.isRepositoryWork() && (review.getKind() != ReviewKind.TRIAL || !items.isScanScope(kind))))
            return State.READY;
        var item = items.find(review.getWorkspaceId(), review.getItemId()).orElse(null);
        if (item == null) return State.GONE;
        if (items.toolPaused(item)) return State.LIVE_PAUSED;
        if (review.getKind() != ReviewKind.TRIAL) return State.READY;
        if (items.refusedForNow(item)) return State.REFUSED;
        return permits(item) ? State.READY : State.GONE;
    }

    private boolean permits(ItemRef item) {
        return ItemSourceAccess.owner(permissions, item)
                .filter(source -> source.permits(item, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isPresent();
    }
}
