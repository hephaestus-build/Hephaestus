package de.tum.cit.aet.hephaestus.reviews.requests;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes join the caller's transaction and retain its lock on the workspace row. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ReviewRepositorySelection {
    private final ReviewScopeRepositoryRepository targets;

    /** The choices whose repository is one of the given repository items. */
    public List<ReviewRepositoryTarget> among(long workspaceId, Collection<Long> repositoryItemIds) {
        return targets.findByWorkspaceId(workspaceId).stream()
                .filter(target -> repositoryItemIds.contains(target.getItemId()))
                .map(target -> new ReviewRepositoryTarget(target.getItemId(), target.getBaseBranches()))
                .sorted(Comparator.comparingLong(ReviewRepositoryTarget::repositoryItemId))
                .toList();
    }

    public void replace(long workspaceId, Map<Long, List<String>> requested) {
        var desired = new HashMap<>(requested);
        for (var target : targets.findByWorkspaceId(workspaceId)) {
            var branches = desired.remove(target.getItemId());
            if (branches == null) targets.delete(target);
            else target.setBaseBranches(branches);
        }
        desired.forEach((id, branches) -> targets.save(new ReviewScopeRepository(workspaceId, id, branches)));
    }
}
