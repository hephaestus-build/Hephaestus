package de.tum.cit.aet.hephaestus.practices.spi;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * Whether a review's own content still reads, for a module that does not own reviews. A team review's content stops
 * reading when its submitted version ends (ADR 0167 decision 3) and while a restriction on its submitter applies, as
 * on every review route. Neither method asks who reads: the caller asks the content audience guard first.
 */
public interface ReviewContentAvailability {
    /**
     * Whether the content of the review reads. False for an unknown review, one whose version cannot be named, and a
     * trial whose report an active erasure froze.
     */
    boolean available(long workspaceId, UUID reviewId);

    /**
     * The ids among {@code resultIds} that do not read: unknown, held by an active erasure, or of a review whose content
     * does not read. It reads the erasure holds in the caller's snapshot.
     */
    Set<UUID> withheldResults(long workspaceId, Collection<UUID> resultIds);
}
