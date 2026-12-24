package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.HumanAccount;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.HumanAccountRefusedException;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.WorkspaceOwnerChangeAssurance;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.workspaces.audit.WorkspaceAuditSnapshots;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.exception.InsufficientWorkspacePermissionsException;
import de.tum.cit.aet.hephaestus.workspaces.exception.LastOwnerRemovalException;
import de.tum.cit.aet.hephaestus.workspaces.exception.OwnerRoleFollowsNoProviderException;
import de.tum.cit.aet.hephaestus.workspaces.instance.PublicActivityPolicy;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.core.PropertyReferenceException;
import org.springframework.data.core.TypeInformation;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.JpaSort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
public class MembershipService {
    private static final String ERASING =
            "a.status IN (de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.Status.DELETING,"
                    + "de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.Status.DELETED)";

    private final MembershipRepository memberships;
    private final WorkspaceRepository workspaces;
    private final WorkspaceSourceConnection sources;
    private final MembershipAudit audit;
    private final WorkspaceAccessService access;
    private final ObjectProvider<PeopleRegistry> people;
    private final Clock clock;
    private final AccountDirectory accounts;
    private final GitProviderRegistry providers;
    private final MembershipSearch memberSearch;
    private final PublicActivityPolicy publicActivityPolicy;
    // Only the server role changes roles over HTTP; the other roles never reach a gated change.
    private final ObjectProvider<WorkspaceOwnerChangeAssurance> ownerChangeAssurance;

    /**
     * The account of a human provider user, created unclaimed if needed. A refusal throws, and does not mark the
     * caller's transaction rollback-only: an optional caller, such as a default admin, catches it and commits the
     * rest of its work (#6185).
     */
    @Transactional(noRollbackFor = HumanAccountRefusedException.class)
    public long accountIdForUser(long scmUserId) {
        var actor = providers.actors(List.of(scmUserId)).get(scmUserId);
        if (actor == null || !actor.human()) throw new InvalidInputException("A human provider account is required.");
        return humanFor(actor).requireAccountId();
    }

    private HumanAccount humanFor(GitProviderRegistry.ActorProfile actor) {
        return people.getObject()
                .ensureHuman(
                        new PersonIdentity(actor.providerId(), actor.providerUserKey(), null), actor.displayName());
    }

    /**
     * Adds each provider member who never was a member. One who was returns only if the provider listed them now, and
     * not if they left themselves. A person who takes no account, such as an erased one, is skipped, and a grant their
     * stored account still holds ends: this is the one change besides additions that a partial listing may make (#6185).
     * An account that an erasure is deleting keeps its grant, which the erasure removes (#6797).
     *
     * @param scmUserIds the people whom the stored roster or teams name, also those whom the provider lists no more
     * @param listedUserIds the people whom the provider listed in this sync
     */
    public int ensureMemberships(ProviderSync sync, Set<Long> scmUserIds, Set<Long> listedUserIds) {
        Workspace workspace = sync.workspace();
        boolean initialImport = isInitialImport(workspace);
        int added = 0;
        var profiles = providers.actors(scmUserIds);
        for (long scmUserId : scmUserIds) {
            var actor = profiles.get(scmUserId);
            if (actor == null || !actor.human() || !sync.holds(actor)) continue;
            switch (humanFor(actor)) {
                case HumanAccount.Ensured ensured -> {
                    long accountId = ensured.accountId();
                    boolean inserted = memberships.insertIfAbsent(
                                    workspace.getId(), accountId, Membership.WorkspaceRole.MEMBER.name(), false)
                            == 1;
                    var member = memberships
                            .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId)
                            .orElseThrow();
                    if (!inserted) {
                        // The role of a member stays, and so does the departure of one who left themselves.
                        if (!listedUserIds.contains(scmUserId) || member.getLeftAt() == null || member.endedByPerson())
                            continue;
                        applyProviderRole(member, Membership.WorkspaceRole.MEMBER, true);
                        member.setLeftAt(null);
                    }
                    recordProviderGrant(member, initialImport);
                    added++;
                }
                case HumanAccount.Refused refused -> {
                    // A disabled identity is skipped and keeps whatever grant it has; only an erasure ends one. An
                    // owner keeps the role, as everywhere in provider sync: the erasure's own membership step removes
                    // an erased owner's membership.
                    Long accountId = refused.existingAccountId();
                    if (refused.reason() == HumanAccount.Refusal.DISABLED
                            || accountId == null
                            || !sync.mayDepart(accountId)) continue;
                    memberships
                            .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId)
                            .filter(member ->
                                    member.getLeftAt() == null && member.getRole() != Membership.WorkspaceRole.OWNER)
                            .ifPresent(member -> {
                                member.departByProvider(clock.instant());
                                recordProviderDeparture(member);
                            });
                }
            }
        }
        return added;
    }

    public void syncWorkspaceMembers(ProviderSync sync, Map<Long, Membership.WorkspaceRole> providerRoles) {
        Workspace workspace = sync.workspace();
        boolean initialImport = isInitialImport(workspace);
        Map<Long, Membership.WorkspaceRole> desired = new HashMap<>();
        Set<Long> untouched = new HashSet<>();
        var profiles = providers.actors(providerRoles.keySet());
        for (var entry : providerRoles.entrySet()) {
            var actor = profiles.get(entry.getKey());
            if (actor == null || !actor.human()) continue;
            if (!sync.holds(actor)) {
                // Listed after the sync chose whom to hold: the next sync decides this person's grant.
                people.getObject()
                        .findHuman(new PersonIdentity(actor.providerId(), actor.providerUserKey(), null))
                        .ifPresent(untouched::add);
                continue;
            }
            // An erased person is left out, so the departure below ends a grant they still hold, unless an erasure is
            // deleting their account. A disabled identity keeps its grant unchanged. Everyone else's grants still apply
            // (#6185).
            Membership.WorkspaceRole role = entry.getValue();
            switch (humanFor(actor)) {
                case HumanAccount.Ensured ensured ->
                    desired.merge(ensured.accountId(), role, Membership.WorkspaceRole::highest);
                case HumanAccount.Refused refused -> {
                    if (refused.reason() == HumanAccount.Refusal.DISABLED && refused.existingAccountId() != null)
                        untouched.add(refused.existingAccountId());
                }
            }
        }
        for (var entry : desired.entrySet()) {
            var existing = memberships.findByWorkspace_IdAndId_AccountId(workspace.getId(), entry.getKey());
            if (existing.isEmpty()) {
                var member = createMembership(workspace, entry.getKey(), entry.getValue());
                recordProviderGrant(member, initialImport);
            } else if (!existing.get().endedByPerson()) {
                var member = existing.get();
                var before = snapshot(member);
                boolean rejoining = member.getLeftAt() != null;
                applyProviderRole(member, entry.getValue(), rejoining);
                member.setLeftAt(null);
                if (rejoining) recordProviderGrant(member, initialImport);
                else recordProviderRoleChange(member, before, initialImport);
            }
        }
        for (var member : memberships.findByWorkspace_Id(workspace.getId())) {
            if (member.getRole() != Membership.WorkspaceRole.OWNER
                    && !desired.containsKey(member.getAccountId())
                    && !untouched.contains(member.getAccountId())
                    && member.getLeftAt() == null
                    && sync.mayDepart(Objects.requireNonNull(member.getAccountId()))) {
                member.departByProvider(clock.instant());
                recordProviderDeparture(member);
            }
        }
        workspace.setMembersSyncedAt(clock.instant());
        workspaces.save(workspace);
    }

    /** A replacement source connection has an initial roster of its own. */
    private boolean isInitialImport(Workspace workspace) {
        Instant synced = workspace.getMembersSyncedAt();
        return synced == null
                || sources.activeCreatedAt(workspace.getId())
                        .filter(synced::isBefore)
                        .isPresent();
    }

    /**
     * Applies one person's provider role, or their departure for a {@code null} role. A departure never creates an
     * account. An erased person departs too, and so does the owner of a disabled identity. A role for a disabled
     * identity is skipped and keeps its grant (#6185). An account that an erasure is deleting does not depart: the
     * erasure removes that membership, and a departure written now would outlive it (#6797).
     */
    public void applyProviderGrant(ProviderSync sync, Long scmUserId, Membership.@Nullable WorkspaceRole role) {
        Workspace workspace = sync.workspace();
        var actor = providers.actors(List.of(scmUserId)).get(scmUserId);
        if (actor == null || !actor.human()) throw new InvalidInputException("A human provider account is required.");
        if (role != null && !sync.holds(actor))
            throw new IllegalStateException("A provider sync grants only a person whose fence it holds");
        Optional<Long> account;
        // An erased person departs: their effective role is none, whatever the provider lists.
        Membership.@Nullable WorkspaceRole granted = role;
        if (role == null) {
            account =
                    people.getObject().findHuman(new PersonIdentity(actor.providerId(), actor.providerUserKey(), null));
        } else {
            switch (humanFor(actor)) {
                case HumanAccount.Ensured ensured -> account = Optional.of(ensured.accountId());
                case HumanAccount.Refused refused -> {
                    // A disabled identity is skipped with its grant unchanged; an erased person departs.
                    if (refused.reason() == HumanAccount.Refusal.DISABLED) return;
                    account = Optional.ofNullable(refused.existingAccountId());
                    granted = null;
                }
            }
        }
        if (account.isEmpty()) return;
        long accountId = account.get();
        var existing = memberships.findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId);
        if (existing.isPresent() && existing.get().getRole() == Membership.WorkspaceRole.OWNER) return;
        if (existing.filter(Membership::endedByPerson).isPresent()) return;
        if (granted == null) {
            if (!sync.mayDepart(accountId)) return;
            existing.filter(member -> member.getLeftAt() == null).ifPresent(member -> {
                member.departByProvider(clock.instant());
                recordProviderDeparture(member);
            });
        } else if (existing.isPresent()) {
            var member = existing.get();
            var before = snapshot(member);
            boolean rejoining = member.getLeftAt() != null;
            applyProviderRole(member, granted, rejoining);
            member.setLeftAt(null);
            if (rejoining) recordProviderGrant(member, false);
            else recordProviderRoleChange(member, before, false);
        } else recordProviderGrant(createMembership(workspace, accountId, granted), false);
    }

    /**
     * Sets the provider's role unless a person decided this member's role. A member who comes back starts again from
     * the provider's role: an override does not outlive the membership it was made for. An owner keeps the role.
     */
    private static void applyProviderRole(Membership member, Membership.WorkspaceRole role, boolean rejoining) {
        if (member.getRole() == Membership.WorkspaceRole.OWNER) return;
        if (rejoining) member.setRoleSource(Membership.RoleSource.PROVIDER);
        if (member.getRoleSource() == Membership.RoleSource.PROVIDER) member.setRole(role);
    }

    private void recordProviderGrant(Membership member, boolean initialImport) {
        var entry = ConfigAuditEntry.created(
                ConfigAuditEntityType.WORKSPACE_ROLE,
                Objects.requireNonNull(member.getAccountId()),
                member.getWorkspace().getId(),
                snapshot(member));
        // Silent until the connection's first full roster is imported. Later discoveries and returns are changes.
        if (initialImport) audit.record(entry);
        else audit.roleChanged(entry, member, null, null);
    }

    private void recordProviderDeparture(Membership member) {
        audit.roleChanged(
                ConfigAuditEntry.deleted(
                        ConfigAuditEntityType.WORKSPACE_ROLE,
                        Objects.requireNonNull(member.getAccountId()),
                        member.getWorkspace().getId(),
                        snapshot(member)),
                member,
                member.getRole(),
                null);
    }

    private void recordProviderRoleChange(
            Membership member, WorkspaceAuditSnapshots.RoleSnapshot before, boolean initialImport) {
        var after = snapshot(member);
        if (!before.equals(after)) {
            var entry = ConfigAuditEntry.updated(
                    ConfigAuditEntityType.WORKSPACE_ROLE,
                    Objects.requireNonNull(member.getAccountId()),
                    member.getWorkspace().getId(),
                    before,
                    after);
            if (initialImport) audit.record(entry);
            else
                audit.roleChanged(
                        entry,
                        member,
                        before.role() == null ? null : Membership.WorkspaceRole.valueOf(before.role()),
                        null);
        }
    }

    public Membership createMembership(Workspace workspace, Long accountId, Membership.WorkspaceRole role) {
        var existing = memberships.findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId);
        if (existing.isPresent()) {
            var member = existing.get();
            if (member.getLeftAt() == null) throw new InvalidInputException("This account is already a member.");
            member.setLeftAt(null);
            member.setRoleSource(Membership.RoleSource.PROVIDER);
            member.setRole(role);
            return memberships.save(member);
        }
        var account = accounts.find(accountId);
        if (account.isEmpty()) throw new EntityNotFoundException("Account", accountId);
        var member = new Membership();
        member.setWorkspace(workspace);
        member.setId(new Membership.Id(workspace.getId(), accountId));
        member.setRole(role);
        return memberships.save(member);
    }

    /** Gives a current member another role, or brings an ended membership back with this role. */
    public Membership assignRole(Long workspaceId, Long accountId, Membership.WorkspaceRole role) {
        var workspace = lockForMembershipChange(workspaceId);
        // Before every other check, so the answer for an account that never was a member is always the same.
        var member = memberships
                .findByWorkspace_IdAndId_AccountId(workspaceId, accountId)
                .filter(row -> !row.isNeverJoined())
                .orElseThrow(() -> new EntityNotFoundException("Account", accountId));
        authorizeRoleChange(workspace, accountId, member, role);
        var before = snapshot(member);
        var previousRole = member.getLeftAt() == null ? member.getRole() : null;
        member.setRole(role);
        member.setRoleSource(Membership.RoleSource.PERSON);
        member.setLeftAt(null);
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
        var member = requireMembership(workspaceId, accountId);
        if (member.getLeftAt() != null) throw new EntityNotFoundException("Membership", accountId);
        if (member.getRole() == Membership.WorkspaceRole.OWNER)
            throw new OwnerRoleFollowsNoProviderException(workspace.getWorkspaceSlug());
        // The role itself does not change now; the next sync changes it, and sync never makes or unmakes an owner.
        authorizeRoleChange(workspace, accountId, member, member.getRole());
        if (member.getRoleSource() == Membership.RoleSource.PROVIDER) return member;
        var before = snapshot(member);
        member.setRoleSource(Membership.RoleSource.PROVIDER);
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_ROLE, accountId, workspaceId, before, snapshot(member)));
        return memberships.save(member);
    }

    public void removeMembership(Long workspaceId, Long accountId) {
        var workspace = lockForMembershipChange(workspaceId);
        var member = requireMembership(workspaceId, accountId);
        authorizeRoleChange(workspace, accountId, member, null);
        // An admin's removal also refuses the person's way back through every team project join link that exists now.
        audit.removedByAdmin(workspaceId, accountId);
        if (member.getLeftAt() != null) {
            audit.confirmDeparture(workspaceId, accountId);
            return;
        }
        member.setLeftAt(clock.instant());
        // A removal is undone by the provider: the next sync adds back a person it still lists. An owner's role is
        // always a person's, so a removed owner stays out.
        if (member.getRole() != Membership.WorkspaceRole.OWNER) member.setRoleSource(Membership.RoleSource.PROVIDER);
        audit.roleChanged(
                ConfigAuditEntry.deleted(
                        ConfigAuditEntityType.WORKSPACE_ROLE, accountId, workspaceId, snapshot(member)),
                member,
                member.getRole(),
                CurrentAccount.idOrNull());
    }

    /**
     * The member ends their own membership. Provider sync does not bring it back; a workspace admin can. The last
     * owner cannot leave, because a workspace without an owner has nobody who can delete it or name a new owner.
     * Leaving lowers the member's own role, so it needs no recent sign-in.
     */
    public void leave(Long workspaceId, Long accountId) {
        var workspace = lockForMembershipChange(workspaceId);
        var member = requireMembership(workspaceId, accountId);
        if (member.getLeftAt() != null) {
            audit.confirmDeparture(workspaceId, accountId);
            return;
        }
        requireNotLastOwner(workspace, member);
        member.setLeftAt(clock.instant());
        member.setRoleSource(Membership.RoleSource.PERSON);
        audit.roleChanged(
                ConfigAuditEntry.deleted(
                        ConfigAuditEntityType.WORKSPACE_ROLE, accountId, workspaceId, snapshot(member)),
                member,
                member.getRole(),
                accountId);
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

    /** As {@link #holdStandingMembership}, without a wait. The second read tells a row that the lock skipped from none. */
    @Transactional(propagation = Propagation.MANDATORY)
    public WorkspaceLocks.Hold tryHoldStandingMembership(long workspaceId, long accountId) {
        boolean held =
                !memberships.lockForShareOrSkip(workspaceId, List.of(accountId)).isEmpty();
        if (!memberships.isCurrentMember(workspaceId, accountId)) return WorkspaceLocks.Hold.INACTIVE;
        return held ? WorkspaceLocks.Hold.ACTIVE : WorkspaceLocks.Hold.BUSY;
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

    @Transactional(readOnly = true)
    public Page<Membership> listMembers(
            long workspaceId, @Nullable String query, @Nullable Long teamId, boolean activeOnly, Pageable pageable) {
        Sort sort = Sort.unsorted();
        for (var order : pageable.getSort()) {
            sort = sort.and(
                    switch (order.getProperty()) {
                        // A member whose erasure runs or failed sorts as the nameless row the list shows.
                        case "name" ->
                            JpaSort.unsafe(
                                    order.getDirection(),
                                    "LOWER(CASE WHEN " + ERASING
                                            + " THEN 'Unnamed account' ELSE COALESCE(NULLIF(TRIM(a.displayName),''),"
                                            + "NULLIF(TRIM(u.name),''),NULLIF(TRIM(u.login),''),'Unnamed account') END)");
                        case "username" ->
                            JpaSort.unsafe(
                                    order.getDirection(), "CASE WHEN " + ERASING + " THEN NULL ELSE u.login END");
                        case "joinedAt" -> Sort.by(order);
                        // Every member reads this list, so it sorts by nothing that the list does not show them.
                        default ->
                            throw new PropertyReferenceException(
                                    order.getProperty(), TypeInformation.of(Membership.class), List.of());
                    });
        }
        var page = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort.and(Sort.by("id.accountId")));
        return memberSearch.findMembers(
                workspaceId,
                sources.activeIdentityProviderId(workspaceId).orElse(null),
                query == null || query.isBlank() ? null : query.strip(),
                teamId,
                activeOnly,
                page);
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

    /**
     * The one decision for a change of {@code accountId}'s role to {@code target}, where {@code null} removes the
     * member. Call it with the workspace that {@link #lockForMembershipChange} locked and the member read after the
     * lock, before anything changes. The caller must be allowed to manage both the current and the target role, and
     * the last owner stays. A change that grants an owner, or demotes or removes one, also needs a recent sign-in,
     * except when the caller lowers their own role.
     */
    public void authorizeRoleChange(
            Workspace workspace, long accountId, Membership member, Membership.@Nullable WorkspaceRole target) {
        if (target != null) requireCanManageRole(workspace, target);
        requireCanManageRole(workspace, member.getRole());
        if (target != Membership.WorkspaceRole.OWNER) requireNotLastOwner(workspace, member);
        var current = member.getLeftAt() != null ? null : member.getRole();
        boolean grantsOwner = target == Membership.WorkspaceRole.OWNER && current != Membership.WorkspaceRole.OWNER;
        boolean takesOwner = current == Membership.WorkspaceRole.OWNER && target != Membership.WorkspaceRole.OWNER;
        boolean lowersOwnRole = takesOwner && Long.valueOf(accountId).equals(CurrentAccount.idOrNull());
        if (grantsOwner || (takesOwner && !lowersOwnRole)) {
            ownerChangeAssurance.getObject().requireRecentSignIn(workspace.getId());
        }
    }

    private void requireCanManageRole(Workspace workspace, Membership.WorkspaceRole role) {
        var context = WorkspaceContextHolder.getContext();
        if (context == null || !workspace.getId().equals(context.id()) || !access.canManageRole(role))
            throw new InsufficientWorkspacePermissionsException(
                    workspace.getWorkspaceSlug(), "You cannot manage this role in this workspace.");
    }

    /** An owner whose account is not active cannot act as one, so they do not count as another owner. */
    private void requireNotLastOwner(Workspace workspace, Membership member) {
        if (member.getLeftAt() == null
                && member.getRole() == Membership.WorkspaceRole.OWNER
                && memberships.findOwnerAccountIds(workspace.getId()).stream()
                        .allMatch(owner -> owner.equals(member.getAccountId())))
            throw new LastOwnerRemovalException(workspace.getDisplayName());
    }

    static WorkspaceAuditSnapshots.RoleSnapshot snapshot(Membership member) {
        return new WorkspaceAuditSnapshots.RoleSnapshot(
                member.getRole().name(),
                member.isHidden(),
                member.getRoleSource().name());
    }
}
