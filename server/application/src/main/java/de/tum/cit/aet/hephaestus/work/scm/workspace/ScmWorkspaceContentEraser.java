package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.workspaces.event.ScmMirrorErasedEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import io.micrometer.common.util.StringUtils;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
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
    private final WorkspaceLookup workspaceLookup;
    private final WorkspaceProviderAccounts providerAccounts;
    private final WorkspaceRepositoryMonitors monitors;
    private final RepositoryMonitorCommands monitorCommands;
    private final RepositoryRepository repositoryRepository;
    private final WorkspaceRepositoryMonitorService repositoryMonitorService;
    private final TeamRepository teamRepository;
    private final OrganizationMembershipRepository organizationMembershipRepository;

    private final ApplicationEventPublisher eventPublisher;
    private final ConversationContextLocks context;

    public ScmWorkspaceContentEraser(
            WorkspaceRoots workspaces,
            WorkspaceLookup workspaceLookup,
            WorkspaceProviderAccounts providerAccounts,
            WorkspaceOrganizationLookup organizations,
            WorkspaceRepositoryMonitors monitors,
            RepositoryMonitorCommands monitorCommands,
            RepositoryRepository repositoryRepository,
            WorkspaceRepositoryMonitorService repositoryMonitorService,
            TeamRepository teamRepository,
            OrganizationMembershipRepository organizationMembershipRepository,
            ApplicationEventPublisher eventPublisher,
            ConversationContextLocks context) {
        this.workspaces = workspaces;
        this.workspaceLookup = workspaceLookup;
        this.providerAccounts = providerAccounts;
        this.organizations = organizations;
        this.monitors = monitors;
        this.monitorCommands = monitorCommands;
        this.repositoryRepository = repositoryRepository;
        this.repositoryMonitorService = repositoryMonitorService;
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
    @Transactional(propagation = Propagation.MANDATORY)
    public void erase(IntegrationRef ref) {
        context.requireExcluded(ref.workspaceId());
        eraseMirror(ref.workspaceId());
    }

    /**
     * Irreversibly erases the workspace's SCM mirror. Idempotent: an already-erased (or
     * never-populated) workspace deletes 0 rows and completes normally.
     *
     * @param workspaceId the tenant whose SCM mirror is erased
     */
    @Transactional
    public void eraseWorkspaceScmMirror(long workspaceId) {
        eraseMirror(workspaceId);
    }

    private void eraseMirror(long workspaceId) {
        Workspace workspace = workspaceLookup.find(workspaceId).orElse(null);
        if (workspace == null) {
            log.debug("Skipped SCM mirror erase: reason=workspaceNotFound, workspaceId={}", workspaceId);
            return;
        }

        // The event's listeners run in no fixed order, so the fence comes before all of them.
        context.exclude(List.of(workspaceId));
        // Delete dependent rows before the work they reference.
        eventPublisher.publishEvent(new ScmMirrorErasedEvent(workspaceId));

        // Stopped GitLab projects have no monitor but stay indexed, so their sources are found through the items.
        Set<Long> sources = new LinkedHashSet<>(monitors.workspaceSourceRepositoryIds(workspaceId));
        sources.addAll(repositoryRepository.findIndexedRepositoryIds(workspaceId));
        List<Long> repositoryIds = List.copyOf(sources);

        // Flush monitor removals before checking whether their repositories became orphaned.
        monitorCommands.clear(workspaceId);
        // Unindexes this workspace's repository items; an item it kept would otherwise keep its source.
        eventPublisher.publishEvent(new RepositoryMonitoringChangedEvent(workspaceId, repositoryIds));

        int erased = 0;
        int shared = 0;
        for (Long repositoryId : repositoryIds) {
            repositoryMonitorService.deleteRepositoryIfOrphaned(repositoryId);
            if (repositoryRepository.existsById(repositoryId)) {
                shared++;
            } else {
                erased++;
            }
        }

        int teamsErased = eraseOrgTierIfLastWorkspace(workspace);

        log.info(
                "scm.audit: mirror erase — actorAccountId={}, workspaceId={}, erasedRepositories={},"
                        + " sharedRepositoriesSkipped={}, erasedTeams={}",
                SecurityUtils.getCurrentAccountId().map(id -> "account " + id).orElse("system"),
                workspaceId,
                erased,
                shared,
                teamsErased);
    }

    private int eraseOrgTierIfLastWorkspace(Workspace workspace) {
        Organization organization = organizations.find(workspace).orElse(null);
        if (organization == null || StringUtils.isBlank(organization.getLogin())) {
            return 0;
        }

        workspaces.unlinkOrganization(workspace.getId());

        long otherTenants =
                providerAccounts.otherActiveWorkspacesOfOrganization(organization.getId(), workspace.getId());
        if (otherTenants > 0) {
            log.debug(
                    "Skipped org-tier SCM erase: reason=organizationStillBound, organizationId={},"
                            + " otherWorkspaces={}",
                    organization.getId(),
                    otherTenants);
            return 0;
        }

        Long providerId = organization.getProviderId();
        if (providerId == null) {
            return 0;
        }

        Set<Team> teams = new LinkedHashSet<>(
                teamRepository.findByOrganizationIgnoreCaseAndProviderId(organization.getLogin(), providerId));
        teamRepository.deleteAll(new ArrayList<>(teams));
        organizationMembershipRepository.deleteByOrganizationId(organization.getId());
        return teams.size();
    }
}
