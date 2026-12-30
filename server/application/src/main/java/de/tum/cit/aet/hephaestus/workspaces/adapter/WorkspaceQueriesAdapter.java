package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceQueryService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WorkspaceQueriesAdapter implements WorkspaceQueries, WorkspaceProviderAccounts, ActiveWorkspaceIds {
    private final WorkspaceRepository workspaces;
    private final WorkspaceRoots.Organizations links;
    private final WorkspaceQueryService metadata;

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public boolean isActive(long workspaceId) {
        return workspaces
                .findById(workspaceId)
                .map(workspace -> workspace.getStatus() == Workspace.WorkspaceStatus.ACTIVE)
                .orElse(false);
    }

    @Override
    public List<SourceAccount> activeSourceAccounts() {
        return workspaces.findByStatusAndKind(Workspace.WorkspaceStatus.ACTIVE, WorkspaceKind.TEAM).stream()
                .map(workspace -> new SourceAccount(workspace.getId(), workspace.getAccountLogin()))
                .toList();
    }

    @Override
    public Optional<ReviewWorkspace> findById(long workspaceId) {
        return workspaces.findById(workspaceId).map(WorkspaceQueriesAdapter::snapshot);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ReviewWorkspace> findByIdForUpdate(long workspaceId) {
        return workspaces.findByIdForUpdate(workspaceId).map(WorkspaceQueriesAdapter::snapshot);
    }

    @Override
    public long countActiveTeamWorkspaces(List<Long> workspaceIds) {
        return workspaceIds.isEmpty()
                ? 0
                : workspaces.countByIdInAndStatusAndKind(
                        workspaceIds, Workspace.WorkspaceStatus.ACTIVE, WorkspaceKind.TEAM);
    }

    @Override
    public @Nullable IdentityProviderType scmProviderType(long workspaceId) {
        return workspaces.findById(workspaceId).map(metadata::scmProviderType).orElse(null);
    }

    @Override
    public Optional<Long> organizationId(long workspaceId) {
        return workspaces.findById(workspaceId).flatMap(links::organizationOf);
    }

    @Override
    public Optional<ProviderAccount> providerAccount(long workspaceId) {
        return workspaces.findAccountLogin(workspaceId).map(ProviderAccount::new);
    }

    @Override
    public Optional<ProviderAccount> providerAccount(long workspaceId, long connectionId) {
        return workspaces.findRosterLogin(workspaceId, connectionId).map(ProviderAccount::new);
    }

    @Override
    public Optional<Long> organizationId(long workspaceId, long connectionId) {
        return workspaces
                .findRosterConnection(workspaceId)
                .filter(roster -> roster == connectionId)
                .flatMap(roster -> links.organizationOf(workspaceId, roster));
    }

    @Override
    public boolean organizationBound(long organizationId) {
        return links.workspaceOf(organizationId).isPresent();
    }

    @Override
    public boolean bindsOrganization(long workspaceId, long organizationId) {
        return links.workspaceOf(organizationId).filter(id -> id == workspaceId).isPresent();
    }

    @Override
    public long otherActiveWorkspacesOfOrganization(long organizationId, long workspaceId) {
        return links.workspaceOf(organizationId).filter(id -> id != workspaceId).stream()
                .count();
    }

    private static ReviewWorkspace snapshot(Workspace workspace) {
        var features = workspace.getFeatures();
        return new ReviewWorkspace(
                WorkspaceContext.fromWorkspace(workspace, Set.of(), null),
                workspace.getStatus() == Workspace.WorkspaceStatus.ACTIVE,
                new ReviewFeatures(
                        Boolean.TRUE.equals(features.getPracticesEnabled()),
                        Boolean.TRUE.equals(features.getPracticeReviewEventEnabled()),
                        Boolean.TRUE.equals(features.getPracticeReviewRequestEnabled()),
                        Boolean.TRUE.equals(features.getBoardReviewsEnabled())));
    }
}
