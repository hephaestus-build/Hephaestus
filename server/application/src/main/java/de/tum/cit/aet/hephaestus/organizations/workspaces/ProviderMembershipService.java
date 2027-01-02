package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.account.spi.HumanAccount;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.organizations.workspaces.audit.WorkspaceAuditSnapshots;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectionPeople;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongPredicate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class ProviderMembershipService implements ProviderMembers {
    private final MembershipRepository memberships;
    private final WorkspaceRepository workspaces;
    private final ConnectedProvider provider;
    private final MembershipAudit audit;
    private final ObjectProvider<PeopleRegistry> people;
    private final Clock clock;
    private final MembershipDecisions decisions;
    private final GitProviderRegistry providers;
    private final ConnectionPeople connections;

    HumanAccount humanForUser(long scmUserId) {
        return humanFor(requireHuman(scmUserId));
    }

    private GitProviderRegistry.ActorProfile requireHuman(long scmUserId) {
        var actor = providers.actors(List.of(scmUserId)).get(scmUserId);
        if (actor == null || !actor.human()) throw new InvalidInputException("A human provider account is required.");
        return actor;
    }

    private HumanAccount humanFor(GitProviderRegistry.ActorProfile actor) {
        return people.getObject()
                .ensureHuman(new PersonIdentity(actor.serverId(), actor.providerUserKey(), null), actor.displayName());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int apply(ProviderSync sync, long connectionId, Update update) {
        if (!sync.admits(connectionId)) return 0;
        boolean setsRoles = sync.setsRoles(connectionId);
        if (!sync.active()) {
            boolean reduction = update instanceof AtMost
                    || (update instanceof One one && one.role().isEmpty());
            if (sync.workspace().getStatus() != Workspace.WorkspaceStatus.SUSPENDED || !reduction) return 0;
        }
        return switch (update) {
            case Complete(var roles) -> {
                syncWorkspaceMembers(sync, connectionId, roles);
                yield roles.size();
            }
            case Incomplete(var named, var listed) -> ensureMemberships(sync, connectionId, named, listed);
            case One(var userId, var role) -> {
                applyProviderGrant(
                        sync,
                        connectionId,
                        userId,
                        role.map(ProviderMembershipService::workspaceRole).orElse(null));
                yield 1;
            }
            case AtMost(var userId, var role) -> {
                if (setsRoles) lowerRole(sync, userId, workspaceRole(role));
                yield 1;
            }
        };
    }

    private static Membership.WorkspaceRole workspaceRole(Role role) {
        return switch (role) {
            case ADMIN -> Membership.WorkspaceRole.ADMIN;
            case MEMBER -> Membership.WorkspaceRole.MEMBER;
        };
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
    private int ensureMemberships(ProviderSync sync, long connectionId, Set<Long> scmUserIds, Set<Long> listedUserIds) {
        Workspace workspace = sync.workspace();
        boolean initialImport = sync.setsRoles(connectionId) && isInitialImport(workspace, connectionId);
        int added = 0;
        var listedHere = new HashSet<Long>();
        var profiles = providers.actors(scmUserIds);
        for (long scmUserId : scmUserIds) {
            var actor = profiles.get(scmUserId);
            if (actor == null || !actor.human() || !sync.holds(actor)) continue;
            switch (humanFor(actor)) {
                case HumanAccount.Ensured ensured -> {
                    long accountId = ensured.accountId();
                    var member = decisions.find(workspace, accountId);
                    boolean listed = listedUserIds.contains(scmUserId);
                    if (!(MembershipDecisions.answer(accountId, member, new MembershipRequest.NamedByProvider(listed))
                            instanceof MembershipRequest.Change change)) {
                        // The stored roster can be old, so it alone says nothing about a person who is not a member.
                        if (member != null && (listed || member.getLeftAt() == null)) listedHere.add(accountId);
                        continue;
                    }
                    if (member == null) {
                        // It replaces no row that a concurrent insertion wrote after the read.
                        if (memberships.insertIfAbsent(
                                        workspace.getId(),
                                        accountId,
                                        change.after().role().name(),
                                        false,
                                        false)
                                == 0) continue;
                        member = Objects.requireNonNull(decisions.find(workspace, accountId));
                        listedHere.add(accountId);
                    } else {
                        boolean contributor = member.isNeverJoined();
                        member.become(change.after(), clock.instant());
                        listedHere.add(accountId);
                        // The row of a hidden contributor becomes the membership without a record of its own.
                        if (contributor) continue;
                    }
                    recordProviderGrant(member, initialImport);
                    added++;
                }
                case HumanAccount.Refused refused -> {
                    // A disabled identity is skipped and keeps whatever grant it has; only an erasure ends one. The
                    // erasure's own membership step removes an erased owner's membership.
                    Long accountId = refused.existingAccountId();
                    if (refused.reason() == HumanAccount.Refusal.DISABLED || accountId == null) continue;
                    var member = decisions.find(workspace, accountId);
                    if (member != null) depart(member, sync::mayDepart);
                }
            }
        }
        connections.list(workspace.getId(), connectionId, listedHere);
        return added;
    }

    private void syncWorkspaceMembers(ProviderSync sync, long connectionId, Map<Long, Role> providerRoles) {
        Workspace workspace = sync.workspace();
        boolean setsRoles = sync.setsRoles(connectionId);
        boolean initialImport = setsRoles && isInitialImport(workspace, connectionId);
        Map<Long, Membership.WorkspaceRole> desired = new HashMap<>();
        Set<Long> untouched = new HashSet<>();
        Set<Long> erased = new HashSet<>();
        var profiles = providers.actors(providerRoles.keySet());
        for (var entry : providerRoles.entrySet()) {
            var actor = profiles.get(entry.getKey());
            if (actor == null || !actor.human()) continue;
            if (!sync.holds(actor)) {
                // Listed after the sync chose whom to hold: the next sync decides this person's grant.
                people.getObject()
                        .findHuman(new PersonIdentity(actor.serverId(), actor.providerUserKey(), null))
                        .ifPresent(untouched::add);
                continue;
            }
            // An erased person is left out, so the departure below ends a grant they still hold, unless an erasure is
            // deleting their account. A disabled identity keeps its grant unchanged. Everyone else's grants still apply
            // (#6185).
            var role = workspaceRole(entry.getValue());
            switch (humanFor(actor)) {
                case HumanAccount.Ensured ensured ->
                    desired.merge(ensured.accountId(), role, Membership.WorkspaceRole::highest);
                case HumanAccount.Refused refused -> {
                    if (refused.existingAccountId() != null)
                        (refused.reason() == HumanAccount.Refusal.DISABLED ? untouched : erased)
                                .add(refused.existingAccountId());
                }
            }
        }
        var listedHere = new HashSet<Long>();
        desired.forEach((accountId, role) -> {
            if (grant(sync, connectionId, accountId, decisions.find(workspace, accountId), role, initialImport))
                listedHere.add(accountId);
        });
        connections.list(workspace.getId(), connectionId, listedHere);
        var listed = connections.listed(workspace.getId(), connectionId);
        var gone = new HashSet<Long>();
        for (var member : memberships.findByWorkspace_Id(workspace.getId())) {
            long accountId = Objects.requireNonNull(member.getAccountId());
            if (desired.containsKey(accountId) || untouched.contains(accountId)) continue;
            if (erased.contains(accountId)) depart(member, sync::mayDepart);
            // The connection that sets roles names every member, so its list also ends a membership that nothing holds.
            else if ((setsRoles || listed.here().contains(accountId))
                    && drop(member, listed, setsRoles, sync::mayDepart)
                    && listed.here().contains(accountId)) gone.add(accountId);
        }
        connections.unlist(workspace.getId(), connectionId, gone);
        if (!setsRoles) return;
        workspace.setMembersSyncedAt(clock.instant());
        workspaces.save(workspace);
    }

    /** A replacement source connection has an initial roster of its own. */
    private boolean isInitialImport(Workspace workspace, long connectionId) {
        Instant synced = workspace.getMembersSyncedAt();
        return synced == null
                || provider.findConnectedAt(workspace.getId(), connectionId)
                        .filter(synced::isBefore)
                        .isPresent();
    }

    /**
     * Applies one person's provider role, or their departure for a {@code null} role. A departure never creates an
     * account. An erased person departs too, and so does the owner of a disabled identity. A role for a disabled
     * identity is skipped and keeps its grant (#6185). An account that an erasure is deleting does not depart: the
     * erasure removes that membership, and a departure written now would outlive it (#6797).
     */
    private void applyProviderGrant(
            ProviderSync sync, long connectionId, long scmUserId, Membership.@Nullable WorkspaceRole role) {
        Workspace workspace = sync.workspace();
        var actor = requireHuman(scmUserId);
        if (role != null && !sync.holds(actor))
            throw new IllegalStateException("A provider sync grants only a person whose fence it holds");
        Optional<Long> account;
        // An erased person departs: their effective role is none, whatever the provider lists.
        boolean erased = false;
        if (role == null) {
            account = people.getObject().findHuman(new PersonIdentity(actor.serverId(), actor.providerUserKey(), null));
        } else {
            switch (humanFor(actor)) {
                case HumanAccount.Ensured ensured -> account = Optional.of(ensured.accountId());
                case HumanAccount.Refused refused -> {
                    // A disabled identity is skipped with its grant unchanged; an erased person departs.
                    if (refused.reason() == HumanAccount.Refusal.DISABLED) return;
                    account = Optional.ofNullable(refused.existingAccountId());
                    erased = true;
                }
            }
        }
        if (account.isEmpty()) return;
        long accountId = account.get();
        var member = decisions.find(workspace, accountId);
        if (role != null && !erased) {
            if (grant(sync, connectionId, accountId, member, role, false))
                connections.list(workspace.getId(), connectionId, List.of(accountId));
        } else if (member != null && erased) depart(member, sync::mayDepart);
        else if (member != null
                && drop(
                        member,
                        connections.listed(workspace.getId(), connectionId),
                        sync.setsRoles(connectionId),
                        sync::mayDepart)) connections.unlist(workspace.getId(), connectionId, List.of(accountId));
    }

    private void lowerRole(ProviderSync sync, long scmUserId, Membership.WorkspaceRole role) {
        Workspace workspace = sync.workspace();
        var actor = requireHuman(scmUserId);
        people.getObject()
                .findHuman(new PersonIdentity(actor.serverId(), actor.providerUserKey(), null))
                .map(accountId -> decisions.find(workspace, accountId))
                .filter(member -> member.getLeftAt() == null
                        && member.getRole() != role
                        && member.getRole().isAtLeast(role))
                .ifPresent(member -> {
                    long accountId = Objects.requireNonNull(member.getAccountId());
                    // An erasure that is deleting the account removes the membership itself.
                    if (sync.mayDepart(accountId)) applyProviderRole(workspace, accountId, member, role, false);
                });
    }

    /**
     * The connection lists the person. Only the connection that sets roles changes the role of a current member.
     *
     * @return whether the person has a membership, so the caller can store that the connection lists them
     */
    private boolean grant(
            ProviderSync sync,
            long connectionId,
            long accountId,
            @Nullable Membership existing,
            Membership.WorkspaceRole role,
            boolean initialImport) {
        var workspace = sync.workspace();
        if (sync.setsRoles(connectionId)) applyProviderRole(workspace, accountId, existing, role, initialImport);
        else if (existing == null || existing.getLeftAt() != null)
            applyProviderRole(workspace, accountId, existing, Membership.WorkspaceRole.MEMBER, initialImport);
        return existing != null || decisions.find(workspace, accountId) != null;
    }

    private void applyProviderRole(
            Workspace workspace,
            long accountId,
            @Nullable Membership existing,
            Membership.WorkspaceRole role,
            boolean initialImport) {
        if (!(MembershipDecisions.answer(accountId, existing, new MembershipRequest.ListedByProvider(role))
                instanceof MembershipRequest.Change change)) return;
        var before = existing == null || existing.getLeftAt() != null ? null : MembershipService.snapshot(existing);
        var member = decisions.store(workspace, accountId, existing, change);
        if (before == null) recordProviderGrant(member, initialImport);
        else recordProviderRoleChange(member, before, initialImport);
    }

    /**
     * The connection gives the membership no more. It ends unless another connection, an invitation or an owner role
     * holds it. An admin whom only the provider made then stays as a member. If the account row is busy, everything
     * stays as it is, and so the next sync decides again.
     *
     * @param listed who the connections of the workspace list
     * @param setsRoles whether this connection decided the provider's roles
     * @return whether the caller removes the person from the list of this connection
     */
    boolean drop(Membership member, ConnectionPeople.Listed listed, boolean setsRoles, LongPredicate mayDepart) {
        long accountId = Objects.requireNonNull(member.getAccountId());
        boolean held = member.isJoinedDirectly() || listed.elsewhere().contains(accountId);
        if (member.getLeftAt() == null && !held) {
            if (member.getRole() != Membership.WorkspaceRole.OWNER && !depart(member, mayDepart)) return false;
        } else if (member.getLeftAt() == null
                && setsRoles
                && member.getRole() == Membership.WorkspaceRole.ADMIN
                && member.getRoleSource() == Membership.RoleSource.PROVIDER) {
            if (!mayDepart.test(accountId)) return false;
            applyProviderRole(member.getWorkspace(), accountId, member, Membership.WorkspaceRole.MEMBER, false);
        }
        return true;
    }

    /** @return whether the membership has ended */
    private boolean depart(Membership member, LongPredicate mayDepart) {
        long accountId = Objects.requireNonNull(member.getAccountId());
        if (!(MembershipDecisions.answer(accountId, member, new MembershipRequest.DroppedByProvider())
                instanceof MembershipRequest.Change change)) return member.getLeftAt() != null;
        if (!mayDepart.test(accountId)) return false;
        member.become(change.after(), clock.instant());
        recordProviderDeparture(member);
        return true;
    }

    private void recordProviderGrant(Membership member, boolean initialImport) {
        var entry = ConfigAuditEntry.created(
                ConfigAuditEntityType.WORKSPACE_ROLE,
                Objects.requireNonNull(member.getAccountId()),
                member.getWorkspace().getId(),
                MembershipService.snapshot(member));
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
                        MembershipService.snapshot(member)),
                member,
                member.getRole(),
                null);
    }

    private void recordProviderRoleChange(
            Membership member, WorkspaceAuditSnapshots.RoleSnapshot before, boolean initialImport) {
        var entry = ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_ROLE,
                Objects.requireNonNull(member.getAccountId()),
                member.getWorkspace().getId(),
                before,
                MembershipService.snapshot(member));
        if (initialImport) audit.record(entry);
        else
            audit.roleChanged(
                    entry,
                    member,
                    before.role() == null ? null : Membership.WorkspaceRole.valueOf(before.role()),
                    null);
    }
}
