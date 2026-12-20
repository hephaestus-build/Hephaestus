package de.tum.cit.aet.hephaestus.integration.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionCommands;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.integration.scm.domain.organization.OrganizationMemberRole;
import de.tum.cit.aet.hephaestus.integration.scm.domain.organization.OrganizationMembership;
import de.tum.cit.aet.hephaestus.integration.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSync;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceActorSelector;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.OrganizationMembershipListener;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class WorkspaceOrganizationMembershipAdapter implements OrganizationMembershipListener {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceOrganizationMembershipAdapter.class);

    private final WorkspaceLookup workspaceLookup;
    private final WorkspaceProviderAccounts providerAccounts;
    private final MembershipService workspaceMembershipService;
    private final ProviderSyncLocks syncLocks;
    private final OrganizationMembershipRepository organizationMembershipRepository;
    private final OrganizationRepository organizationRepository;
    private final TeamMembershipRepository teamMembershipRepository;
    private final WorkspaceActorSelector actorSelector;
    private final ConnectionCommands connections;
    private final GitProviderRegistry providers;
    private final UserRepository users;
    // PeopleRegistryService exists in the server role only, so the lookup reads it when it needs it.
    private final ObjectProvider<PeopleRegistry> people;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public WorkspaceOrganizationMembershipAdapter(
            WorkspaceLookup workspaceLookup,
            WorkspaceProviderAccounts providerAccounts,
            MembershipService workspaceMembershipService,
            ProviderSyncLocks syncLocks,
            OrganizationMembershipRepository organizationMembershipRepository,
            OrganizationRepository organizationRepository,
            TeamMembershipRepository teamMembershipRepository,
            WorkspaceActorSelector actorSelector,
            ConnectionCommands connections,
            GitProviderRegistry providers,
            UserRepository users,
            ObjectProvider<PeopleRegistry> people) {
        this.workspaceLookup = workspaceLookup;
        this.providerAccounts = providerAccounts;
        this.workspaceMembershipService = workspaceMembershipService;
        this.syncLocks = syncLocks;
        this.organizationMembershipRepository = organizationMembershipRepository;
        this.organizationRepository = organizationRepository;
        this.teamMembershipRepository = teamMembershipRepository;
        this.actorSelector = actorSelector;
        this.connections = connections;
        this.providers = providers;
        this.users = users;
        this.people = people;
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
        Workspace workspace = sync.workspace();
        long workspaceId = workspace.getId();
        Optional<ConnectionConfig> locked = connections
                .holdActiveConnection(workspaceId, IntegrationKind.GITLAB)
                .map(Connection::getConfig);
        if (locked.isEmpty()) {
            return false;
        }
        // Read what the lock now guards, not what this transaction loaded before it.
        EntityManager em = Objects.requireNonNull(entityManager);
        em.refresh(workspace);
        Long linked = workspace.getOrganizationId();
        Organization linkedGroup = linked == null
                ? null
                : organizationRepository
                        .findById(linked)
                        .filter(organization ->
                                Objects.equals(organization.getProvider().getId(), providerId)
                                        && organization.getLogin().equalsIgnoreCase(root))
                        .orElse(null);
        boolean ownsGroup = linked == null ? root.equalsIgnoreCase(workspace.getAccountLogin()) : linkedGroup != null;
        Long linkedGroupId = linkedGroup != null ? linkedGroup.getNativeId() : null;
        // The caller writes the grants of the group it names, not of the group the workspace is linked to now: a link
        // that changed while this waited must agree with a named source, never stand in for it.
        boolean sameSource = groupId == null || linkedGroupId == null || groupId.equals(linkedGroupId);
        Long knownGroupId = groupId != null ? groupId : linkedGroupId;
        Long connectedGroupId =
                locked.get() instanceof ConnectionConfig.GitLabConfig config ? config.gitlabGroupId() : null;
        boolean sameGroup = sameSource
                && (connectedGroupId == null || knownGroupId == null || connectedGroupId.equals(knownGroupId));
        return ownsGroup
                && sameGroup
                && actorSelector
                        .connectedProviderId(workspaceId)
                        .filter(connected -> connected == providerId)
                        .isPresent()
                && providerAccounts
                        .providerAccount(workspaceId)
                        .filter(policy -> policy.repositorySelection() != RepositorySelection.SELECTED)
                        .isPresent();
    }

    private boolean mayApplyGroupGrants(ProviderSync sync, Organization organization) {
        return mayApplyGroupGrants(
                sync,
                organization.getProvider().getType(),
                Objects.requireNonNull(organization.getProvider().getId()),
                organization.getLogin(),
                organization.getNativeId());
    }

    @Override
    @Transactional
    public void onMemberAdded(MembershipChangedEvent event) {
        syncWorkspaceFromOrganization(event, "added");
    }

    @Override
    @Transactional
    public void onMemberRemoved(MembershipChangedEvent event) {
        syncWorkspaceFromOrganization(event, "removed");
    }

    @Override
    @Transactional
    public void onOrganizationMembershipsSynced(OrganizationSyncedEvent event) {
        Optional<Workspace> workspaceOpt = findWorkspace(event.organizationId(), event.organizationLogin());
        Optional<Organization> organization = organizationRepository.findById(event.organizationId());

        if (workspaceOpt.isEmpty() || organization.isEmpty()) {
            log.debug("Skipped member sync: reason=noWorkspaceForOrg, organizationId={}", event.organizationId());
            return;
        }

        Workspace workspace = workspaceOpt.get();
        Optional<ProviderSync> sync = syncLocks.lockUsers(workspace.getId(), grantedUsers(event.organizationId()));
        if (sync.isEmpty() || !mayApplyGroupGrants(sync.get(), organization.get())) {
            log.debug("Skipped member sync: reason=noGroupGrantAuthority, workspaceId={}", workspace.getId());
            return;
        }

        try {
            int synced = reconcileWorkspaceMembers(sync.get(), event.organizationId(), event.rosterComplete());
            log.info(
                    "Synced workspace members after scheduled org sync: workspaceId={},"
                            + " organizationId={}, memberCount={}",
                    workspace.getId(),
                    event.organizationId(),
                    synced);
        } catch (Exception e) {
            log.error(
                    "Failed to sync workspace members after scheduled sync: workspaceId={}, organizationId={}",
                    workspace.getId(),
                    event.organizationId(),
                    e);
        }
    }

    // A one-person roster event must not remove other workspace members.
    private void syncWorkspaceFromOrganization(MembershipChangedEvent event, String action) {
        Optional<Workspace> workspaceOpt = findWorkspace(event.organizationId(), event.organizationLogin());
        Optional<Organization> organization = organizationRepository.findById(event.organizationId());

        if (workspaceOpt.isEmpty() || organization.isEmpty()) {
            log.debug(
                    "Skipped member sync: reason=noWorkspaceForOrg, organizationId={}, action={}",
                    event.organizationId(),
                    action);
            return;
        }

        long workspaceId = workspaceOpt.get().getId();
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
            Membership.@Nullable WorkspaceRole role = currentGrant(organization.get(), event.userId());
            // The event speaks for this link only. While another link of the same person at this provider is still
            // listed, the membership stays as it is, and the full roster sync decides it.
            if (role == null && anotherLinkListed(organization.get(), event.userId())) {
                log.info(
                        "Kept workspace member after member change: workspaceId={}, organizationId={}, action={},"
                                + " userId={}, reason=anotherLinkListed",
                        workspaceId,
                        event.organizationId(),
                        action,
                        event.userId());
                return;
            }
            workspaceMembershipService.applyProviderGrant(sync.get(), event.userId(), role);
            log.info(
                    "Synced workspace member after member change: workspaceId={}, organizationId={},"
                            + " action={}, userId={}, role={}",
                    workspaceId,
                    event.organizationId(),
                    action,
                    event.userId(),
                    role);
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
        var actor = providers.actor(userId).filter(GitProviderRegistry.ActorProfile::human);
        if (actor.isEmpty()) return false;
        long providerId = actor.get().providerId();
        String subject = actor.get().providerUserKey();
        List<Long> nativeIds = people.getObject().linkedSubjects(new PersonIdentity(providerId, subject, null)).stream()
                .filter(other -> !other.equals(subject))
                .flatMap(other -> exactNativeId(other).stream())
                .toList();
        if (nativeIds.isEmpty()) return false;
        List<Long> others = users.findHumanIdsByProviderIdAndNativeIds(providerId, nativeIds);
        if (others.stream().anyMatch(other -> rosterRole(organization, other).isPresent())) return true;
        Set<Long> teamMembers = teamMembers(organization);
        return others.stream().anyMatch(teamMembers::contains);
    }

    /** The native id that the subject names exactly; another spelling of the same number names another key. */
    private static Optional<Long> exactNativeId(String subject) {
        try {
            long id = Long.parseLong(subject);
            return Long.toString(id).equals(subject) ? Optional.of(id) : Optional.empty();
        } catch (NumberFormatException notANativeId) {
            return Optional.empty();
        }
    }

    private Membership.@Nullable WorkspaceRole currentGrant(Organization organization, Long userId) {
        return rosterRole(organization, userId)
                .orElseGet(() -> teamMembers(organization).contains(userId) ? Membership.WorkspaceRole.MEMBER : null);
    }

    private Optional<Membership.WorkspaceRole> rosterRole(Organization organization, Long userId) {
        return organizationMembershipRepository
                .findByOrganizationIdAndUserId(organization.getId(), userId)
                .map(membership -> mapOrgRoleToWorkspaceRole(membership.getRole()));
    }

    private Set<Long> teamMembers(Organization organization) {
        return teamMembershipRepository.findDistinctUserIdsOfTeams(
                organization.getLogin(),
                Objects.requireNonNull(organization.getProvider().getId()));
    }

    // Disconnected or re-bound organization events cannot grant workspace membership.
    private Optional<Workspace> findWorkspace(Long organizationId, String organizationLogin) {
        Optional<Long> organizationProvider = organizationRepository
                .findById(organizationId)
                .map(organization ->
                        Objects.requireNonNull(organization.getProvider().getId()));
        if (organizationProvider.isEmpty()) {
            return Optional.empty();
        }
        Optional<Workspace> linked = workspaceLookup.findByOrganization(organizationId);
        if (linked.isPresent()) {
            return linked.filter(
                    workspace -> organizationProvider.equals(actorSelector.connectedProviderId(workspace.getId())));
        }
        List<Workspace> unlinked = workspaceLookup.findByAccountLogin(organizationLogin).stream()
                .filter(workspace -> workspace.getOrganizationId() == null)
                .filter(workspace -> organizationProvider.equals(actorSelector.connectedProviderId(workspace.getId())))
                .toList();
        return unlinked.size() == 1 ? Optional.of(unlinked.getFirst()) : Optional.empty();
    }

    /**
     * Sets the workspace's members to what the provider currently grants: the organization roster's
     * roles, and MEMBER for anyone only a team of the organization lists, since a team grants no
     * administration. No role is carried over from the workspace itself except OWNER, which is kept
     * for anyone who holds it. The caller has taken {@link #mayApplyGroupGrants} in this transaction.
     *
     * @param sync the sync's hold on the workspace and on the people of {@link #grantedUsers}, read before it
     * @param organizationId the organization ID to sync members from
     * @param rosterComplete whether an empty roster is a real answer; otherwise it is taken as a
     *     shortfall and nobody is removed
     * @return the number of members synced
     */
    int reconcileWorkspaceMembers(ProviderSync sync, Long organizationId, boolean rosterComplete) {
        List<OrganizationMembership> orgMemberships =
                organizationMembershipRepository.findByOrganizationId(organizationId);
        if (orgMemberships.isEmpty() && !rosterComplete) {
            log.debug(
                    "Skipped workspace member sync: reason=noOrgMembersFound, workspaceId={}," + " organizationId={}",
                    sync.workspace().getId(),
                    organizationId);
            return 0;
        }
        Map<Long, Membership.WorkspaceRole> desiredRoles = desiredRoles(organizationId, orgMemberships);
        // An owner stays owner whether or not the provider still lists them.
        workspaceMembershipService.syncWorkspaceMembers(sync, desiredRoles);

        return desiredRoles.size();
    }

    /** The provider users whom the organization's roster or teams grant now. */
    Set<Long> grantedUsers(Long organizationId) {
        return desiredRoles(organizationId, organizationMembershipRepository.findByOrganizationId(organizationId))
                .keySet();
    }

    private Map<Long, Membership.WorkspaceRole> desiredRoles(
            Long organizationId, List<OrganizationMembership> orgMemberships) {
        Map<Long, Membership.WorkspaceRole> desiredRoles = new HashMap<>();
        for (OrganizationMembership orgMembership : orgMemberships) {
            desiredRoles.put(orgMembership.getUserId(), mapOrgRoleToWorkspaceRole(orgMembership.getRole()));
        }
        organizationRepository.findById(organizationId).ifPresent(organization -> {
            for (Long userId : teamMembershipRepository.findDistinctUserIdsOfTeams(
                    organization.getLogin(),
                    Objects.requireNonNull(organization.getProvider().getId()))) {
                desiredRoles.putIfAbsent(userId, Membership.WorkspaceRole.MEMBER);
            }
        });
        return desiredRoles;
    }

    private Membership.WorkspaceRole mapOrgRoleToWorkspaceRole(OrganizationMemberRole orgRole) {
        if (orgRole == OrganizationMemberRole.ADMIN) {
            return Membership.WorkspaceRole.ADMIN;
        }
        return Membership.WorkspaceRole.MEMBER;
    }
}
