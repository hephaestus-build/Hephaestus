package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.NewWorkspaceBudgets;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class WorkspaceRootsAdapter implements WorkspaceRoots, WorkspaceLookup, WorkspaceLocks {
    private final WorkspaceRepository workspaces;
    private final MembershipService memberships;
    private final NewWorkspaceBudgets newWorkspaceBudgets;

    @Override
    @Transactional(readOnly = true)
    public Optional<Workspace> find(long workspaceId) {
        return workspaces.findById(workspaceId).filter(workspace -> !workspace.isPersonal());
    }

    @Override
    @Transactional(readOnly = true)
    public List<Workspace> active() {
        return workspaces.findByStatusAndKind(Workspace.WorkspaceStatus.ACTIVE, WorkspaceKind.TEAM);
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
    public Optional<Workspace> findBySlug(String slug) {
        return workspaces.findByWorkspaceSlug(slug);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Workspace> findByOrganization(long organizationId) {
        return workspaces.findByOrganizationId(organizationId).filter(workspace -> !workspace.isPersonal());
    }

    @Override
    @Transactional(readOnly = true)
    public List<Workspace> findByAccountLogin(String accountLogin) {
        return workspaces.findAllByAccountLoginIgnoreCase(accountLogin);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean anyExists() {
        return workspaces.existsByKind(WorkspaceKind.TEAM);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Workspace> findAny() {
        return workspaces.findFirstByKindOrderByIdAsc(WorkspaceKind.TEAM);
    }

    @Override
    public Optional<Workspace> lock(long workspaceId) {
        return workspaces.findByIdForUpdate(workspaceId);
    }

    @Override
    public Workspace beginConnection(long workspaceId) {
        return workspaces
                .findUnpurgedByIdForUpdate(workspaceId)
                .orElseThrow(() -> new IllegalStateException("Cannot start a connection for a removed workspace."));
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
        return workspaces
                .lockStatusForShareOrSkip(workspaceId)
                .map(status -> Workspace.WorkspaceStatus.ACTIVE.name().equals(status)
                        ? WorkspaceLocks.Hold.ACTIVE
                        : WorkspaceLocks.Hold.INACTIVE)
                .orElse(WorkspaceLocks.Hold.BUSY);
    }

    @Override
    public Optional<Workspace> lockByInstallation(long installationId) {
        return workspaces.findByInstallationIdForUpdate(installationId);
    }

    @Override
    public Optional<Workspace> lockActiveByInstallation(long installationId) {
        return workspaces.findActiveByInstallationIdForUpdate(installationId);
    }

    @Override
    public Optional<Workspace> lockForNewInstallation(long organizationId) {
        var workspace = workspaces.findByOrganizationIdForUpdate(organizationId);
        workspace.ifPresent(found -> {
            if (found.reopen()) {
                workspaces.save(found);
                log.info("Reopened workspace after reinstall: workspaceId={}", found.getId());
            }
        });
        return workspace;
    }

    @Override
    public boolean suspend(long workspaceId) {
        var workspace = locked(workspaceId);
        if (!workspace.suspendByProvider()) return false;
        workspaces.save(workspace);
        return true;
    }

    @Override
    public boolean resume(long workspaceId) {
        var workspace = locked(workspaceId);
        if (!workspace.resumeByProvider()) return false;
        workspaces.save(workspace);
        return true;
    }

    @Override
    public void selectRepositories(long workspaceId, RepositorySelection selection) {
        var workspace = locked(workspaceId);
        if (workspace.getRepositorySelection() == selection) return;
        workspace.setRepositorySelection(selection);
        workspaces.save(workspace);
    }

    @Override
    public void renameAccount(long workspaceId, String accountLogin) {
        var workspace = locked(workspaceId);
        if (accountLogin.equals(workspace.getAccountLogin())) return;
        workspace.setAccountLogin(accountLogin);
        workspaces.save(workspace);
    }

    @Override
    public void linkOrganization(long workspaceId, long organizationId) {
        var workspace = locked(workspaceId);
        if (Objects.equals(workspace.getOrganizationId(), organizationId)) return;
        workspace.setOrganizationId(organizationId);
        workspaces.save(workspace);
    }

    @Override
    public void unlinkOrganization(long workspaceId) {
        var workspace = locked(workspaceId);
        workspace.setOrganizationId(null);
        workspaces.saveAndFlush(workspace);
    }

    @Override
    public Workspace create(
            String slug,
            String displayName,
            String accountLogin,
            AccountType accountType,
            @Nullable Long ownerAccountId) {
        Workspace saved = workspaces.save(Workspace.create(
                slug, displayName, accountLogin, accountType, newWorkspaceBudgets.sharedModelBudget()));
        if (ownerAccountId != null) {
            memberships.createMembership(saved, ownerAccountId, Membership.WorkspaceRole.OWNER);
        }
        return saved;
    }

    private Workspace locked(long workspaceId) {
        return workspaces.findByIdForUpdate(workspaceId).orElseThrow();
    }
}
