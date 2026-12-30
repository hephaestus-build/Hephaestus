package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSlugService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceTransitions;
import de.tum.cit.aet.hephaestus.workspaces.spi.AccountWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.OrganizationFilter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import jakarta.persistence.EntityManager;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class AccountWorkspacesAdapter implements AccountWorkspaces {
    private final WorkspaceRepository workspaces;
    private final WorkspaceRoots.Organizations links;
    private final WorkspaceRoots roots;
    private final WorkspaceService creation;
    private final WorkspaceSlugService slugs;
    private final OrganizationFilter organizations;
    private final PeopleRegistry people;
    private final EntityManager entityManager;
    private final WorkspaceTransitions transitions;

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public boolean allows(String accountLogin) {
        return organizations.allows(accountLogin);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<State> find(long workspaceId) {
        return workspaces.findById(workspaceId).map(AccountWorkspacesAdapter::state);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<State> findForOrganization(long organizationId) {
        return links.workspaceOf(organizationId).flatMap(workspaces::findById).map(AccountWorkspacesAdapter::state);
    }

    @Override
    public Optional<State> lockForOrganization(long organizationId) {
        return links.workspaceOf(organizationId)
                .flatMap(workspaces::findByIdForUpdate)
                .map(this::current)
                .filter(workspace -> links.workspaceOf(organizationId)
                        .filter(workspace.getId()::equals)
                        .isPresent())
                .map(found -> {
                    if (found.getDeletionRequestedAt() == null) reopen(found);
                    return state(found);
                });
    }

    @Override
    public long create(
            String accountLogin,
            AccountType type,
            String fallbackSlug,
            @Nullable Long ownerAccountId,
            @Nullable PersonIdentity person) {
        Long owner = ownerAccountId;
        if (owner == null && person != null) {
            owner = people.ensureHuman(person, accountLogin).account().orElse(null);
        }
        // The desired slug may belong to another workspace. A redirect from it to the allocated slug would leak or
        // hijack that workspace, so there is none.
        String slug = slugs.allocate(accountLogin, fallbackSlug);
        slugs.validate(slug);
        long workspaceId = creation.createForAccount(slug, accountLogin, accountLogin, type, owner)
                .getId();
        // An erased person's installation gets its workspace, but no human owner (#6185).
        if (owner == null && person != null) {
            log.info("Created workspace without a human owner: reason=ownerRefused, workspaceId={}", workspaceId);
        }
        return workspaceId;
    }

    @Override
    @Transactional
    public void renameAccount(long workspaceId, long connectionId, @Nullable String accountLogin) {
        if (accountLogin != null && !accountLogin.isBlank())
            roots.renameAccount(workspaceId, connectionId, accountLogin);
    }

    @Override
    public boolean close(long workspaceId) {
        var workspace = lock(workspaceId);
        boolean changed = transitions.close(workspace);
        workspaces.save(workspace);
        return changed;
    }

    @Override
    public void reopen(long workspaceId) {
        reopen(lock(workspaceId));
    }

    private Workspace lock(long workspaceId) {
        return workspaces.findByIdForUpdate(workspaceId).map(this::current).orElseThrow();
    }

    /** The lock can come after a wait. If the transaction read the workspace before it, the entity is still the old one. */
    private Workspace current(Workspace locked) {
        entityManager.refresh(locked);
        return locked;
    }

    private void reopen(Workspace workspace) {
        if (!workspace.reopen()) return;
        workspaces.save(workspace);
        log.info("Reopened workspace after reinstall: workspaceId={}", workspace.getId());
    }

    private static State state(Workspace workspace) {
        return new State(
                workspace.getId(),
                workspace.getStatus() == Workspace.WorkspaceStatus.PURGED,
                workspace.getClosingAt() != null,
                workspace.getDeletionRequestedAt() != null);
    }
}
