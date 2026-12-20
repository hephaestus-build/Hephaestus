package de.tum.cit.aet.hephaestus.reviews.review.report;

import java.util.Collection;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** Erases the scan report references to results that personal data erasure removes. */
@NamedInterface(name = "review", propagate = false)
public interface ScanReferenceErasure {
    /**
     * Deletes the review items that hold the results and the problem comparisons that name their problems. Each affected
     * scan's recorded report counts the deleted items as redacted.
     *
     * @return the number of review items deleted
     */
    int eraseResultReferences(long workspaceId, Collection<UUID> resultIds);
}
