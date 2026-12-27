package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.event.ScmMirrorErasedEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Hard-deletes a workspace's SCM mirror while preserving repositories another workspace monitors, at the end of its
 * code-host connection and at its purge. The event evidence copied from the mirror goes first through {@link
 * ScmMirrorErasedEvent}; operational audit and instance-global identity rows are retained. Reviews erases the results
 * derived from the work.
 */
@Component
public class ScmWorkspaceContentEraser implements ConnectionDataErasure {

    private static final Logger log = LoggerFactory.getLogger(ScmWorkspaceContentEraser.class);

    private final WorkspaceOrganizationLookup organizations;
    private final WorkspaceRoots workspaces;
    private final WorkspaceLocks workspaceLocks;
    private final WorkspaceProviderAccounts providerAccounts;
    private final WorkspaceSyncStates states;
    private final WorkspaceMirrorSources sources;
    private final RepositoryMonitorCommands monitorCommands;
    private final RepositoryRepository repositoryRepository;
    private final UnusedRepositories unusedRepositories;
    private final TeamRepository teamRepository;
    private final OrganizationMembershipRepository organizationMembershipRepository;

    private final ApplicationEventPublisher eventPublisher;
    private final ConversationContextLocks context;

    public ScmWorkspaceContentEraser(
            WorkspaceRoots workspaces,
            WorkspaceLocks workspaceLocks,
            WorkspaceProviderAccounts providerAccounts,
            WorkspaceSyncStates states,
            WorkspaceOrganizationLookup organizations,
            WorkspaceMirrorSources sources,
            RepositoryMonitorCommands monitorCommands,
            RepositoryRepository repositoryRepository,
            UnusedRepositories unusedRepositories,
            TeamRepository teamRepository,
            OrganizationMembershipRepository organizationMembershipRepository,
            ApplicationEventPublisher eventPublisher,
            ConversationContextLocks context) {
        this.workspaces = workspaces;
        this.workspaceLocks = workspaceLocks;
        this.providerAccounts = providerAccounts;
        this.states = states;
        this.organizations = organizations;
        this.sources = sources;
        this.monitorCommands = monitorCommands;
        this.repositoryRepository = repositoryRepository;
        this.unusedRepositories = unusedRepositories;
        this.teamRepository = teamRepository;
        this.organizationMembershipRepository = organizationMembershipRepository;
        this.eventPublisher = eventPublisher;
        this.context = context;
    }

    @Override
    public boolean covers(IntegrationKind kind) {
        return kind.family() == IntegrationFamily.SCM;
    }

    @Override
    public Rows rows() {
        return Rows.SOURCE;
    }

    @Override
    public Set<Erased> erases(IntegrationKind kind) {
        return Set.of(Erased.WORK, Erased.REPOSITORIES, Erased.TEAMS, Erased.ACTIVITY);
    }

    @Override
    public Set<Kept> keeps(IntegrationKind kind) {
        return Set.of(Kept.SHARED_WORK);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(WorkspaceConnectionRef ref) {
        unusedRepositories.lockForRemoval(sources.of(ref));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ErasureProgress erase(WorkspaceConnectionRef ref) {
        context.requireExcluded(ref.workspaceId());
        eraseMirror(ref.workspaceId(), () -> sources.of(ref));
        return ErasureProgress.DONE;
    }

    /**
     * Irreversibly erases the workspace's SCM mirror. Idempotent: an already-erased (or
     * never-populated) workspace deletes 0 rows and completes normally.
     *
     * @param workspaceId the tenant whose SCM mirror is erased
     */
    @Transactional
    public void eraseWorkspaceScmMirror(long workspaceId) {
        eraseMirror(workspaceId, () -> sources.of(workspaceId));
    }

    private void eraseMirror(long workspaceId, Supplier<List<Long>> repositories) {
        // Locked first: a withdrawal of this workspace holds the row while it waits for a removal lock, and the
        // organization link below needs the row.
        Workspace workspace = workspaceLocks
                .lock(workspaceId)
                .filter(row -> !row.isPersonal())
                .orElse(null);
        if (workspace == null) {
            log.debug("Skipped SCM mirror erase: reason=workspaceNotFound, workspaceId={}", workspaceId);
            return;
        }

        List<Long> repositoryIds = repositories.get();
        Organization organization = organizations.find(workspace).orElse(null);
        // Read while the repositories still show which of these teams belong here.
        List<Long> unassignedTeamIds = organization == null
                ? List.of()
                : teamRepository.findIdsWithoutOrganizationLinkedTo(
                        organization.getId(), repositoryIds.toArray(Long[]::new));
        unusedRepositories.lockForRemoval(repositoryIds);

        // The event's listeners run in no fixed order, so the fence comes before all of them.
        context.exclude(List.of(workspaceId));
        // Delete dependent rows before the work they reference.
        eventPublisher.publishEvent(new ScmMirrorErasedEvent(workspaceId));

        // Flush monitor removals before checking whether their repositories became orphaned.
        monitorCommands.clear(workspaceId);
        // Unindexes this workspace's repository items; an item it kept would otherwise keep its source.
        eventPublisher.publishEvent(new RepositoryMonitoringChangedEvent(workspaceId, repositoryIds));

        int erased = 0;
        int shared = 0;
        for (Long repositoryId : repositoryIds) {
            unusedRepositories.deleteIfUnused(repositoryId);
            if (repositoryRepository.existsById(repositoryId)) {
                shared++;
            } else {
                erased++;
            }
        }

        // The teams are locked before their settings, as in the job that deletes them after their retention.
        List<Team> unassignedTeams = unassignedTeamIds.isEmpty()
                ? List.of()
                : teamRepository.findAllByIdInAndOrganizationIsNull(unassignedTeamIds);
        // The settings of the other teams go with the teams. These would keep a team that nobody syncs any more.
        teamRepository.deleteSettingsOfTeamsWithoutOrganization(workspaceId);
        int teamsErased =
                organization == null ? 0 : eraseOrgTierIfLastWorkspace(workspaceId, organization, unassignedTeams);

        log.info(
                "scm.audit: mirror erase — actorAccountId={}, workspaceId={}, erasedRepositories={},"
                        + " sharedRepositoriesSkipped={}, erasedTeams={}",
                SecurityUtils.getCurrentAccountId().map(id -> "account " + id).orElse("system"),
                workspaceId,
                erased,
                shared,
                teamsErased);
    }

    private int eraseOrgTierIfLastWorkspace(long workspaceId, Organization organization, List<Team> unassignedTeams) {
        workspaces.unlinkOrganization(workspaceId);

        long otherTenants = providerAccounts.otherActiveWorkspacesOfOrganization(organization.getId(), workspaceId);
        if (otherTenants > 0) {
            log.debug(
                    "Skipped org-tier SCM erase: reason=organizationStillBound, organizationId={},"
                            + " otherWorkspaces={}",
                    organization.getId(),
                    otherTenants);
            return 0;
        }

        List<Team> teams = new ArrayList<>(teamRepository.findAllByOrganizationIdAndProviderId(
                organization.getId(), organization.getProviderId()));
        // Another workspace whose team sync can still claim the team keeps its settings for it.
        unassignedTeams.stream()
                .filter(team -> !UnclaimedTeamRetentionJob.awaitsATeamSync(team, teamRepository, states))
                .forEach(teams::add);
        teamRepository.deleteAll(teams);
        organizationMembershipRepository.deleteByOrganizationId(organization.getId());
        return teams.size();
    }
}
