package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

/**
 * The due measuring reviews of one workspace that the dispatch holds for their model pools. Each answer reads the rows
 * at call time, so every server gives the same answer. It names no pool and counts no other workspace's reviews. Only the
 * agent runtime provides it.
 */
public interface ReviewDispatchHolds {

    /** This workspace's due reviews that the dispatch holds now, by why their pool refuses them; a reason absent is 0. */
    Map<ReviewHoldReason, Long> heldByReason(long workspaceId);

    /** How long the oldest starting sandbox that holds one of this workspace's due reviews has kept its pool's place. */
    Optional<Duration> oldestStartingHold(long workspaceId);
}
