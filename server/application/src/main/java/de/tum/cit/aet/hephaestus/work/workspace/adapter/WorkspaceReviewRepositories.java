package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorQuery;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewRepositoryTarget;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewRepositoryScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewScopeModes;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WorkspaceReviewRepositories implements ReviewRepositoryScope {
    private final WorkspaceQueries workspaces;
    private final ReviewScopeModes scope;
    private final MonitoredRepositoryQuery monitored;
    private final RepositoryMonitorQuery monitors;
    private final WorkspaceSourceConnection connections;

    @Override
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

    /** Whether the workspace has no active GitHub or GitLab connection, or no monitored repository in review scope. */
    public boolean setupOpen(long workspaceId) {
        return connections.activeKind(workspaceId).isEmpty() || !hasInScope(workspaceId);
    }

    private boolean hasInScope(long workspaceId) {
        var modes = scope.modes(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", Long.toString(workspaceId)));
        return ReviewRepositoryScope.countInScope(
                        modes.repositories(),
                        () -> monitors.repositorySettings(workspaceId).size(),
                        () -> selected(workspaceId).size())
                > 0;
    }
}
