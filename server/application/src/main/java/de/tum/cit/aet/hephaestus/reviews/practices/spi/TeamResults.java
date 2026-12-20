package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import java.util.Collection;
import java.util.UUID;

/**
 * Links the observations of a team's review to the team that submitted the work (ADR 0165). The seal writes them, in
 * its own transaction, after it wrote the results.
 */
public interface TeamResults {
    /**
     * Links the results with no person from the team's review of a submitted version. A result of another review stays
     * unlinked. The caller passes only the results of work that belongs to the team: the table's rule refuses any other
     * with a data error. A link is immutable, goes with its result, and a repeated call adds nothing. The call takes no
     * lock that can wait: the seal holds the team, the version and the review.
     */
    void link(long workspaceId, UUID teamId, Collection<UUID> resultIds);
}
