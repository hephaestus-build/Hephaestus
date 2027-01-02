package de.tum.cit.aet.hephaestus.evaluation.cases;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.StoredWorkReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppression;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.evaluation.cases.CaseAccess.Access;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** What the source permits now, for saved cases. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CaseSource {
    private final List<DiscussionEntries> discussions;
    private final ProductItemQuery items;
    private final StoredWorkReads stored;
    private final SourceSuppressions suppressions;

    /** {@code AVAILABLE} says nothing about the reader. {@link CaseAccess} decides that. */
    Access check(ItemRef item, CaseAccess.Dependencies deps) {
        if (!item.kind().value().equals(deps.kind())) return Access.PAUSED;
        var suppression = suppressions.cause(item);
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

    private boolean permits(ItemRef item) {
        return stored.permissions(item)
                .filter(source -> source.permits(item, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isPresent();
    }
}
