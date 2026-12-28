package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.CaseAccess.Access;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppression;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** What the source of a saved case permits now, whoever asks. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CaseSource {
    private final DiscussionEntries entries;
    private final ProductItemQuery items;
    private final List<ItemSourceAccess> permissions;
    private final SourceSuppressions suppressions;

    /** {@code AVAILABLE} says nothing about the reader. {@link CaseAccess} decides that. */
    Access check(ItemRef item, long sourceId, CaseAccess.Dependencies deps) {
        var suppression = suppressions.cause(item.workspaceId(), deps.kind(), sourceId);
        if (suppression == SourceSuppression.PERSON_RESTRICTED) return Access.ENDED;
        // A paused connection can still lose a comment in the provider mirror.
        if (!entries.present(item, deps.discussion()).equals(deps.discussion())) return Access.DISCUSSION_CHANGED;
        if (suppression == SourceSuppression.ATTRIBUTION_UNKNOWN || items.toolPaused(item) || items.refusedForNow(item))
            return Access.PAUSED;
        var source = permissions.stream()
                .filter(p -> p.kinds().contains(item.kind()))
                .toList();
        if (source.size() != 1 || !source.getFirst().permits(item, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
            return Access.ENDED;
        return Access.AVAILABLE;
    }
}
