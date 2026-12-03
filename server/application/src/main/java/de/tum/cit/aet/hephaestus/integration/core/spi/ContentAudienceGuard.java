package de.tum.cit.aet.hephaestus.integration.core.spi;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Who may read the content of a {@code TEAM} review (ADR 0167 decision 3), for a module that does not own reviews.
 * {@link #teamReader} holds the one rule, and the other reads apply it to the review's team: the reader is a current
 * member of the team with an active account, or staff of its workspace (an active owner or admin). A current member
 * reads the team's whole history, also the reviews sealed before they joined; a rejoin restores it.
 *
 * <p>Every other case reads the same, as not readable: a workspace member outside the team, a removed member, a member
 * or staff whose account is not active, a removed team, a review, a team or an observation of another workspace, an
 * unknown id, and a review that is not a team review. A caller answers the other audiences by their own rule. This port
 * reads the account's status, so a caller adds no status check of its own. It does not read the cited sources, which
 * the caller checks at each read. A reader that finds no implementation refuses.
 */
public interface ContentAudienceGuard {
    /**
     * The capacity in which the account may read the team's reviews. A current member with active workspace
     * membership reads as a member even if they are also staff. An account with no access returns empty.
     */
    Optional<TeamReader> teamReader(long workspaceId, UUID teamId, long accountId);

    /**
     * Whether the account may read the team's reviews at all: also when the team has none yet, so that a history route
     * can tell an empty history from a team the reader may not see.
     */
    default boolean mayReadTeam(long workspaceId, UUID teamId, long accountId) {
        return teamReader(workspaceId, teamId, accountId).isPresent();
    }

    /**
     * Every team of the workspace whose reviews the account may read, in one call: each team that {@link #mayReadTeam}
     * accepts for it. Staff get every standing team, and a member the teams of their current memberships. A reader that
     * filters many reviews at once asks this once.
     */
    Set<UUID> readableTeams(long workspaceId, long accountId);

    /**
     * The capacity in which the account may read the review's own content, such as its title, its uncited snapshots
     * and its discussion: {@link #teamReader} on the review's team. Empty for any other reader and for a review that is
     * not a team review.
     */
    Optional<TeamReader> reviewReader(long workspaceId, UUID reviewId, long accountId);

    /** Whether {@link #reviewReader} admits the account. */
    default boolean mayReadReview(long workspaceId, UUID reviewId, long accountId) {
        return reviewReader(workspaceId, reviewId, accountId).isPresent();
    }

    /**
     * The observations among {@code resultIds} that the account may read: those of team reviews whose team
     * {@link #mayReadTeam} lets the account read. A reused observation keeps the team of the review that recorded it.
     * A call looks each team up once.
     */
    Set<UUID> readableObservations(long workspaceId, Collection<UUID> resultIds, long accountId);

    /**
     * The one exception to the membership checks, for the person's own export only: the observations among
     * {@code resultIds} that a team review addressed to the account, from every membership, also after a leave or a
     * rejoin. It holds no observation about another member and none about the whole team.
     */
    Set<UUID> addressedInOwnExport(long workspaceId, Collection<UUID> resultIds, long accountId);
}
