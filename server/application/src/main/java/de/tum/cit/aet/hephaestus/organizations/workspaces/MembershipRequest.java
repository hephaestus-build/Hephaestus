package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.RoleSource;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * One wish about one person's membership, and the rule that answers it: who may join, leave or change a role, and who
 * is the last owner. The rule reads only the facts in the request, so the caller loads them under its locks, and stores
 * the answer. {@code membership-cases.tsv} lists its cases.
 *
 * @param place what the workspace holds of the person; null when it holds nothing
 */
record MembershipRequest(long accountId, @Nullable Place place, Wish wish) {
    /** An owner role is always a person's decision, so an owner's source is {@link RoleSource#PERSON}. */
    record Place(WorkspaceRole role, RoleSource source, Standing standing) {
        Place {
            if (role == WorkspaceRole.OWNER) source = RoleSource.PERSON;
        }

        static Place of(WorkspaceRole role, RoleSource source, @Nullable Instant joinedAt, @Nullable Instant leftAt) {
            return new Place(
                    role,
                    source,
                    joinedAt == null ? Standing.NEVER_JOINED : leftAt == null ? Standing.CURRENT : Standing.ENDED);
        }

        private boolean is(Standing other) {
            return standing == other;
        }

        private boolean owner() {
            return role == WorkspaceRole.OWNER;
        }

        private Place end(RoleSource by) {
            return new Place(role, by, Standing.ENDED);
        }

        private static Place current(WorkspaceRole role, RoleSource source) {
            return new Place(role, source, Standing.CURRENT);
        }
    }

    enum Standing {
        CURRENT,
        ENDED,
        /** Only an admin's choice to hide a contributor is stored. The person never was a member. */
        NEVER_JOINED
    }

    sealed interface Wish {}

    /** Gives the person this role. An ended membership comes back with it. */
    record ChangeRole(Actor by, Owners owners, WorkspaceRole role) implements Wish {}

    /** Lets the provider decide the role again. */
    record FollowProvider(Actor by) implements Wish {}

    record Remove(Actor by, Owners owners) implements Wish {}

    /** The person ends their own membership. */
    record Leave(Owners owners) implements Wish {}

    /**
     * An instance admin makes a member the owner of a workspace without one.
     *
     * @param active whether the person is a current member with an active account
     */
    record AppointOwner(Owners owners, boolean active) implements Wish {}

    /** The person joins by their own act, through a workspace invitation. */
    record JoinByLink() implements Wish {}

    /** Hephaestus makes the membership itself, such as the first owner's. */
    record Create(WorkspaceRole role) implements Wish {}

    /** A tool's roster, such as the Slack one, names the person. */
    record AdmitFromRoster(Account.Status account) implements Wish {}

    /**
     * The stored roster or a stored team of the provider names the person, without a role.
     *
     * @param listed whether the provider listed the person in this sync
     */
    record NamedByProvider(boolean listed) implements Wish {}

    /** The provider lists the person with this role. */
    record ListedByProvider(WorkspaceRole role) implements Wish {}

    /** The provider lists the person no more. */
    record DroppedByProvider() implements Wish {}

    /**
     * Who acts.
     *
     * @param manages the roles that they may give and take in this workspace
     */
    record Actor(@Nullable Long accountId, Set<WorkspaceRole> manages) {}

    /**
     * Who can act as an owner now.
     *
     * @param active the current owners whose account is active. An owner who cannot sign in does not count
     */
    record Owners(List<Long> active) {
        /** Whether no other owner would remain. With nobody in the list, each owner is the last one. */
        private boolean noneBut(long accountId) {
            return active.stream().allMatch(owner -> owner == accountId);
        }
    }

    sealed interface Answer {}

    /**
     * The membership becomes this. What a person decides is a change also when it equals what was there.
     *
     * @param recentSignIn whether the actor must have signed in recently
     */
    record Change(Place after, boolean recentSignIn) implements Answer {}

    /** Nothing changes, and nobody is refused. */
    record Stays() implements Answer {}

    record Refused(Refusal reason) implements Answer {}

    enum Refusal {
        /** The answer to a role for a person who never was a member. */
        UNKNOWN_ACCOUNT,
        NO_MEMBERSHIP,
        MAY_NOT_MANAGE_ROLE,
        LAST_OWNER,
        OWNER_FOLLOWS_NO_PROVIDER,
        ALREADY_A_MEMBER,
        HAS_OWNER,
        NO_ACTIVE_MEMBER
    }

    Answer answer() {
        var before = place;
        var member = before == null || before.is(Standing.NEVER_JOINED) ? null : before;
        return switch (wish) {
            case ChangeRole asked -> member == null ? new Refused(Refusal.UNKNOWN_ACCOUNT) : changeRole(member, asked);
            case FollowProvider asked ->
                member == null ? new Refused(Refusal.NO_MEMBERSHIP) : followProvider(member, asked);
            case Remove asked -> member == null ? new Refused(Refusal.NO_MEMBERSHIP) : remove(member, asked);
            case Leave asked -> member == null ? new Refused(Refusal.NO_MEMBERSHIP) : leave(member, asked);
            case AppointOwner asked -> appoint(member, asked);
            case JoinByLink _ -> join(member, WorkspaceRole.MEMBER, RoleSource.PERSON, new Stays());
            case Create(var role) -> join(member, role, RoleSource.PROVIDER, new Refused(Refusal.ALREADY_A_MEMBER));
            case AdmitFromRoster(var account) -> admit(member, account);
            case NamedByProvider(var listed) -> named(member, listed);
            case ListedByProvider(var role) -> listed(member, role);
            case DroppedByProvider _ -> dropped(member);
        };
    }

    private Answer changeRole(Place member, ChangeRole asked) {
        var role = asked.role();
        var by = asked.by();
        // The role of an ended membership counts too: only an owner brings back a former owner.
        if (!by.manages().contains(role) || !by.manages().contains(member.role()))
            return new Refused(Refusal.MAY_NOT_MANAGE_ROLE);
        if (role != WorkspaceRole.OWNER && isLastOwner(member, asked.owners())) return new Refused(Refusal.LAST_OWNER);
        boolean owns = member.is(Standing.CURRENT) && member.owner();
        boolean recentSignIn = role == WorkspaceRole.OWNER ? !owns : takesOwnerFromAnother(member, by);
        return new Change(Place.current(role, RoleSource.PERSON), recentSignIn);
    }

    private static Answer followProvider(Place member, FollowProvider asked) {
        if (!member.is(Standing.CURRENT)) return new Refused(Refusal.NO_MEMBERSHIP);
        if (member.owner()) return new Refused(Refusal.OWNER_FOLLOWS_NO_PROVIDER);
        if (!asked.by().manages().contains(member.role())) return new Refused(Refusal.MAY_NOT_MANAGE_ROLE);
        return changed(member, Place.current(member.role(), RoleSource.PROVIDER));
    }

    private Answer remove(Place member, Remove asked) {
        if (!asked.by().manages().contains(member.role())) return new Refused(Refusal.MAY_NOT_MANAGE_ROLE);
        if (isLastOwner(member, asked.owners())) return new Refused(Refusal.LAST_OWNER);
        if (member.is(Standing.ENDED)) return new Stays();
        // The provider undoes a removal: its next sync brings back a person whom it still lists, but no former owner.
        return new Change(member.end(RoleSource.PROVIDER), takesOwnerFromAnother(member, asked.by()));
    }

    private Answer leave(Place member, Leave asked) {
        if (member.is(Standing.ENDED)) return new Stays();
        if (isLastOwner(member, asked.owners())) return new Refused(Refusal.LAST_OWNER);
        // Leaving lowers the person's own role, so it needs no recent sign-in. No provider brings them back.
        return new Change(member.end(RoleSource.PERSON), false);
    }

    private static Answer appoint(@Nullable Place member, AppointOwner asked) {
        if (!asked.owners().active().isEmpty()) return new Refused(Refusal.HAS_OWNER);
        if (member == null || !member.is(Standing.CURRENT) || !asked.active())
            return new Refused(Refusal.NO_ACTIVE_MEMBER);
        return new Change(Place.current(WorkspaceRole.OWNER, RoleSource.PERSON), false);
    }

    private static Answer join(@Nullable Place member, WorkspaceRole role, RoleSource source, Answer ifCurrent) {
        if (member != null && member.is(Standing.CURRENT)) return ifCurrent;
        return new Change(Place.current(role, source), false);
    }

    /** A person who left stays out, and so does one whose account is blocked or being erased. */
    private static Answer admit(@Nullable Place member, Account.Status account) {
        boolean admissible = account == Account.Status.ACTIVE || account == Account.Status.UNCLAIMED;
        return member == null && admissible
                ? new Change(Place.current(WorkspaceRole.MEMBER, RoleSource.PROVIDER), false)
                : new Stays();
    }

    /** The stored roster can be old, so it brings back only a person whom the provider also lists now. */
    private static Answer named(@Nullable Place member, boolean listed) {
        if (member != null && (member.is(Standing.CURRENT) || !listed)) return new Stays();
        return listed(member, WorkspaceRole.MEMBER);
    }

    /**
     * A role that a person decided stays, and so does the leave of a person who left themselves. A member who comes back
     * starts again from the provider's role: a person's decision does not outlive the membership that it was made for.
     */
    private static Answer listed(@Nullable Place member, WorkspaceRole role) {
        if (member != null && member.source() == RoleSource.PERSON) return new Stays();
        return changed(member, Place.current(role, RoleSource.PROVIDER));
    }

    /** No provider ends an owner's membership. */
    private static Answer dropped(@Nullable Place member) {
        if (member == null || !member.is(Standing.CURRENT) || member.owner()) return new Stays();
        return new Change(member.end(RoleSource.PROVIDER), false);
    }

    private static Answer changed(@Nullable Place before, Place after) {
        return after.equals(before) ? new Stays() : new Change(after, false);
    }

    private boolean isLastOwner(Place member, Owners owners) {
        return member.is(Standing.CURRENT) && member.owner() && owners.noneBut(accountId);
    }

    /** An owner may lower their own role without a recent sign-in. */
    private boolean takesOwnerFromAnother(Place member, Actor by) {
        boolean own = by.accountId() != null && by.accountId() == accountId;
        return member.is(Standing.CURRENT) && member.owner() && !own;
    }
}
