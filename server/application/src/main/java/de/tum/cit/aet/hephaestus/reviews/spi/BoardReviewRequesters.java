package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Who asked for a board review, with the version that they sent. Its results name no person, so nothing else says it. */
public interface BoardReviewRequesters {
    /** Empty for every review that is of no board, and for one that the workspace does not hold. */
    Optional<Requester> requesterOf(long workspaceId, UUID reviewId);

    /** The board reviews that the account asked for, in every workspace, also one that it left. */
    List<UUID> reviewsOf(long accountId);

    /**
     * @param accountId null once the person's data was removed
     * @param current whether the account is active and a member of the workspace now
     */
    record Requester(@Nullable Long accountId, boolean current) {}
}
