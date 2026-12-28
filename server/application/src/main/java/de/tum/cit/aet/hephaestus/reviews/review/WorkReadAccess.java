package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.work.registry.ScanScopes;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Whether an admin may read the repository of reviewed work on its provider. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class WorkReadAccess {
    private final ProductItemQuery items;
    private final ScanScopes scanScopes;
    private final RepositoryReadAccess repositories;

    /** A trial quotes the work it read. A saved trial stays on the routes of its case. */
    public boolean permitsInHistory(Review review, long accountId) {
        if (review.isSavedTrial()) return false;
        return !review.isTrialOfAnother(accountId) || permits(review.getWorkspaceId(), review.getItemId(), accountId);
    }

    /** Work that no repository holds, such as a team's board, has no reader list that could confirm the account. */
    public boolean permits(long workspaceId, long itemId, long accountId) {
        var item = items.findAlsoRemoved(workspaceId, itemId).orElse(null);
        if (item == null || !item.kind().isRepositoryWork()) return false;
        while (!scanScopes.contains(item.kind())) {
            var parent = item.parentId();
            item = parent == null
                    ? null
                    : items.findAlsoRemoved(workspaceId, parent).orElse(null);
            if (item == null) return false;
        }
        var repository = item.sourceId();
        return repository != null
                && !repositories
                        .confirmedForAll(workspaceId, Set.of(repository), () -> List.of(accountId))
                        .isEmpty();
    }
}
