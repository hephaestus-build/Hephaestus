package de.tum.cit.aet.hephaestus.integration.core.spi;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * Who may read the content of a {@code TEAM} review (ADR 0167 decision 3), for a module that does not own reviews.
 * {@link #mayReadTeam} holds the one rule, and the other reads apply it to the review's team: the workspace has team
 * mentoring on, and the reader is a current member of the team with an active account. A current member reads the
 * team's whole history, including reviews sealed before they joined. A rejoin restores access.
 *
 * <p>Every other case reads the same, as not readable: a workspace with team mentoring off, a workspace member outside
 * the team, a removed member, a member whose account is not active, a removed team, a review, a team or an observation
 * of another workspace, an unknown id, and a review that is not a team review. Team mentoring off deletes nothing:
 * turned on again, everything reads as before. A caller answers the other audiences by their own rule. This port reads
 * the account's status and the workspace's team mentoring setting at each call, so a caller adds no check of either.
 * It does not read the cited sources, which the caller checks at each read. A reader that finds no implementation
 * refuses.
 *
 * <p>Two methods answer whatever the team mentoring setting, each for one person's control over their own data:
 * {@link #inAudienceForOwnWords} and {@link #addressedInOwnExport}. No read of team content asks either.
 */
public interface ContentAudienceGuard {
    /**
     * Whether the account may read the team's reviews at all: also when the team has none yet, so that a history route
     * can tell an empty history from a team the reader may not see.
     */
    boolean mayReadTeam(long workspaceId, UUID teamId, long accountId);

    /**
     * Every team of the workspace whose reviews the account may read, in one call: each team that {@link #mayReadTeam}
     * accepts for it. A reader that filters many reviews at once asks this once.
     */
    Set<UUID> readableTeams(long workspaceId, long accountId);

    /**
     * Whether the account may read the review's own content, such as its title, its uncited snapshots and its
     * discussion.
     */
    boolean mayReadReview(long workspaceId, UUID reviewId, long accountId);

    /**
     * The observations among {@code resultIds} that the account may read: those of team reviews whose team
     * {@link #mayReadTeam} lets the account read. A reused observation keeps the team of the review that recorded it.
     * A call looks each team up once.
     */
    Set<UUID> readableObservations(long workspaceId, Collection<UUID> resultIds, long accountId);

    /**
     * Whether the account is in the review's audience as {@link #mayReadReview} decides it, whatever the team mentoring
     * setting. Only for a member's control over their own words, such as taking back their own question: the words are
     * theirs while team mentoring is off too. It reads no content.
     */
    boolean inAudienceForOwnWords(long workspaceId, UUID reviewId, long accountId);

    /**
     * The exception to the membership checks, for the person's own export only: the observations among
     * {@code resultIds} that a team review addressed to the account, from every membership, also after a leave or a
     * rejoin, and whatever the team mentoring setting. It holds no observation about another member and none about the
     * whole team.
     */
    Set<UUID> addressedInOwnExport(long workspaceId, Collection<UUID> resultIds, long accountId);
}
