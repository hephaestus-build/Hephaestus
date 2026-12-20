package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** Current and historical problems whose feedback on another review was answered before this plan began. */
public interface AnsweredProblems {
    Set<UUID> answered(long workspaceId, long developerId, Collection<UUID> problemIds, Instant asOf, UUID reviewId);
}
