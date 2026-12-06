package de.tum.cit.aet.hephaestus.practices.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** Problems whose earlier feedback the developer answered before this composition plan began. */
public interface AnsweredProblems {
    Set<UUID> answered(long workspaceId, long developerId, Collection<UUID> problemIds, Instant asOf, UUID reviewId);
}
