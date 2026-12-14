package de.tum.cit.aet.hephaestus.practices.spi;

import java.util.List;
import java.util.UUID;

/** The sealed rows of a review, for the mentor's review handler. */
@RawObservationAccess
public interface SealedReviewReads {

    /**
     * The admitted results and their problems that a team review recorded for {@code teamId}, or none. Only a review
     * that the team mentor produces counts: never a scan, a trial or a person's review. Every result is linked to the
     * team, names no person, and reads a version that is still available on an item that is not removed. A review that has a result an active
     * person erasure froze for deletion returns none.
     */
    List<AdmittedResultSnapshot> forTeam(long workspaceId, UUID teamId, UUID reviewId);

    /**
     * The admitted results and their problems that a person's review recorded for {@code accountId}, or none. Only a
     * review that the person's mentor produces counts: never a scan, a trial, or another person's results. A review whose
     * item is removed, or that has a result a person erasure froze or deleted by this read's check, returns none. An
     * erasure that starts after the check is the caller's to refuse: composition reads the rows again under the copy
     * fence, which an erasure waits for.
     *
     * <p>{@code accountId} is the account of the event that the seal wrote; one review can be about several people, and
     * each reads only their own results. A result that a newer review replaced is still returned: the commit refuses
     * feedback of a superseded review, and a practice page's support counts current results only.
     */
    List<AdmittedResultSnapshot> forOwner(long workspaceId, UUID reviewId, long accountId);
}
