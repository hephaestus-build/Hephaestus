package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@RawObservationAccess
public interface AdmittedResultQuery {
    List<AdmittedResultSnapshot> forAttempt(long workspaceId, UUID reviewId, UUID jobId, int attempt);

    /** The ones among {@code ids} that ended, for example because a newer review measured the same practice. */
    Set<UUID> ended(long workspaceId, Collection<UUID> ids);
}
