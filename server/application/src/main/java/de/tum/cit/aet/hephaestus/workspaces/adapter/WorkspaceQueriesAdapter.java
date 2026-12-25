package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceQueryService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks.OrganizationHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.time.Instant;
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
    private final RepositoryToMonitorRepository monitors;
    private final ReviewScopeRepositoryRepository targets;
    private final WorkspaceQueryService metadata;

    @Override
    public List<Long> activeWorkspaceIds() {
        return metadata.findActiveIds();
    }

    @Override
    public List<Long> activeTeamWorkspaceIds() {
        return workspaces.findIdsByStatusAndKind(Workspace.WorkspaceStatus.ACTIVE, WorkspaceKind.TEAM);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public boolean isActive(long workspaceId) {
        return workspaces
                .findById(workspaceId)
                .map(workspace -> workspace.getStatus() == Workspace.WorkspaceStatus.ACTIVE)
                .orElse(false);
    }

    @Override
    public boolean isActiveTeam(long workspaceId) {
        return workspaces
                .findById(workspaceId)
                .filter(workspace -> !workspace.isPersonal())
                .filter(workspace -> workspace.getStatus() == Workspace.WorkspaceStatus.ACTIVE)
                .isPresent();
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
    public List<RepositorySettings> repositorySettings(long workspaceId) {
        return monitors.findByWorkspaceId(workspaceId).stream()
                .map(row -> new RepositorySettings(row.getId(), row.getGeneratedPaths()))
                .toList();
    }

    @Override
    public List<RepositoryTarget> reviewRepositoryTargets(long workspaceId) {
        return targets.findByWorkspaceId(workspaceId).stream()
                .map(row -> new RepositoryTarget(row.getRepositoryMonitorId(), row.getBaseBranches()))
                .toList();
    }

    @Override
    public Optional<LlmBudgets> llmBudgets(long workspaceId) {
        return workspaces
                .findById(workspaceId)
                .map(workspace -> new LlmBudgets(
                        workspace.getId(),
                        workspace.getMonthlyLlmBudgetUsd(),
                        workspace.getMonthlyLlmBudgetUnlimitedOrigin(),
                        workspace.getMonthlyByoLlmBudgetUsd(),
                        workspace.getMonthlyByoLlmBudgetUnlimitedOrigin()));
    }

    @Override
    public @Nullable IdentityProviderType scmProviderType(long workspaceId) {
        return workspaces.findById(workspaceId).map(metadata::scmProviderType).orElse(null);
    }

    @Override
    public Optional<PublishedWorkspace> publicActivityWorkspace(String slug) {
        return workspaces
                .findPublicActivityWorkspace(slug)
                .map(workspace -> new PublishedWorkspace(
                        workspace.getId(),
                        workspace.getDisplayName(),
                        workspace.isPublicActivityContributorsWithoutAccount(),
                        workspace.isPublicActivitySearchEngines()));
    }

    @Override
    public Optional<Long> organizationId(long workspaceId) {
        return workspaces.findById(workspaceId).map(Workspace::getOrganizationId);
    }

    @Override
    public Optional<ProviderAccount> providerAccount(long workspaceId) {
        return workspaces
                .findMonitorPolicy(workspaceId)
                .map(policy -> new ProviderAccount(policy.getAccountLogin(), policy.getRepositorySelection()));
    }

    @Override
    public Optional<Instant> teamsSyncedAt(long workspaceId) {
        return workspaces.findById(workspaceId).map(Workspace::getTeamsSyncedAt);
    }

    @Override
    public boolean organizationBound(long organizationId) {
        return workspaces.existsByOrganizationId(organizationId);
    }

    @Override
    public Optional<OrganizationHolder> findHolder(long organizationId) {
        return workspaces
                .findByOrganizationId(organizationId)
                .map(workspace -> new OrganizationHolder(
                        workspace.getId(),
                        workspace.getStatus() == Workspace.WorkspaceStatus.PURGED,
                        workspace.getDeletionRequestedAt() != null));
    }

    @Override
    public boolean bindsOrganization(long workspaceId, long organizationId) {
        return workspaces.existsByIdAndOrganizationId(workspaceId, organizationId);
    }

    @Override
    public long otherActiveWorkspacesOfOrganization(long organizationId, long workspaceId) {
        return workspaces.countOtherActiveWorkspacesForOrganization(organizationId, workspaceId);
    }

    private static ReviewWorkspace snapshot(Workspace workspace) {
        var features = workspace.getFeatures();
        var settings = workspace.getReviewSettings();
        return new ReviewWorkspace(
                WorkspaceContext.fromWorkspace(workspace, Set.of(), null),
                workspace.getStatus() == Workspace.WorkspaceStatus.ACTIVE,
                new ReviewFeatures(
                        Boolean.TRUE.equals(features.getPracticesEnabled()),
                        Boolean.TRUE.equals(features.getPracticeReviewEventEnabled()),
                        Boolean.TRUE.equals(features.getPracticeReviewRequestEnabled()),
                        Boolean.TRUE.equals(features.getTeamMentorEnabled())),
                settings.snapshot(),
                workspace.getPracticeCatalogInstalledAt());
    }
}
