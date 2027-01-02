package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
class WorkspacesAdapter implements Workspaces {
    private final WorkspaceRepository workspaces;

    @Override
    public Optional<WorkspaceFacts> find(long workspaceId) {
        return workspaces.findFactsByIds(List.of(workspaceId)).stream()
                .findFirst()
                .map(WorkspacesAdapter::facts);
    }

    @Override
    public Map<Long, WorkspaceFacts> findAll(Collection<Long> workspaceIds) {
        if (workspaceIds.isEmpty()) return Map.of();
        return workspaces.findFactsByIds(workspaceIds).stream()
                .collect(Collectors.toMap(WorkspaceRepository.Facts::id, WorkspacesAdapter::facts));
    }

    @Override
    public List<WorkspaceFacts> active() {
        return workspaces.findFactsByStatus(Workspace.WorkspaceStatus.ACTIVE).stream()
                .map(WorkspacesAdapter::facts)
                .toList();
    }

    private static WorkspaceFacts facts(WorkspaceRepository.Facts row) {
        return new WorkspaceFacts(
                row.id(),
                row.slug(),
                row.displayName(),
                row.kind() == WorkspaceKind.PERSONAL,
                switch (row.status()) {
                    case ACTIVE -> WorkspaceFacts.State.ACTIVE;
                    case SUSPENDED -> WorkspaceFacts.State.SUSPENDED;
                    case PURGED -> WorkspaceFacts.State.PURGED;
                });
    }

    @Override
    public List<Long> allIds() {
        return workspaces.findIds().stream().sorted().toList();
    }

    @Override
    public List<Long> idsOfOrganization() {
        return workspaces.findIdsOfOrganization();
    }

    @Override
    public Optional<Long> personalId(long accountId) {
        return workspaces.findPersonalSpaceId(accountId);
    }
}
