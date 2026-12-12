package de.tum.cit.aet.hephaestus.practices.spi;

import java.util.UUID;

/**
 * Whether a review's own content still reads, for a module that does not own reviews. A team review's content stops
 * reading when its submitted version ends, as on every review route (ADR 0167 decision 3).
 */
public interface ReviewContentAvailability {
    /**
     * Whether the content of the review reads: false once its submitted version no longer reads available, and false
     * for an unknown review or one whose version cannot be named. It does not ask who reads: the caller asks the
     * content audience guard first.
     */
    boolean available(long workspaceId, UUID reviewId);
}
