package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewRepositoryTarget;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewRepositoryScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.IntSupplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WorkspaceReviewRepositories implements ReviewRepositoryScope {
    private final WorkspaceQueries workspaces;
    private final MonitoredRepositoryQuery monitored;

    public List<ReviewRepositoryTarget> selected(long workspaceId) {
        var indexed = monitored.repositories(workspaceId).values().stream()
                .collect(Collectors.toMap(ref -> ref.monitorId(), ref -> ref.repositoryItemId()));
        return workspaces.reviewRepositoryTargets(workspaceId).stream()
                .filter(target -> indexed.containsKey(target.repositoryMonitorId()))
                .map(target -> new ReviewRepositoryTarget(
                        Objects.requireNonNull(indexed.get(target.repositoryMonitorId())), target.baseBranches()))
                .sorted(Comparator.comparingLong(ReviewRepositoryTarget::repositoryItemId))
                .toList();
    }

    @Override
    public boolean hasInScope(long workspaceId) {
        var workspace = workspaces
                .findById(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", Long.toString(workspaceId)));
        return countInScope(
                        workspace.reviewSettings().reviewScopeRepositories(),
                        () -> workspaces.repositorySettings(workspaceId).size(),
                        () -> selected(workspaceId).size())
                > 0;
    }

    public static int countInScope(ReviewScopeMode mode, IntSupplier monitoredCount, IntSupplier selectedCount) {
        return switch (mode) {
            case ALL -> monitoredCount.getAsInt();
            case SELECTED -> selectedCount.getAsInt();
        };
    }
}
