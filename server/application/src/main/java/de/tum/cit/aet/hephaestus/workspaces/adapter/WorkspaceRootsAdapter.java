package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class WorkspaceRootsAdapter implements WorkspaceRoots, WorkspaceLookup, WorkspaceLocks {
    @PersistenceContext
    private @Nullable EntityManager entityManager;

    private final WorkspaceRepository workspaces;
    private final MembershipService memberships;

    @Override
    @Transactional(readOnly = true)
    public Optional<Workspace> find(long workspaceId) {
        return teamWorkspace(workspaceId);
    }

    private Optional<Workspace> teamWorkspace(long workspaceId) {
        return workspaces.findById(workspaceId).filter(workspace -> !workspace.isPersonal());
    }

    @Override
    public Optional<SyncedWorkspace> refreshTeam(long workspaceId) {
        return teamWorkspace(workspaceId).map(workspace -> {
            Objects.requireNonNull(entityManager).refresh(workspace);
            return SyncedWorkspacesAdapter.synced(workspace);
        });
    }

    @Override
    @Transactional(readOnly = true)
    public List<WorkspaceContext> activeContexts() {
        return workspaces.findByStatusAndKind(Workspace.WorkspaceStatus.ACTIVE, WorkspaceKind.TEAM).stream()
                .map(workspace -> WorkspaceContext.fromWorkspace(workspace, null, null))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SyncedWorkspace> findBySlug(String slug) {
        return workspaces.findByWorkspaceSlug(slug).map(SyncedWorkspacesAdapter::synced);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SyncedWorkspace> findByOrganization(long organizationId) {
        return workspaces
                .findByOrganizationId(organizationId)
                .filter(workspace -> !workspace.isPersonal())
                .map(SyncedWorkspacesAdapter::synced);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncedWorkspace> findByAccountLogin(String accountLogin) {
        return workspaces.findAllByAccountLoginIgnoreCase(accountLogin).stream()
                .map(SyncedWorkspacesAdapter::synced)
                .toList();
    }
}
