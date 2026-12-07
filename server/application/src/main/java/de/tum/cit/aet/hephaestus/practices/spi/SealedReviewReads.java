package de.tum.cit.aet.hephaestus.practices.spi;

import java.util.List;
import java.util.UUID;

/** The sealed rows of a review, for the mentor's review handler. */
@RawObservationAccess
public interface SealedReviewReads {

    /**
     * The admitted results and their problems that a team review recorded for {@code teamId}, or none. Only a review
     * that the team mentor produces counts: never a scan, a trial or a person's review. Every result is linked to the
     * team, names no person, and reads a version that is still available on an item that is not removed. A review
     * with any result frozen by an active erasure or based on a suppressed source returns none.
     */
    List<AdmittedResultSnapshot> forTeam(long workspaceId, UUID teamId, UUID reviewId);
}
