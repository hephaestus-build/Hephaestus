package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepository;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCommands;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class WorkspaceCommandsAdapter implements WorkspaceCommands {
    private final ReviewScopeRepositoryRepository targets;

    @Override
    public void replaceReviewScope(long workspaceId, Map<Long, List<String>> requested) {
        var desired = new HashMap<>(requested);
        for (var target : targets.findByWorkspaceId(workspaceId)) {
            var branches = desired.remove(target.getRepositoryMonitorId());
            if (branches == null) targets.delete(target);
            else target.setBaseBranches(branches);
        }
        desired.forEach((id, branches) -> targets.save(new ReviewScopeRepository(workspaceId, id, branches)));
    }

    @Override
    public void carryReviewScope(long workspaceId, long fromMonitorId, long toMonitorId) {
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
    private static List<String> both(List<String> own, List<String> carried) {
        if (own.isEmpty() || carried.isEmpty()) return List.of();
        var branches = new LinkedHashSet<>(own);
        branches.addAll(carried);
        return List.copyOf(branches);
    }
}
