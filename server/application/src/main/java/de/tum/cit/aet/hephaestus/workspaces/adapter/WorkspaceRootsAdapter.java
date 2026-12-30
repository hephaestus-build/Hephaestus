package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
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
import java.util.Collection;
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
    private final WorkspaceRoots.Organizations links;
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
            return synced(workspace);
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
        return workspaces.findByWorkspaceSlug(slug).map(this::synced);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SyncedWorkspace> findByOrganization(long organizationId) {
        return links.workspaceOf(organizationId)
                .flatMap(workspaces::findById)
                .filter(workspace -> !workspace.isPersonal())
                .map(this::synced);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncedWorkspace> findByAccountLogin(String accountLogin) {
        return SyncedWorkspacesAdapter.synced(workspaces.findAllByAccountLoginIgnoreCase(accountLogin), links);
    }

    @Override
    public Optional<SyncedWorkspace> lock(long workspaceId) {
        return workspaces.findByIdForUpdate(workspaceId).map(this::synced);
    }

    @Override
    public Optional<SyncedWorkspace> lockActive(long workspaceId) {
        return lock(workspaceId).filter(SyncedWorkspace::active);
    }

    @Override
    public WorkspaceRoots.LockedRoot beginConnection(long workspaceId) {
        return workspaces
                .findConnectableByIdForUpdate(workspaceId)
                .map(workspace -> new WorkspaceRoots.LockedRoot(workspace.getAccountType()))
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));
    }

    @Override
    public boolean holdActive(long workspaceId) {
        return workspaces
                .lockStatusForShare(workspaceId)
                .map(Workspace.WorkspaceStatus.ACTIVE.name()::equals)
                .orElse(false);
    }

    @Override
    public void holdForErasure(Collection<Long> workspaceIds) {
        if (!workspaceIds.isEmpty()) workspaces.lockIdsForShare(workspaceIds);
    }

    @Override
    public boolean holdMember(long workspaceId, long accountId) {
        return memberships.holdStandingMembership(workspaceId, accountId);
    }

    @Override
    public WorkspaceLocks.Hold tryHold(long workspaceId) {
        return hold(workspaces.lockStatusForShareOrSkip(workspaceId));
    }

    @Override
    public WorkspaceLocks.Hold tryHoldKey(long workspaceId) {
        return hold(workspaces.lockStatusForKeyShareOrSkip(workspaceId));
    }

    private static WorkspaceLocks.Hold hold(Optional<String> lockedStatus) {
        return lockedStatus
                .map(status -> Workspace.WorkspaceStatus.ACTIVE.name().equals(status)
                        ? WorkspaceLocks.Hold.ACTIVE
                        : WorkspaceLocks.Hold.INACTIVE)
                .orElse(WorkspaceLocks.Hold.BUSY);
    }

    @Override
    public void renameAccount(long workspaceId, long connectionId, String accountLogin) {
        var workspace = locked(workspaceId);
        Objects.requireNonNull(entityManager).refresh(workspace);
        if (!Objects.equals(workspace.getMembershipConnectionId(), connectionId)
                || accountLogin.equals(workspace.getAccountLogin())) return;
        workspace.setAccountLogin(accountLogin);
        workspaces.save(workspace);
    }

    @Override
    public boolean linkOrganization(long workspaceId, long connectionId, long organizationId) {
        var workspace = workspaces.findConnectableByIdForUpdate(workspaceId).orElse(null);
        if (workspace == null) return false;
        // The caller can have loaded the workspace before the lock, and the query then returns that earlier state.
        Objects.requireNonNull(entityManager).refresh(workspace);
        return Objects.equals(workspace.getMembershipConnectionId(), connectionId)
                && links.link(workspaceId, connectionId, organizationId);
    }

    @Override
    public void unlinkOrganization(long workspaceId) {
        var workspace = locked(workspaceId);
        Long connectionId = workspace.getMembershipConnectionId();
        if (connectionId != null) links.unlink(workspaceId, connectionId);
    }

    @Override
    public void designateRoster(long workspaceId, long connectionId) {
        Workspace workspace = locked(workspaceId);
        if (workspace.getAccountType() == AccountType.ORG && workspace.getMembershipConnectionId() == null) {
            workspace.setMembershipConnectionId(connectionId);
        }
    }

    private SyncedWorkspace synced(Workspace workspace) {
        return SyncedWorkspacesAdapter.synced(
                workspace, links.organizationOf(workspace).orElse(null));
    }

    private Workspace locked(long workspaceId) {
        return workspaces.findByIdForUpdate(workspaceId).orElseThrow();
    }
}
