package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.contract.ScmMirrorErasedEvent;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases one connection or the entire workspace on purge. Other connections can use the same repositories
 * and teams in this workspace or another one. The event evidence copied from the mirror goes first through {@link
 * ScmMirrorErasedEvent}; operational audit and instance-global identity rows are retained. Reviews erases the results
 * derived from the work.
 */
@Component
public class ScmWorkspaceContentEraser implements ConnectionDataErasure {

    private static final Logger log = LoggerFactory.getLogger(ScmWorkspaceContentEraser.class);

    private final WorkspaceOrganizationLookup organizations;
    private final WorkspaceRoots.Organizations links;
    private final WorkspaceLocks workspaceLocks;
    private final WorkspaceProviderAccounts providerAccounts;
    private final WorkspaceMirrorSources sources;
    private final RepositoryMonitors monitors;
    private final RepositoryRepository repositoryRepository;
    private final UnusedRepositories unusedRepositories;
    private final TeamRepository teamRepository;
    private final OrganizationMirrorEraser organizationMirror;

    private final ApplicationEventPublisher eventPublisher;
    private final ConversationContextLocks context;

    public ScmWorkspaceContentEraser(
            WorkspaceRoots.Organizations links,
            WorkspaceLocks workspaceLocks,
            WorkspaceProviderAccounts providerAccounts,
            WorkspaceOrganizationLookup organizations,
            WorkspaceMirrorSources sources,
            RepositoryMonitors monitors,
            RepositoryRepository repositoryRepository,
            UnusedRepositories unusedRepositories,
            TeamRepository teamRepository,
            OrganizationMirrorEraser organizationMirror,
            ApplicationEventPublisher eventPublisher,
            ConversationContextLocks context) {
        this.links = links;
        this.workspaceLocks = workspaceLocks;
        this.providerAccounts = providerAccounts;
        this.organizations = organizations;
        this.sources = sources;
        this.monitors = monitors;
        this.repositoryRepository = repositoryRepository;
        this.unusedRepositories = unusedRepositories;
        this.teamRepository = teamRepository;
        this.organizationMirror = organizationMirror;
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
        unusedRepositories.lockForRemoval(repositoryIds(ref.workspaceId(), ref.connectionId()));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ErasureProgress erase(WorkspaceConnectionRef ref) {
        context.requireExcluded(ref.workspaceId());
        eraseMirror(ref.workspaceId(), ref.connectionId());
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
        eraseMirror(workspaceId, null);
    }

    private void eraseMirror(long workspaceId, @Nullable Long connectionId) {
        // Locked first: a withdrawal of this workspace holds the row while it waits for a removal lock, and the
        // organization link below needs the row.
        if (workspaceLocks.lock(workspaceId).filter(row -> !row.personal()).isEmpty()) {
            log.debug("Skipped SCM mirror erase: reason=workspaceNotFound, workspaceId={}", workspaceId);
            return;
        }

        List<Long> repositoryIds = repositoryIds(workspaceId, connectionId);
        unusedRepositories.lockForRemoval(repositoryIds);
        context.exclude(List.of(workspaceId));

        // A stored link can outlive the membership connection. Capture its teams before dropping the repositories.
        var unassigned = new LinkedHashMap<Organization, List<Long>>();
        for (long id : links.release(workspaceId, connectionId)) {
            var organization = organizations.find(id).orElseThrow();
            unassigned.put(
                    organization,
                    teamRepository.findIdsWithoutOrganizationLinkedTo(
                            organization.getProviderId(), new Long[] {id}, repositoryIds.toArray(Long[]::new)));
        }

        // Deleting the monitors waits for indexers that hold FOR KEY SHARE. Only then can the
        // listeners see and retire the items and evidence those transactions committed.
        monitors.clear(workspaceId, connectionId);
        eventPublisher.publishEvent(new ScmMirrorErasedEvent(workspaceId, connectionId, repositoryIds));

        // One connection releases at most one organization. Its unassigned teams can still serve another import.
        if (connectionId != null) {
            unassigned.replaceAll((organization, ids) -> {
                if (ids.isEmpty()) return ids;
                var kept = Set.copyOf(teamRepository.findIdsWithoutOrganizationLinkedTo(
                        organization.getProviderId(),
                        sources.organizationIds(workspaceId).toArray(Long[]::new),
                        repositoryIds(workspaceId, null).toArray(Long[]::new)));
                return ids.stream().filter(id -> !kept.contains(id)).toList();
            });
        }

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
        var teamIds = unassigned.values().stream()
                .flatMap(List::stream)
                .distinct()
                .sorted()
                .toList();
        List<Team> teams = teamIds.isEmpty() ? List.of() : teamRepository.findAllByIdInAndOrganizationIsNull(teamIds);
        if (connectionId == null || !teamIds.isEmpty()) {
            teamRepository.deleteSettingsOfTeamsWithoutOrganization(
                    workspaceId, connectionId == null ? null : teamIds.toArray(Long[]::new));
        }
        int teamsErased = 0;
        for (var entry : unassigned.entrySet()) {
            var owned = teams.stream()
                    .filter(team -> entry.getValue().contains(team.getId()))
                    .toList();
            teamsErased += eraseOrgTierIfLastWorkspace(workspaceId, entry.getKey(), owned);
        }

        log.info(
                "scm.audit: mirror erase — actorAccountId={}, workspaceId={}, erasedRepositories={},"
                        + " sharedRepositoriesSkipped={}, erasedTeams={}",
                SecurityUtils.getCurrentAccountId().map(id -> "account " + id).orElse("system"),
                workspaceId,
                erased,
                shared,
                teamsErased);
    }

    /** A stopped repository has no monitor. Its work still lies in the workspace, so a purge includes it. */
    List<Long> repositoryIds(long workspaceId, @Nullable Long connectionId) {
        return Stream.concat(
                        monitors.removalRepositoryIds(workspaceId, connectionId).stream(),
                        sources.repositoryIds(workspaceId, connectionId).stream())
                .distinct()
                .sorted()
                .toList();
    }

    private int eraseOrgTierIfLastWorkspace(long workspaceId, Organization organization, List<Team> unassignedTeams) {
        long otherTenants = providerAccounts.otherActiveWorkspacesOfOrganization(organization.getId(), workspaceId);
        if (otherTenants > 0) {
            log.debug(
                    "Skipped org-tier SCM erase: reason=organizationStillBound, organizationId={},"
                            + " otherWorkspaces={}",
                    organization.getId(),
                    otherTenants);
            return 0;
        }

        return organizationMirror.erase(organization, unassignedTeams);
    }
}
