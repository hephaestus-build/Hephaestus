package de.tum.cit.aet.hephaestus.workspaces.project.spi;

import de.tum.cit.aet.hephaestus.workspaces.spi.ProjectTeamMembership;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** The receiving-team authority of ADR 0165: a team's work reaches only that team's current members. */
public interface ProjectTeams extends ProjectTeamMembership {
    /** A current member of a team, and when this membership began. */
    record Member(long accountId, Instant joinedAt) {}

    enum Hold {
        STANDING,
        REMOVED
    }

    /**
     * Locks the team {@code FOR SHARE} until the caller's transaction ends, so that a removal or a delete beside it
     * waits for that end, or came first. Empty for an unknown team and for a team of another workspace. Requires a
     * transaction.
     */
    Optional<Hold> hold(long workspaceId, UUID teamId);

    /**
     * Holds the team's key {@code FOR KEY SHARE} until the caller's transaction ends, without waiting: a delete of the
     * team then waits for that end. A removed team counts, and a removal does not conflict. False for an unknown team,
     * for a team of another workspace and while another transaction deletes the team. Requires a transaction.
     */
    boolean tryHoldKey(long workspaceId, UUID teamId);

    /** As {@link #hold}, but it does not wait: empty also while another transaction holds the team against it. */
    Optional<Hold> tryHold(long workspaceId, UUID teamId);

    /**
     * The team's current members, locked until the caller's transaction ends, in this order: the team {@code FOR KEY
     * SHARE}, each member row {@code FOR SHARE} by its id, then the team {@code FOR SHARE}. A leave, a removal and a
     * delete of the team then wait for that end, or came first and are read here. Empty for a removed or unknown team
     * and for a team of another workspace.
     *
     * <p>A caller that also locks the members' accounts locks them before this: the order is account, team, member,
     * team. It reads those accounts with {@link #currentMemberAccounts}. A join can commit between the two reads, so
     * that caller compares this set with the accounts it locked. A join that commits while this waits can be missing
     * from this set.
     * Requires a transaction.
     */
    List<Member> lockCurrentMembers(long workspaceId, UUID teamId);

    /**
     * Whether the account is now a member of the standing team and of its workspace, as {@link #isCurrentMember}. It
     * locks what the answer rests on until the caller's transaction ends, in the order of
     * {@link #lockCurrentMembers}: the team {@code FOR KEY SHARE}, the account's member row {@code FOR SHARE}, then the
     * team {@code FOR SHARE}. A leave, a removal and a delete of the team then wait for that end, or came first. The
     * caller locks the account before this. Requires a transaction.
     */
    boolean lockCurrentMember(long workspaceId, UUID teamId, long accountId);

    /** As {@link #lockCurrentMember}, with the time when the current membership began. */
    Optional<Instant> lockCurrentMemberSince(long workspaceId, UUID teamId, long accountId);

    /**
     * The accounts of the team's current members, in id order, with no lock: what a caller locks before
     * {@link #lockCurrentMembers}. A membership can change as soon as this returns. Empty in the same cases as that
     * list.
     */
    List<Long> currentMemberAccounts(long workspaceId, UUID teamId);
}
