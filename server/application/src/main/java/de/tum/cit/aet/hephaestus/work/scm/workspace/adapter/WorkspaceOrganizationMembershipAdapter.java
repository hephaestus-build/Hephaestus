package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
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
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceActorSelector;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
    private final ProviderMembers providerMembers;
    private final ProviderSyncLocks syncLocks;
    private final OrganizationMembershipRepository organizationMembershipRepository;
    private final OrganizationRepository organizationRepository;
    private final TeamMembershipRepository teamMembershipRepository;
    private final WorkspaceActorSelector actorSelector;
    private final ConnectionLocks locks;
    private final ActiveConnections sources;
    private final GitProviderRegistry providers;
    private final OtherLinks otherLinks;
    private final SyncRunFence fence;

    public WorkspaceOrganizationMembershipAdapter(
            WorkspaceLookup workspaceLookup,
            WorkspaceSyncStates states,
            ProviderMembers providerMembers,
            ProviderSyncLocks syncLocks,
            OrganizationMembershipRepository organizationMembershipRepository,
            OrganizationRepository organizationRepository,
            TeamMembershipRepository teamMembershipRepository,
            WorkspaceActorSelector actorSelector,
            ConnectionLocks locks,
            ActiveConnections sources,
            GitProviderRegistry providers,
            OtherLinks otherLinks,
            SyncRunFence fence) {
        this.workspaceLookup = workspaceLookup;
        this.states = states;
        this.providerMembers = providerMembers;
        this.syncLocks = syncLocks;
        this.organizationMembershipRepository = organizationMembershipRepository;
        this.organizationRepository = organizationRepository;
        this.teamMembershipRepository = teamMembershipRepository;
        this.actorSelector = actorSelector;
        this.locks = locks;
        this.sources = sources;
        this.providers = providers;
        this.otherLinks = otherLinks;
        this.fence = fence;
    }

    /**
     * Whether members may come into the sync's workspace from the roster or the teams of the group {@code root} on the
     * provider {@code providerId}, and keeps that answer true until the caller's transaction ends. Call it before the
     * first membership write.
     *
     * <p>A GitLab group grants nobody while the workspace follows only the projects it selected: its members then
     * come from those projects (the GitLab selected-membership projection). The sync locked the workspace before the
     * connection's lifecycle lock, which also guards a selection change, Stop and a disconnect, so none of them can
     * change the answer before the caller's writes commit. A workspace without an active GitLab connection, or whose connection,
     * instance or group changed while this waited, takes nobody. Other providers are not affected.
     *
     * <p>When the connection names its group by id, a group known by another id grants nobody: the source is a group
     * the connection no longer reads. {@code groupId} is the source group's id when the source names it; a linked
     * workspace's organization must have that id too. Only a source that names no id is known by the linked
     * organization. A connection that names no group id, or a source whose group id is not known, is not compared.
     */
    boolean mayApplyGroupGrants(
            ProviderSync sync, IdentityProviderType sourceType, long providerId, String root, @Nullable Long groupId) {
        if (sourceType != IdentityProviderType.GITLAB) {
            return true;
        }
        long workspaceId = sync.workspaceId();
        if (locks.holdActive(workspaceId, IntegrationKind.GITLAB).isEmpty()) {
            return false;
        }
        // Read what the lock now guards, not what this transaction loaded before it.
        var workspace = workspaceLookup.refreshTeam(workspaceId).orElseThrow();
        Long linked = workspace.organizationId();
        Organization linkedGroup = linked == null
                ? null
                : organizationRepository
                        .findById(linked)
                        .filter(organization -> Objects.equals(organization.getProviderId(), providerId)
                                && organization.getLogin().equalsIgnoreCase(root))
                        .orElse(null);
        boolean ownsGroup = linked == null ? root.equalsIgnoreCase(workspace.accountLogin()) : linkedGroup != null;
        Long linkedGroupId = linkedGroup != null ? linkedGroup.getNativeId() : null;
        // The caller writes the grants of the group it names, not of the group the workspace is linked to now: a link
        // that changed while this waited must agree with a named source, never stand in for it.
        boolean sameSource = groupId == null || linkedGroupId == null || groupId.equals(linkedGroupId);
        Long knownGroupId = groupId != null ? groupId : linkedGroupId;
        Long connectedGroupId =
                sources.findActive(workspaceId).flatMap(GroupFacts::groupOf).orElse(null);
        boolean sameGroup = sameSource
                && (connectedGroupId == null || knownGroupId == null || connectedGroupId.equals(knownGroupId));
        return ownsGroup
                && sameGroup
                && actorSelector
                        .connectedProviderId(workspaceId)
                        .filter(connected -> connected == providerId)
                        .isPresent()
                && !states.followsSelectedOnly(workspaceId);
    }

    /** A whole roster decides who belongs to the workspace only while the workspace is connected to its provider. */
    private boolean holdConnection(long workspaceId, Organization organization) {
        IdentityProviderType provider =
                IdentityProviderType.valueOf(providers.providerTypeName(organization.getProviderId()));
        return locks.holdActive(workspaceId, Objects.requireNonNull(IntegrationKind.of(provider)))
                .isPresent();
    }

    private boolean mayApplyGroupGrants(ProviderSync sync, Organization organization) {
        return mayApplyGroupGrants(
                sync,
                IdentityProviderType.valueOf(providers.providerTypeName(organization.getProviderId())),
                organization.getProviderId(),
                organization.getLogin(),
                organization.getNativeId());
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
        Optional<SyncedWorkspace> workspaceOpt = findWorkspace(event.organizationId(), event.organizationLogin());
        Optional<Organization> organization = organizationRepository.findById(event.organizationId());

        if (workspaceOpt.isEmpty() || organization.isEmpty()) {
            log.debug("Skipped member sync: reason=noWorkspaceForOrg, organizationId={}", event.organizationId());
            return;
        }

        long workspaceId = workspaceOpt.get().id();
        Optional<ProviderSync> sync = syncLocks.lockUsers(workspaceId, grantedUsers(event.organizationId()));
        if (sync.isEmpty()
                || !holdConnection(workspaceId, organization.get())
                || !mayApplyGroupGrants(sync.get(), organization.get())) {
            log.debug("Skipped member sync: reason=noGroupGrantAuthority, workspaceId={}", workspaceId);
            return;
        }

        fence.check();
        try {
            int synced = event.rosterComplete()
                    ? reconcileWorkspaceMembers(sync.get(), event.organizationId())
                    : providerMembers.apply(
                            sync.get(),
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
        Optional<SyncedWorkspace> workspaceOpt = findWorkspace(event.organizationId(), event.organizationLogin());
        Optional<Organization> organization = organizationRepository.findById(event.organizationId());

        if (workspaceOpt.isEmpty() || organization.isEmpty()) {
            log.debug(
                    "Skipped member sync: reason=noWorkspaceForOrg, organizationId={}, action={}",
                    event.organizationId(),
                    action);
            return;
        }

        long workspaceId = workspaceOpt.get().id();
        // Read the grants under the lock that the membership write takes, so a roster sync cannot end the membership
        // between this read and the write.
        Optional<ProviderSync> sync = syncLocks.lockUsers(workspaceId, List.of(event.userId()));
        if (sync.isEmpty() || !mayApplyGroupGrants(sync.get(), organization.get())) {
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
            // The workspace can be paused or disconnected while this event is handled. The event then adds no member
            // and raises no role.
            boolean onlyLowers =
                    role.isPresent() && !(sync.get().active() && holdConnection(workspaceId, organization.get()));
            providerMembers.apply(
                    sync.get(),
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

    // Disconnected or re-bound organization events cannot grant workspace membership.
    private Optional<SyncedWorkspace> findWorkspace(Long organizationId, String organizationLogin) {
        Optional<Long> organizationProvider =
                organizationRepository.findById(organizationId).map(organization -> organization.getProviderId());
        if (organizationProvider.isEmpty()) {
            return Optional.empty();
        }
        Optional<SyncedWorkspace> linked = workspaceLookup.findByOrganization(organizationId);
        if (linked.isPresent()) {
            return linked.filter(
                    workspace -> organizationProvider.equals(actorSelector.connectedProviderId(workspace.id())));
        }
        List<SyncedWorkspace> unlinked = workspaceLookup.findByAccountLogin(organizationLogin).stream()
                .filter(workspace -> workspace.organizationId() == null)
                .filter(workspace -> organizationProvider.equals(actorSelector.connectedProviderId(workspace.id())))
                .toList();
        return unlinked.size() == 1 ? Optional.of(unlinked.getFirst()) : Optional.empty();
    }

    /**
     * Reports the complete roster. A team alone grants membership without administration.
     * The caller has taken {@link #mayApplyGroupGrants} in this transaction.
     *
     * @param sync the sync's hold on the workspace and on the people of {@link #grantedUsers}, read before it
     * @param organizationId the organization ID to sync members from
     * @return the number of members synced
     */
    int reconcileWorkspaceMembers(ProviderSync sync, Long organizationId) {
        List<OrganizationMembership> orgMemberships =
                organizationMembershipRepository.findByOrganizationId(organizationId);
        Map<Long, ProviderMembers.Role> desiredRoles = desiredRoles(organizationId, orgMemberships);
        return providerMembers.apply(sync, new ProviderMembers.Complete(desiredRoles));
    }

    /** The provider users whom the organization's roster or teams grant now. */
    Set<Long> grantedUsers(Long organizationId) {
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
            Long organizationId, String organizationLogin, boolean rosterComplete, Set<Long> listedUserIds) {

        /** The provider listed everybody, so the stored roster is what it listed. */
        public static OrganizationSyncedEvent complete(Long organizationId, String organizationLogin) {
            return new OrganizationSyncedEvent(organizationId, organizationLogin, true, Set.of());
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
            Long organizationId,
            String organizationLogin,
            Long userId,
            String userLogin,
            @Nullable String role) {}
}
