package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceOrganizationLookup;
import de.tum.cit.aet.hephaestus.workspaces.ProviderMembers;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSync;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

// Subgroup-only members can lack organization membership; workspace reconciliation must include team membership.
@Component
public class WorkspaceTeamMembershipAdapter {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceTeamMembershipAdapter.class);

    private final WorkspaceOrganizationLookup organizations;
    private final SyncedWorkspaces workspaces;
    private final RepositorySourceLocks locks;
    private final ProviderSyncLocks syncLocks;
    private final TeamMembershipRepository teamMembershipRepository;
    private final WorkspaceOrganizationMembershipAdapter organizationMembershipAdapter;

    public WorkspaceTeamMembershipAdapter(
            SyncedWorkspaces workspaces,
            WorkspaceOrganizationLookup organizations,
            RepositorySourceLocks locks,
            ProviderSyncLocks syncLocks,
            TeamMembershipRepository teamMembershipRepository,
            WorkspaceOrganizationMembershipAdapter organizationMembershipAdapter) {
        this.workspaces = workspaces;
        this.organizations = organizations;
        this.locks = locks;
        this.syncLocks = syncLocks;
        this.teamMembershipRepository = teamMembershipRepository;
        this.organizationMembershipAdapter = organizationMembershipAdapter;
    }

    @Transactional
    public void onTeamMembershipsSynced(TeamsSyncedEvent event) {
        if (event == null
                || event.scopeId() == null
                || event.organizationId() == null
                || event.rootGroupFullPath() == null) {
            log.debug("Skipped team membership reconciliation: reason=invalidEvent, event={}", event);
            return;
        }

        Optional<SyncedWorkspace> workspaceOpt = workspaces.findTeam(event.scopeId());
        if (workspaceOpt.isEmpty()) {
            log.debug(
                    "Skipped team membership reconciliation: reason=workspaceNotFound, scopeId={},"
                            + " rootGroupFullPath={}",
                    event.scopeId(),
                    event.rootGroupFullPath());
            return;
        }

        SyncedWorkspace workspace = workspaceOpt.get();
        long workspaceId = workspace.id();
        Set<Long> userIds = teamMembershipRepository.findDistinctUserIdsOfTeams(event.organizationId());
        Set<Long> people = new HashSet<>(userIds);
        organizations
                .find(workspace.organizationId())
                .ifPresent(organization ->
                        people.addAll(organizationMembershipAdapter.grantedUsers(organization.getId())));
        Optional<ProviderSync> sync = syncLocks.lockUsers(workspaceId, people);

        Organization organization = organizations.find(event.organizationId()).orElse(null);
        if (sync.isEmpty()
                || organization == null
                || !event.grant().kind().equals(IntegrationKind.GITLAB)
                || !event.providerId().equals(organization.getProviderId())
                || !event.rootGroupFullPath().equalsIgnoreCase(organization.getLogin())
                || !organizationMembershipAdapter.mayApplyGroupGrants(sync.get(), event.grant(), organization)) {
            log.info(
                    "Skipped team membership reconciliation: reason=noGroupGrantAuthority,"
                            + " workspaceId={}, rootGroupFullPath={}",
                    workspaceId,
                    event.rootGroupFullPath());
            return;
        }
        // With the organization roster and a complete team list, a member who lost their last team and had
        // no other grant leaves now, without waiting for the next roster sync. An incomplete list can add
        // members and end an erased person's grant, but an omission alone ends no membership.
        if (event.complete()
                && sync.get().organizationId() != null
                && sync.get().hasSyncedMembers()) {
            int members = organizationMembershipAdapter.reconcileWorkspaceMembers(
                    sync.get(), event.grant(), organization.getId());
            log.info(
                    "Reconciled workspace memberships after team sync: workspaceId={},"
                            + " rootGroupFullPath={}, members={}",
                    workspaceId,
                    event.rootGroupFullPath(),
                    members);
            return;
        }

        try {
            if (userIds.isEmpty()) {
                log.debug(
                        "Skipped team membership reconciliation: reason=noTeamMembers,"
                                + " workspaceId={}, rootGroupFullPath={}",
                        workspaceId,
                        event.rootGroupFullPath());
                return;
            }

            // The stored teams can still hold people whom GitLab lists no more, so nobody returns here.
            int created =
                    locks.applyRoster(sync.get(), event.grant(), new ProviderMembers.Incomplete(userIds, Set.of()));
            log.info(
                    "Reconciled workspace memberships from team graph: workspaceId={},"
                            + " rootGroupFullPath={}, considered={}, created={}",
                    workspaceId,
                    event.rootGroupFullPath(),
                    userIds.size(),
                    created);
        } catch (Exception e) {
            log.error(
                    "Failed to reconcile workspace memberships from team graph: workspaceId={},"
                            + " rootGroupFullPath={}",
                    workspaceId,
                    event.rootGroupFullPath(),
                    e);
            // Don't rethrow — team sync succeeded, workspace reconciliation is secondary.
        }
    }

    /**
     * Event data for team sync completion.
     *
     * @param scopeId           the workspace/scope ID under which teams were synced
     * @param organizationId    the organization whose teams were synced
     * @param rootGroupFullPath the root group full path whose descendants were synced
     * @param providerId        the instance the teams were synced from; another instance can have the same path
     * @param complete          whether every team's members were listed completely in this sync
     */
    public record TeamsSyncedEvent(
            ConnectionFencingToken grant,
            Long scopeId,
            Long organizationId,
            String rootGroupFullPath,
            Long providerId,
            boolean complete) {}
}
