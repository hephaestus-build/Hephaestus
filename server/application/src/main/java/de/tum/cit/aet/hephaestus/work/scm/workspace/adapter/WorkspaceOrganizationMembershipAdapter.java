package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMemberRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembership;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.workspaces.ProviderMembers;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSync;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class WorkspaceOrganizationMembershipAdapter {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceOrganizationMembershipAdapter.class);

    private final WorkspaceLookup workspaceLookup;
    private final WorkspaceSyncStates states;
    private final ProviderSyncLocks syncLocks;
    private final OrganizationMembershipRepository organizationMembershipRepository;
    private final OrganizationRepository organizationRepository;
    private final TeamMembershipRepository teamMembershipRepository;
    private final ConnectionLocks locks;
    private final RepositorySourceLocks sourceLocks;
    private final OrganizationConnections connections;
    private final OtherLinks otherLinks;
    private final SyncRunFence fence;

    public WorkspaceOrganizationMembershipAdapter(
            WorkspaceLookup workspaceLookup,
            WorkspaceSyncStates states,
            ProviderSyncLocks syncLocks,
            OrganizationMembershipRepository organizationMembershipRepository,
            OrganizationRepository organizationRepository,
            TeamMembershipRepository teamMembershipRepository,
            ConnectionLocks locks,
            RepositorySourceLocks sourceLocks,
            OrganizationConnections connections,
            OtherLinks otherLinks,
            SyncRunFence fence) {
        this.workspaceLookup = workspaceLookup;
        this.states = states;
        this.syncLocks = syncLocks;
        this.organizationMembershipRepository = organizationMembershipRepository;
        this.organizationRepository = organizationRepository;
        this.teamMembershipRepository = teamMembershipRepository;
        this.locks = locks;
        this.sourceLocks = sourceLocks;
        this.connections = connections;
        this.otherLinks = otherLinks;
        this.fence = fence;
    }

    /** Under the workspace and grant locks, reject a source that is turned off, a changed root or a group in project-only mode. */
    boolean mayApplyGroupGrants(ProviderSync sync, ConnectionFencingToken grant, Organization organization) {
        if (!sync.admits(grant.connectionId())
                || locks.hold(sync.workspaceId(), grant).isEmpty()) return false;
        return connections.matches(sync, grant, organization)
                && !(grant.kind().equals(IntegrationKind.GITLAB)
                        && states.followsSelectedOnly(sync.workspaceId(), grant.connectionId()));
    }

    @Transactional
    public void onMemberAdded(MembershipChangedEvent event) {
        syncWorkspaceFromOrganization(event, "added");
    }

    @Transactional
    public void onMemberRemoved(MembershipChangedEvent event) {
        syncWorkspaceFromOrganization(event, "removed");
    }

    @Transactional
    public void onOrganizationMembershipsSynced(OrganizationSyncedEvent event) {
        var workspaceOpt = workspaceLookup.findMemberWorkspaceId(event.grant().connectionId());
        Optional<Organization> organization = organizationRepository.findById(event.organizationId());

        if (workspaceOpt.isEmpty() || organization.isEmpty()) {
            log.debug("Skipped member sync: reason=noWorkspaceForOrg, organizationId={}", event.organizationId());
            return;
        }

        long workspaceId = workspaceOpt.get();
        Optional<ProviderSync> sync = syncLocks.lockUsers(workspaceId, grantedUsers(event.organizationId()));
        if (sync.isEmpty() || !mayApplyGroupGrants(sync.get(), event.grant(), organization.get())) {
            log.debug("Skipped member sync: reason=noGroupGrantAuthority, workspaceId={}", workspaceId);
            return;
        }

        fence.check();
        try {
            int synced = event.rosterComplete()
                    ? reconcileWorkspaceMembers(sync.get(), event.grant(), event.organizationId())
                    : sourceLocks.applyRoster(
                            sync.get(),
                            event.grant(),
                            new ProviderMembers.Incomplete(
                                    grantedUsers(event.organizationId()), event.listedUserIds()));
            log.info(
                    "Synced workspace members after scheduled org sync: workspaceId={},"
                            + " organizationId={}, memberCount={}",
                    workspaceId,
                    event.organizationId(),
                    synced);
        } catch (Exception e) {
            log.error(
                    "Failed to sync workspace members after scheduled sync: workspaceId={}, organizationId={}",
                    workspaceId,
                    event.organizationId(),
                    e);
        }
    }

    // A one-person roster event must not remove other workspace members.
    private void syncWorkspaceFromOrganization(MembershipChangedEvent event, String action) {
        var workspaceOpt = workspaceLookup.findMemberWorkspaceId(event.grant().connectionId());
        Optional<Organization> organization = organizationRepository.findById(event.organizationId());

        if (workspaceOpt.isEmpty() || organization.isEmpty()) {
            log.debug(
                    "Skipped member sync: reason=noWorkspaceForOrg, organizationId={}, action={}",
                    event.organizationId(),
                    action);
            return;
        }

        long workspaceId = workspaceOpt.get();
        // Read the grants under the lock that the membership write takes, so a roster sync cannot end the membership
        // between this read and the write.
        Optional<ProviderSync> sync = syncLocks.lockUsers(workspaceId, List.of(event.userId()));
        if (sync.isEmpty() || !mayApplyGroupGrants(sync.get(), event.grant(), organization.get())) {
            log.debug(
                    "Skipped member sync: reason=noGroupGrantAuthority, workspaceId={}, action={}",
                    workspaceId,
                    action);
            return;
        }

        try {
            var role = currentGrant(organization.get(), event.userId());
            // The event speaks for this link only. While another link of the same person at this provider is still
            // listed, the membership stays as it is, and the full roster sync decides it.
            if (role.isEmpty() && anotherLinkListed(organization.get(), event.userId())) {
                log.info(
                        "Kept workspace member after member change: workspaceId={}, organizationId={}, action={},"
                                + " userId={}, reason=anotherLinkListed",
                        workspaceId,
                        event.organizationId(),
                        action,
                        event.userId());
                return;
            }
            boolean onlyLowers = role.isPresent() && !sync.get().active();
            sourceLocks.applyRoster(
                    sync.get(),
                    event.grant(),
                    onlyLowers
                            ? new ProviderMembers.AtMost(event.userId(), role.get())
                            : new ProviderMembers.One(event.userId(), role));
            log.info(
                    "Synced workspace member after member change: workspaceId={}, organizationId={},"
                            + " action={}, userId={}, role={}, onlyLowers={}",
                    workspaceId,
                    event.organizationId(),
                    action,
                    event.userId(),
                    role.orElse(null),
                    onlyLowers);
        } catch (Exception e) {
            log.error(
                    "Failed to sync workspace member after member change: workspaceId={}, organizationId={}, action={}",
                    workspaceId,
                    event.organizationId(),
                    action,
                    e);
            // Don't rethrow - org membership change succeeded, workspace sync is secondary
        }
    }

    /**
     * Whether another human link of the person at this provider, a disconnected one too, still holds a grant here, as
     * the full roster sync counts it.
     */
    private boolean anotherLinkListed(Organization organization, long userId) {
        List<Long> others = otherLinks.find(userId);
        if (others.isEmpty()) return false;
        if (others.stream().anyMatch(other -> rosterRole(organization, other).isPresent())) return true;
        Set<Long> teamMembers = teamMembers(organization);
        return others.stream().anyMatch(teamMembers::contains);
    }

    private Optional<ProviderMembers.Role> currentGrant(Organization organization, Long userId) {
        return rosterRole(organization, userId)
                .or(() -> teamMembers(organization).contains(userId)
                        ? Optional.of(ProviderMembers.Role.MEMBER)
                        : Optional.empty());
    }

    private Optional<ProviderMembers.Role> rosterRole(Organization organization, Long userId) {
        return organizationMembershipRepository
                .findByOrganizationIdAndUserId(organization.getId(), userId)
                .map(membership -> providerRole(membership.getRole()));
    }

    private Set<Long> teamMembers(Organization organization) {
        return teamMembershipRepository.findDistinctUserIdsOfTeams(organization.getId());
    }

    /**
     * Reports the complete roster. A team alone grants membership without administration.
     * The caller has taken {@link #mayApplyGroupGrants} in this transaction.
     *
     * @param sync the sync's hold on the workspace and on the people of {@link #grantedUsers}, read before it
     * @param organizationId the organization ID to sync members from
     * @return the number of members synced
     */
    int reconcileWorkspaceMembers(ProviderSync sync, ConnectionFencingToken grant, Long organizationId) {
        List<OrganizationMembership> orgMemberships =
                organizationMembershipRepository.findByOrganizationId(organizationId);
        Map<Long, ProviderMembers.Role> desiredRoles = desiredRoles(organizationId, orgMemberships);
        return sourceLocks.applyRoster(sync, grant, new ProviderMembers.Complete(desiredRoles));
    }

    /** The provider users whom the organization's roster or teams grant now. */
    public Set<Long> grantedUsers(Long organizationId) {
        return desiredRoles(organizationId, organizationMembershipRepository.findByOrganizationId(organizationId))
                .keySet();
    }

    private Map<Long, ProviderMembers.Role> desiredRoles(
            Long organizationId, List<OrganizationMembership> orgMemberships) {
        Map<Long, ProviderMembers.Role> desiredRoles = new HashMap<>();
        for (OrganizationMembership orgMembership : orgMemberships) {
            desiredRoles.put(orgMembership.getUserId(), providerRole(orgMembership.getRole()));
        }
        for (Long userId : teamMembershipRepository.findDistinctUserIdsOfTeams(organizationId)) {
            desiredRoles.putIfAbsent(userId, ProviderMembers.Role.MEMBER);
        }
        return desiredRoles;
    }

    private ProviderMembers.Role providerRole(OrganizationMemberRole orgRole) {
        if (orgRole == OrganizationMemberRole.ADMIN) {
            return ProviderMembers.Role.ADMIN;
        }
        return ProviderMembers.Role.MEMBER;
    }

    /**
     * Event data for organization sync completion.
     *
     * @param organizationId    the organization's internal database ID
     * @param organizationLogin the organization login (GitHub login or GitLab group path)
     * @param rosterComplete    whether the provider listed the whole roster, so that an empty roster is a real
     *                          answer rather than a shortfall
     * @param listedUserIds     the people whom an incomplete list named. The stored roster also has people whom it
     *                          omits, and nothing tells whether those are still members
     */
    public record OrganizationSyncedEvent(
            ConnectionFencingToken grant,
            Long organizationId,
            String organizationLogin,
            boolean rosterComplete,
            Set<Long> listedUserIds) {

        /** The provider listed everybody, so the stored roster is what it listed. */
        public static OrganizationSyncedEvent complete(
                ConnectionFencingToken grant, Long organizationId, String organizationLogin) {
            return new OrganizationSyncedEvent(grant, organizationId, organizationLogin, true, Set.of());
        }
    }

    /**
     * Event data for organization membership changes.
     *
     * @param organizationId    the organization's internal database ID
     * @param organizationLogin the organization login (GitHub login or GitLab group path)
     * @param userId            the user's internal database ID
     * @param userLogin         the user login
     * @param role              the membership role (e.g., "admin", "member"), null for removals
     */
    public record MembershipChangedEvent(
            ConnectionFencingToken grant,
            Long organizationId,
            String organizationLogin,
            Long userId,
            String userLogin,
            @Nullable String role) {}
}
