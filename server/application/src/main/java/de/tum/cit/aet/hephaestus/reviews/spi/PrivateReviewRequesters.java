package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Who asked for a private review of work that they captured. Its results name no person, so nothing else says it. */
public interface PrivateReviewRequesters {
    /** Empty for every review that is not private, and for one that the workspace does not hold. */
    Optional<Requester> requesterOf(long workspaceId, UUID reviewId);

    /** The private reviews that the account asked for, in every workspace, also one that it left. */
    List<UUID> reviewsOf(long accountId);

    /**
     * @param accountId null once the person's data was removed
     * @param current whether the account is active and a member of the workspace now
     */
    record Requester(@Nullable Long accountId, boolean current) {}
}
