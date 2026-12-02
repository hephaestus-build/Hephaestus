package de.tum.cit.aet.hephaestus.practices.spi;

import java.util.Collection;
import java.util.UUID;

/**
 * Links the observations of a team's review to the team that submitted the work (ADR 0165). The seal writes them, in its
 * own transaction, after it wrote the results.
 */
public interface TeamResults {
    /**
     * Links the results that belong to the team: a result with no person, on a version of the team's item, from the
     * team's review of a submitted version. Any other result stays unlinked. A link is immutable, goes with its result,
     * and a repeated call adds nothing. The call takes no lock: the seal holds the team, the version and the review.
     */
    void link(long workspaceId, UUID teamId, Collection<UUID> resultIds);
}
