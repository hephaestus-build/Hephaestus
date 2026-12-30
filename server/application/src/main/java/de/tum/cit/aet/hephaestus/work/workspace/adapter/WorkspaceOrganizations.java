package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceSyncStateRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional(readOnly = true)
class WorkspaceOrganizations implements WorkspaceRoots.Organizations {
    private final WorkspaceSyncStateRepository states;
    private final OwnerScope owners;

    @Override
    public Optional<Long> workspaceOf(long organizationId) {
        return states.workspaceOf(organizationId);
    }

    @Override
    public Map<Long, Long> linked(Map<Long, Long> connectionsByWorkspace) {
        if (connectionsByWorkspace.isEmpty()) return Map.of();
        Long[] ids = connectionsByWorkspace.keySet().toArray(Long[]::new);
        Long[] connections = Arrays.stream(ids).map(connectionsByWorkspace::get).toArray(Long[]::new);
        return states.linked(ids, connections).stream()
                .collect(Collectors.toMap(
                        WorkspaceSyncStateRepository.Link::workspaceId,
                        WorkspaceSyncStateRepository.Link::organizationId));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean link(long workspaceId, long connectionId, long organizationId) {
        owners.ofWorkspaceJob(workspaceId);
        return states.link(workspaceId, connectionId, organizationId) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void unlink(long workspaceId, long connectionId) {
        owners.ofWorkspaceJob(workspaceId);
        states.unlink(workspaceId, connectionId);
    }
}
