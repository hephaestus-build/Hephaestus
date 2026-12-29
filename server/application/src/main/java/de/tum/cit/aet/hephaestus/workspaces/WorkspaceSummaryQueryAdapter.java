package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class WorkspaceSummaryQueryAdapter implements WorkspaceSummaryQuery {

    private final WorkspaceRepository workspaceRepository;

    WorkspaceSummaryQueryAdapter(WorkspaceRepository workspaceRepository) {
        this.workspaceRepository = workspaceRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkspaceSummary> findById(long workspaceId) {
        return workspaceRepository.findById(workspaceId).map(WorkspaceSummaryQueryAdapter::summary);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean exists(long workspaceId) {
        return workspaceRepository.existsById(workspaceId);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> findTeamIds(Collection<Long> workspaceIds) {
        if (workspaceIds.isEmpty()) return Set.of();
        return workspaceRepository.findAllById(workspaceIds).stream()
                .filter(workspace -> !workspace.isPersonal())
                .map(Workspace::getId)
                .collect(Collectors.toSet());
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, WorkspaceSummary> findAllByIds(Collection<Long> workspaceIds) {
        if (workspaceIds.isEmpty()) return Map.of();
        return workspaceRepository.findAllById(workspaceIds).stream()
                .map(WorkspaceSummaryQueryAdapter::summary)
                .collect(Collectors.toMap(WorkspaceSummary::id, summary -> summary));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> findActiveIdBySlug(String slug) {
        return workspaceRepository.findActiveIdBySlug(slug).map(WorkspaceIdData::id);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkspaceState> findState(long workspaceId) {
        return storedState(workspaceId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<WorkspaceState> findStateForUpdate(long workspaceId) {
        return workspaceRepository.findByIdForUpdate(workspaceId).flatMap(locked -> storedState(locked.getId()));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<WorkspaceState> findTeamStateForUpdate(String slug) {
        return workspaceRepository.findByWorkspaceSlugForUpdate(slug).flatMap(locked -> storedState(locked.getId()));
    }

    /**
     * Reads values, not the entity: a locking read returns the entity that the transaction read before the lock, with the
     * status of that time.
     */
    private Optional<WorkspaceState> storedState(long workspaceId) {
        return workspaceRepository.findListDataByIds(List.of(workspaceId)).stream()
                .findFirst()
                .map(row -> stateOf(row.id(), row.workspaceSlug(), row.status()));
    }

    private static WorkspaceState stateOf(long id, String slug, Workspace.WorkspaceStatus status) {
        return new WorkspaceState(id, slug, status.name(), status == Workspace.WorkspaceStatus.ACTIVE);
    }

    private static WorkspaceSummary summary(Workspace workspace) {
        return new WorkspaceSummary(workspace.getId(), workspace.getWorkspaceSlug(), workspace.getDisplayName());
    }
}
