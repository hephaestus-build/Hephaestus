package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.HumanAccountRefusedException;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.workspaces.MembershipSearch.MemberFilter;
import de.tum.cit.aet.hephaestus.workspaces.audit.WorkspaceAuditSnapshots;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.workspaces.instance.PublicActivityPolicy;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider;
import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.core.PropertyReferenceException;
import org.springframework.data.core.TypeInformation;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
public class MembershipService {
    private final MembershipRepository memberships;
    private final WorkspaceRepository workspaces;
    private final ConnectedProvider provider;
    private final MembershipAudit audit;
    private final WorkspaceAccessService access;
    private final ProviderMembershipService providerMemberships;
    private final Clock clock;
    private final MembershipDecisions decisions;
    private final MembershipSearch memberSearch;
    private final PublicActivityPolicy publicActivityPolicy;

    /**
     * The account of a human provider user, created unclaimed if needed. A refusal throws, and does not mark the
     * caller's transaction rollback-only: an optional caller, such as a default admin, catches it and commits the
     * rest of its work (#6185).
     */
    @Transactional(noRollbackFor = HumanAccountRefusedException.class)
    public long accountIdForUser(long scmUserId) {
        return providerMemberships.humanForUser(scmUserId).requireAccountId();
    }

    public Membership createMembership(Workspace workspace, Long accountId, Membership.WorkspaceRole role) {
        var existing = decisions.find(workspace, accountId);
        return switch (MembershipDecisions.answer(accountId, existing, new MembershipRequest.Create(role))) {
            case MembershipRequest.Change change -> decisions.store(workspace, accountId, existing, change);
            case MembershipRequest.Refused(var reason) ->
                throw MembershipDecisions.refusal(reason, workspace, accountId);
            case MembershipRequest.Stays _ -> throw new IllegalStateException("A membership is made or refused");
        };
    }

    /** Gives a current member another role, or brings an ended membership back with this role. */
    public Membership assignRole(Long workspaceId, Long accountId, Membership.WorkspaceRole role) {
        var workspace = lockForMembershipChange(workspaceId);
        var decided = decisions.decide(
                workspace,
                accountId,
                new MembershipRequest.ChangeRole(decisions.actor(workspace), decisions.owners(workspaceId), role));
        var member = decided.member();
        var change = Objects.requireNonNull(decided.change());
        var before = snapshot(member);
        var previousRole = member.getLeftAt() == null ? member.getRole() : null;
        member.become(change.after(), clock.instant());
        audit.roleChanged(
                ConfigAuditEntry.updated(
                        ConfigAuditEntityType.WORKSPACE_ROLE, accountId, workspaceId, before, snapshot(member)),
                member,
                previousRole,
                CurrentAccount.idOrNull());
        return memberships.save(member);
    }

    /**
     * Lets provider sync decide this member's role again. The role stays as it is until the next sync of the
     * organization or group roster applies the provider's role. An owner role is a person's decision only: change
     * it with {@link #assignRole} first, which keeps its own checks.
     */
    public Membership followProviderRole(Long workspaceId, Long accountId) {
        var workspace = lockForMembershipChange(workspaceId);
        // The role itself does not change now; the next sync changes it.
        var decided = decisions.decide(
                workspace, accountId, new MembershipRequest.FollowProvider(decisions.actor(workspace)));
        var member = decided.member();
        if (decided.change() == null) return member;
        var before = snapshot(member);
        member.become(decided.change().after(), clock.instant());
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_ROLE, accountId, workspaceId, before, snapshot(member)));
        return memberships.save(member);
    }

    public void removeMembership(Long workspaceId, Long accountId) {
        var workspace = lockForMembershipChange(workspaceId);
        var decided = decisions.decide(
                workspace,
                accountId,
                new MembershipRequest.Remove(decisions.actor(workspace), decisions.owners(workspaceId)));
        end(workspaceId, accountId, decided, CurrentAccount.idOrNull());
    }

    /**
     * The member ends their own membership. Provider sync does not bring it back; a workspace admin can. The last
     * owner cannot leave, because a workspace without an owner has nobody who can delete it or name a new owner.
     * Leaving lowers the member's own role, so it needs no recent sign-in.
     */
    public void leave(Long workspaceId, Long accountId) {
        var workspace = lockForMembershipChange(workspaceId);
        end(
                workspaceId,
                accountId,
                decisions.decide(workspace, accountId, new MembershipRequest.Leave(decisions.owners(workspaceId))),
                accountId);
    }

    /** Stores the end of a membership, or confirms the end of one that a person ended before. */
    private void end(
            long workspaceId, long accountId, MembershipDecisions.Decided decided, @Nullable Long actingAccountId) {
        if (decided.change() == null) {
            audit.confirmDeparture(workspaceId, accountId);
            return;
        }
        var member = decided.member();
        member.become(decided.change().after(), clock.instant());
        audit.roleChanged(
                ConfigAuditEntry.deleted(
                        ConfigAuditEntityType.WORKSPACE_ROLE, accountId, workspaceId, snapshot(member)),
                member,
                member.getRole(),
                actingAccountId);
    }

    public Membership updateMemberVisibility(Long workspaceId, Long accountId, boolean hidden) {
        var member = requireMembership(workspaceId, accountId);
        var before = snapshot(member);
        member.setHidden(hidden);
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_ROLE, accountId, workspaceId, before, snapshot(member)));
        return memberships.save(member);
    }

    /** Share-locks the account's current membership until the caller's transaction ends, and says whether it has one. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdStandingMembership(long workspaceId, long accountId) {
        return !memberships.lockStandingMembership(workspaceId, accountId).isEmpty();
    }

    @Transactional(readOnly = true)
    public Membership getMembership(Long workspaceId, Long accountId) {
        return requireMembership(workspaceId, accountId);
    }

    private Membership requireMembership(Long workspaceId, Long accountId) {
        return memberships
                .findByWorkspace_IdAndId_AccountId(workspaceId, accountId)
                .filter(row -> !row.isNeverJoined())
                .orElseThrow(() -> new EntityNotFoundException("Membership", accountId));
    }

    /** The ids and their rows come from one snapshot, so a row that is deleted in between does not fail the page. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Membership> listMembers(
            long workspaceId, @Nullable String query, @Nullable Long teamId, boolean activeOnly, Pageable pageable) {
        var filters = new MemberListParams(query, teamId, activeOnly, false, false, false, null, null);
        return search(workspaceId, filters, false, List.of(), null, pageable);
    }

    public record DirectoryMember(long accountId, boolean hidden, boolean left) {
        private static DirectoryMember from(Membership member) {
            return new DirectoryMember(
                    Objects.requireNonNull(member.getAccountId()), member.isHidden(), member.getLeftAt() != null);
        }
    }

    @Transactional(readOnly = true)
    public DirectoryMember directoryMember(long workspaceId, long accountId) {
        return DirectoryMember.from(requireMembership(workspaceId, accountId));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<DirectoryMember> listDirectoryMembers(
            long workspaceId,
            @Nullable String query,
            @Nullable Long teamId,
            boolean withoutTeam,
            Collection<Long> excludedTeams,
            Pageable pageable) {
        var filters = new MemberListParams(query, teamId, false, false, false, withoutTeam, null, null);
        return search(workspaceId, filters, !access.isAdmin(), excludedTeams, null, pageable)
                .map(DirectoryMember::from);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Membership> adminPage(
            long workspaceId, MemberListParams filters, @Nullable Collection<Long> matches, Pageable pageable) {
        return search(workspaceId, filters, false, List.of(), matches, pageable);
    }

    private Page<Membership> search(
            long workspaceId,
            MemberListParams filters,
            boolean visibleCurrentOnly,
            Collection<Long> excludedTeams,
            @Nullable Collection<Long> matches,
            Pageable pageable) {
        var query = filters.q();
        var teamId = filters.team();
        boolean withoutTeam = Boolean.TRUE.equals(filters.withoutTeam());
        var order = pageable.getSort().stream()
                .map(key -> {
                    var field = switch (key.getProperty()) {
                        case "name" -> MembershipSearch.Field.NAME;
                        case "username" -> MembershipSearch.Field.USERNAME;
                        case "joinedAt" -> MembershipSearch.Field.JOINED;
                        // Every member reads this list, so it sorts by nothing that the list does not show them.
                        default ->
                            throw new PropertyReferenceException(
                                    key.getProperty(), TypeInformation.of(Membership.class), List.of());
                    };
                    return new MembershipSearch.Order(field, key.getDirection());
                })
                .toList();
        if (matches != null && matches.isEmpty()) return Page.empty(pageable);
        var filter = new MembershipSearch.Filter(
                workspaceId,
                provider.findIdentityProviderId(workspaceId).orElse(null),
                teamId == null && !withoutTeam
                        ? null
                        : workspaces
                                .findById(workspaceId)
                                .map(Workspace::getOrganizationId)
                                .orElse(null),
                query == null || query.isBlank() ? null : query.strip(),
                teamId,
                Boolean.TRUE.equals(filters.active()) || filters.filter() == MemberFilter.OUTSIDE_REVIEW_SCOPE,
                Boolean.TRUE.equals(filters.hidden()),
                Boolean.TRUE.equals(filters.former()),
                visibleCurrentOnly,
                withoutTeam,
                excludedTeams.isEmpty() ? List.of(-1L) : excludedTeams,
                access.isAdmin(),
                filters.filter() == MemberFilter.NOT_SIGNED_IN,
                filters.accountId(),
                matches);
        var ids = memberSearch.findMembers(filter, order, pageable);
        var rows = new HashMap<Long, Membership>();
        if (ids.hasContent()) {
            for (var member : memberships.findMembersByAccountIds(workspaceId, ids.getContent())) {
                rows.put(Objects.requireNonNull(member.getAccountId()), member);
            }
        }
        return ids.map(id -> Objects.requireNonNull(rows.get(id)));
    }

    /**
     * Whether each current member answered the public activity question here, by account, for a
     * workspace admin where the workspace publishes public activity. It never says which way: an
     * admin learns who is pending, not who hid. Anyone else reads nothing, and a former member is no
     * longer asked here.
     */
    @Transactional(readOnly = true)
    public Map<Long, Boolean> publicActivityAnswered(long workspaceId, Collection<Membership> members) {
        var current =
                members.stream().filter(member -> member.getLeftAt() == null).toList();
        if (current.isEmpty() || !access.isAdmin() || !publishesPublicActivity(workspaceId)) return Map.of();
        Map<Long, Boolean> answered = new HashMap<>();
        for (var member : current) {
            answered.put(Objects.requireNonNull(member.getAccountId()), member.isPublicActivitySeen());
        }
        return answered;
    }

    private boolean publishesPublicActivity(long workspaceId) {
        return publicActivityPolicy.allowed()
                && workspaces
                        .findById(workspaceId)
                        .filter(workspace -> workspace.getStatus() == Workspace.WorkspaceStatus.ACTIVE
                                && Boolean.TRUE.equals(workspace.getPublicActivityEnabled()))
                        .isPresent();
    }

    private Workspace lockForMembershipChange(Long workspaceId) {
        return workspaces
                .findByIdForUpdate(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));
    }

    static WorkspaceAuditSnapshots.RoleSnapshot snapshot(Membership member) {
        return new WorkspaceAuditSnapshots.RoleSnapshot(
                member.getRole().name(),
                member.isHidden(),
                member.getRoleSource().name());
    }
}
