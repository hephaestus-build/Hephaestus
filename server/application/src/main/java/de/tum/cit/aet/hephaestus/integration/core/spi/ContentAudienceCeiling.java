package de.tum.cit.aet.hephaestus.integration.core.spi;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * Who may read the content of a {@code TEAM} review (ADR 0167 decision 3), for a module that does not own reviews.
 * The reader must be a current member of the review's team, and the current membership must have begun at or before
 * the content's ceiling: a seal. A rejoin counts as a join.
 *
 * <p>Every other case reads the same, as not readable: a non-member, a member who joined after the ceiling, a review
 * or an observation of another workspace, an unknown id, and a review that is not a team review. A caller answers
 * the other audiences by their own rule. This port does not read the account's status or the cited sources: the
 * caller checks both at each read. A reader that finds no implementation refuses.
 */
public interface ContentAudienceCeiling {
    /**
     * Whether the account may read the review's own content, such as its title, its uncited snapshots and its
     * discussion. The ceiling is the review's first seal, else its close for a review that closed with no seal, else
     * the time of the read.
     */
    boolean mayReadReview(long workspaceId, UUID reviewId, long accountId);

    /**
     * The observations among {@code resultIds} that the account may read. The ceiling of each is its own seal, so a
     * reused observation keeps the seal of the review that recorded it. A page asks once for each team on it.
     */
    Set<UUID> readableObservations(long workspaceId, Collection<UUID> resultIds, long accountId);

    /**
     * The one exception to the membership checks, for the person's own export only: the observations among
     * {@code resultIds} that a team review addressed to the account, from every membership, also after a leave or a
     * rejoin. It holds no observation about another member and none about the whole team.
     */
    Set<UUID> addressedInOwnExport(long workspaceId, Collection<UUID> resultIds, long accountId);
}
