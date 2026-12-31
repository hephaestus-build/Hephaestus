package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.work.contract.RepositoryMonitorReplacement;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes join the caller's transaction and retain its lock on the workspace row. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ReviewRepositorySelection implements RepositoryMonitorReplacement {
    private final ReviewScopeRepositoryRepository targets;

    public Set<Long> selectedMonitors(long workspaceId, Set<Long> monitorIds) {
        return targets.findByWorkspaceId(workspaceId).stream()
                .map(ReviewScopeRepository::getRepositoryMonitorId)
                .filter(monitorIds::contains)
                .collect(Collectors.toUnmodifiableSet());
    }

    public List<ReviewRepositoryTarget> indexedTargets(long workspaceId, Map<Long, Long> indexed) {
        return targets.findByWorkspaceId(workspaceId).stream()
                .filter(target -> indexed.containsKey(target.getRepositoryMonitorId()))
                .collect(Collectors.toMap(
                        target -> Objects.requireNonNull(indexed.get(target.getRepositoryMonitorId())),
                        ReviewScopeRepository::getBaseBranches,
                        ReviewRepositorySelection::both))
                .entrySet()
                .stream()
                .map(target -> new ReviewRepositoryTarget(target.getKey(), target.getValue()))
                .sorted(Comparator.comparingLong(ReviewRepositoryTarget::repositoryItemId))
                .toList();
    }

    public void replace(long workspaceId, Map<Long, List<String>> requested) {
        var desired = new HashMap<>(requested);
        for (var target : targets.findByWorkspaceId(workspaceId)) {
            var branches = desired.remove(target.getRepositoryMonitorId());
            if (branches == null) targets.delete(target);
            else target.setBaseBranches(branches);
        }
        desired.forEach((id, branches) -> targets.save(new ReviewScopeRepository(workspaceId, id, branches)));
    }

    @Override
    public void beforeReplacement(long workspaceId, long fromMonitorId, long toMonitorId) {
        var carried = targets.findById(new ReviewScopeRepository.Key(workspaceId, fromMonitorId))
                .orElse(null);
        if (carried == null) return;
        var branches = targets.findById(new ReviewScopeRepository.Key(workspaceId, toMonitorId))
                .map(own -> both(own.getBaseBranches(), carried.getBaseBranches()))
                .orElse(carried.getBaseBranches());
        targets.delete(carried);
        targets.save(new ReviewScopeRepository(workspaceId, toMonitorId, branches));
    }

    /** No base branches means every branch. */
    static List<String> both(List<String> own, List<String> carried) {
        if (own.isEmpty() || carried.isEmpty()) return List.of();
        var branches = new LinkedHashSet<>(own);
        branches.addAll(carried);
        return List.copyOf(branches);
    }
}
