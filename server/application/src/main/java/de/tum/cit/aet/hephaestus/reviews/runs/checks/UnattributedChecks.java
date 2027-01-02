package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.StoredWorkReads;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemCustody;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The checks of other developers that an erasure takes because nothing tells whether they hold the person's change.
 * Their copy record is from before it told who made the change, and the person is an author or a co-author of a
 * stored commit of their work. Citations alone cannot rule out that the check read the change.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class UnattributedChecks {
    private final StoredWorkReads stored;
    private final CheckRepository checks;
    private final ReviewItemRepository assignments;
    private final ReviewItemCustody custodies;
    /** Migrated history is not among them: an erasure clears its text and keeps the rest. */
    @Transactional(readOnly = true)
    public Set<UUID> of(PersonScope person) {
        Set<UUID> found = new HashSet<>();
        for (var owner : stored.contributors())
            owner.itemsPartlyWrittenBy(person).forEach((workspaceId, items) -> {
                for (var chunk : CheckSourceAuthorization.chunks(List.copyOf(items)))
                    for (var ids : CheckSourceAuthorization.chunks(checks.findIdsOfItems(workspaceId, chunk)))
                        found.addAll(withoutMakers(workspaceId, ids));
            });
        return Set.copyOf(found);
    }

    /** Those whose review items do not all tell who made the change, or that have none. */
    private List<UUID> withoutMakers(long workspaceId, List<UUID> ids) {
        var rows = checks.findByWorkspaceIdAndIdIn(workspaceId, ids);
        var members = assignments.findByWorkspaceIdAndReviewIdIn(
                workspaceId, rows.stream().map(r -> r.getReviewId()).distinct().toList());
        var custody = custodies.custodies(workspaceId, members);
        return rows.stream()
                .filter(r -> {
                    var retained = custody.get(new ReviewItem.Id(r.getReviewId(), r.getPracticeId(), r.getItemId()));
                    return retained == null || !retained.tellsWhoMadeTheChange();
                })
                .map(r -> r.getId())
                .toList();
    }
}
