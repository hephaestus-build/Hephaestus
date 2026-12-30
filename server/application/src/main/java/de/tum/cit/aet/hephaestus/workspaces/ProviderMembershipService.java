package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.HumanAccount;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.workspaces.audit.WorkspaceAuditSnapshots;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider;
import java.time.Clock;
import java.time.Instant;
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
                .ensureHuman(
                        new PersonIdentity(actor.providerId(), actor.providerUserKey(), null), actor.displayName());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int apply(ProviderSync sync, long connectionId, Update update) {
        if (!Objects.equals(sync.workspace().getMembershipConnectionId(), connectionId)) return 0;
        if (!sync.active()) {
            boolean reduction = update instanceof AtMost
                    || (update instanceof One one && one.role().isEmpty());
            if (sync.workspace().getStatus() != Workspace.WorkspaceStatus.SUSPENDED || !reduction) return 0;
        }
        return switch (update) {
            case Complete(var roles) -> {
                syncWorkspaceMembers(sync, roles);
                yield roles.size();
            }
            case Incomplete(var named, var listed) -> ensureMemberships(sync, named, listed);
            case One(var userId, var role) -> {
                applyProviderGrant(
                        sync,
                        userId,
                        role.map(ProviderMembershipService::workspaceRole).orElse(null));
                yield 1;
            }
            case AtMost(var userId, var role) -> {
                lowerRole(sync, userId, workspaceRole(role));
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
    private int ensureMemberships(ProviderSync sync, Set<Long> scmUserIds, Set<Long> listedUserIds) {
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
                    var member = decisions.find(workspace, accountId);
                    var wish = new MembershipRequest.NamedByProvider(listedUserIds.contains(scmUserId));
                    if (!(MembershipDecisions.answer(accountId, member, wish)
                            instanceof MembershipRequest.Change change)) continue;
                    if (member == null) {
                        // It replaces no row that a concurrent insertion wrote after the read.
                        if (memberships.insertIfAbsent(
                                        workspace.getId(),
                                        accountId,
                                        change.after().role().name(),
                                        false)
                                == 0) continue;
                        member = Objects.requireNonNull(decisions.find(workspace, accountId));
                    } else {
                        boolean contributor = member.isNeverJoined();
                        member.become(change.after(), clock.instant());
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
                    if (refused.reason() == HumanAccount.Refusal.DISABLED
                            || accountId == null
                            || !sync.mayDepart(accountId)) continue;
                    var member = decisions.find(workspace, accountId);
                    if (member != null
                            && MembershipDecisions.answer(accountId, member, new MembershipRequest.DroppedByProvider())
                                    instanceof MembershipRequest.Change change) {
                        member.become(change.after(), clock.instant());
                        recordProviderDeparture(member);
                    }
                }
            }
        }
        return added;
    }

    private void syncWorkspaceMembers(ProviderSync sync, Map<Long, Role> providerRoles) {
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
            var role = workspaceRole(entry.getValue());
            switch (humanFor(actor)) {
                case HumanAccount.Ensured ensured ->
                    desired.merge(ensured.accountId(), role, Membership.WorkspaceRole::highest);
                case HumanAccount.Refused refused -> {
                    if (refused.reason() == HumanAccount.Refusal.DISABLED && refused.existingAccountId() != null)
                        untouched.add(refused.existingAccountId());
                }
            }
        }
        desired.forEach((accountId, role) ->
                applyProviderRole(workspace, accountId, decisions.find(workspace, accountId), role, initialImport));
        for (var member : memberships.findByWorkspace_Id(workspace.getId())) {
            long accountId = Objects.requireNonNull(member.getAccountId());
            if (!desired.containsKey(accountId) && !untouched.contains(accountId))
                departUnlessErasing(sync, accountId, member);
        }
        workspace.setMembersSyncedAt(clock.instant());
        workspaces.save(workspace);
    }

    /** A replacement source connection has an initial roster of its own. */
    private boolean isInitialImport(Workspace workspace) {
        Instant synced = workspace.getMembersSyncedAt();
        return synced == null
                || provider.findConnectedAt(
                                workspace.getId(), Objects.requireNonNull(workspace.getMembershipConnectionId()))
                        .filter(synced::isBefore)
                        .isPresent();
    }

    /**
     * Applies one person's provider role, or their departure for a {@code null} role. A departure never creates an
     * account. An erased person departs too, and so does the owner of a disabled identity. A role for a disabled
     * identity is skipped and keeps its grant (#6185). An account that an erasure is deleting does not depart: the
     * erasure removes that membership, and a departure written now would outlive it (#6797).
     */
    private void applyProviderGrant(ProviderSync sync, long scmUserId, Membership.@Nullable WorkspaceRole role) {
        Workspace workspace = sync.workspace();
        var actor = requireHuman(scmUserId);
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
        var member = decisions.find(workspace, accountId);
        if (granted != null) applyProviderRole(workspace, accountId, member, granted, false);
        else if (member != null) departUnlessErasing(sync, accountId, member);
    }

    private void lowerRole(ProviderSync sync, long scmUserId, Membership.WorkspaceRole role) {
        Workspace workspace = sync.workspace();
        var actor = requireHuman(scmUserId);
        people.getObject()
                .findHuman(new PersonIdentity(actor.providerId(), actor.providerUserKey(), null))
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

    private void departUnlessErasing(ProviderSync sync, long accountId, Membership member) {
        if (MembershipDecisions.answer(accountId, member, new MembershipRequest.DroppedByProvider())
                        instanceof MembershipRequest.Change change
                && sync.mayDepart(accountId)) {
            member.become(change.after(), clock.instant());
            recordProviderDeparture(member);
        }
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
