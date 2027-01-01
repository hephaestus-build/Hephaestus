package de.tum.cit.aet.hephaestus.organizations.workspaces;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What the provider reports about the workspace's members, keyed by mirror user id.
 * An owner stays an owner, whatever the provider reports.
 */
public interface ProviderMembers {
    enum Role {
        ADMIN,
        MEMBER
    }

    sealed interface Update {}

    /** The whole roster, even when empty. An omission can end a membership. */
    record Complete(Map<Long, Role> roles) implements Update {}

    /**
     * The stored roster and teams name these people, of whom the provider listed some in this pass.
     * An omission ends no membership. This list can end only the membership of a named person who can no
     * longer have an account, such as an erased person.
     */
    record Incomplete(Set<Long> named, Set<Long> listed) implements Update {}

    /** The role of one person, or an empty role when the provider no longer lists them. */
    record One(long userId, Optional<Role> role) implements Update {}

    /**
     * The provider lists one person with this role while the workspace is paused or not connected. It lowers the role of
     * a current member, and never adds a member or raises a role. Unlike {@link One}, it also lowers the role of a person
     * whose provider identity is disabled: it looks up the account without creating one, and that lookup does not tell
     * whether the identity is disabled.
     */
    record AtMost(long userId, Role role) implements Update {}

    /**
     * Take the hold with {@link ProviderSyncLocks} first, in the same transaction. Lock the people's keys,
     * then the workspace row, then the account rows, before writing memberships.
     *
     * @return the count for the sync log: people reported for a complete roster or one event, grants recorded
     *     for an incomplete roster
     */
    int apply(ProviderSync sync, long connectionId, Update update);
}
