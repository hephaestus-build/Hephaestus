package de.tum.cit.aet.hephaestus.practices.spi;

import java.util.List;
import java.util.UUID;

/** Ends what a review still holds open when the submitted version that it reads ended (ADR 0165). */
public interface EndedVersionAssignments {
    /**
     * Ends each listed or staged assignment of the attempt as {@link ReviewWithholdings#VERSION_UNAVAILABLE}, and drops
     * what the attempt staged. The review's closure decides each practice from its assignments.
     *
     * @return the assignments that this call ended
     */
    List<WithheldItem> withholdEndedVersion(long workspaceId, UUID reviewId, UUID jobId, int attempt);
}
