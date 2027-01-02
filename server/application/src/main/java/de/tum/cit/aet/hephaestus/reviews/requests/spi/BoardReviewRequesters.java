package de.tum.cit.aet.hephaestus.reviews.requests.spi;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Who asked for a review that reads their own words: a board, with the version that they sent, or a question. Its
 * checks do not name that person, so nothing else says it.
 */
public interface BoardReviewRequesters {
    /** Empty for a review of no board and with no question, and for one that the workspace does not hold. */
    Optional<Requester> requesterOf(long workspaceId, UUID reviewId);

    /** The reviews of a board, the newest first. Empty for an item that is no board. */
    List<UUID> ofBoard(long workspaceId, long itemId);

    /** The board reviews that the account asked for in the bound workspace, also one that it left. */
    List<UUID> reviewsOf(long accountId);

    /**
     * @param accountId null once the person's data was removed
     * @param current whether the account is active and a member of the workspace now
     */
    record Requester(@Nullable Long accountId, boolean current) {}
}
