package de.tum.cit.aet.hephaestus.organizations.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceQueryService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ActiveWorkspaceIds;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectionPeople;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import java.util.List;
import java.util.Objects;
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
    private final ConnectionPeople connections;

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
    public Optional<Long> findTeamId(String slug) {
        return workspaces.findByWorkspaceSlug(slug).map(Workspace::getId);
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
        return setsRoles(workspaceId, connectionId) ? providerAccount(workspaceId) : Optional.empty();
    }

    @Override
    public Optional<Long> organizationId(long workspaceId, long connectionId) {
        return setsRoles(workspaceId, connectionId)
                ? links.organizationOf(workspaceId, connectionId)
                : Optional.empty();
    }

    private boolean setsRoles(long workspaceId, long connectionId) {
        return Objects.equals(connections.choice(workspaceId).roles(), connectionId);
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
