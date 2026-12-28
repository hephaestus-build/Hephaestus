package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.CaseAccess.Access;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries;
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
        var suppression = suppressions.cause(item.workspaceId(), deps.kind(), sourceId);
        if (suppression == SourceSuppression.PERSON_RESTRICTED) return Access.ENDED;
        // A paused connection can still lose a comment in the provider mirror.
        var present = discussions.stream()
                .filter(stored -> stored.kinds().contains(item.kind()))
                .flatMap(stored -> stored.present(item, deps.discussion()).stream())
                .collect(Collectors.toSet());
        if (!present.equals(deps.discussion())) return Access.DISCUSSION_CHANGED;
        if (suppression == SourceSuppression.ATTRIBUTION_UNKNOWN) return Access.PAUSED;
        return permission(item, true);
    }

    /** A trial of a pinned tree skips freshness checks. Ordinary reviews check their sources at practice start. */
    Access live(Review review) {
        var kind = new ItemKind(review.getItemKind());
        if (kind.isCapturedWork()
                || (kind.isRepositoryWork() && (review.getKind() != ReviewKind.TRIAL || !items.isScanScope(kind))))
            return Access.AVAILABLE;
        return items.find(review.getWorkspaceId(), review.getItemId())
                .map(item -> permission(item, review.getKind() == ReviewKind.TRIAL))
                .orElse(Access.ENDED);
    }

    private Access permission(ItemRef item, boolean trial) {
        if (items.toolPaused(item)) return Access.PAUSED;
        if (!trial) return Access.AVAILABLE;
        if (items.refusedForNow(item)) return Access.PAUSED;
        var source = permissions.stream()
                .filter(p -> p.kinds().contains(item.kind()))
                .toList();
        if (source.size() != 1 || !source.getFirst().permits(item, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
            return Access.ENDED;
        return Access.AVAILABLE;
    }
}
