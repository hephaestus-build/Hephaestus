package de.tum.cit.aet.hephaestus.reviews.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The sealed rows of a review, for the mentor's review handler. */
@RawObservationAccess
public interface SealedReviewReads {

    /**
     * The admitted results and their problems that a team review recorded for {@code teamId}, or none. Only a review
     * that the team mentor produces counts: never a scan, a trial or a person's review. Every result is linked to the
     * team, names no person, and reads a version that is still available on an item that is not removed. A review
     * with any result frozen by an active erasure or based on a suppressed source returns none. A team result names no
     * person, so the database keeps one result of a practice per review.
     */
    List<SealedTeamResult> forTeam(long workspaceId, UUID teamId, UUID reviewId);

    /**
     * The latest team review of the same item that sealed before {@code reviewId}, with its rows as {@link #forTeam}
     * reads them. Empty when {@link #forTeam} returns none for it: an older review is never read in its place.
     */
    Optional<PreviousTeamReview> previousForTeam(long workspaceId, UUID teamId, UUID reviewId);

    /**
     * Every review that the team mentor produced for {@code teamId} on the item of {@code reviewId}, that review
     * included. Each has its own discussion, so together they hold every choice point that the team was offered on the
     * item.
     */
    List<UUID> teamReviewsOf(long workspaceId, UUID teamId, UUID reviewId);

    /** When the team mentor's review {@code reviewId} of {@code teamId} sealed; empty for any other review. */
    Optional<Instant> sealedAt(long workspaceId, UUID teamId, UUID reviewId);

    /**
     * Those of {@code versionIds}, versions of the team item {@code teamItemId}, that are no longer available: ended, or
     * not a version of that item.
     */
    Set<UUID> endedVersions(long workspaceId, long teamItemId, Collection<UUID> versionIds);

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

    /** Whether no admitted result of the review is about another person, or about nobody. */
    boolean onlyAbout(long workspaceId, UUID reviewId, long accountId);

    /**
     * @param practiceName the name that the practice had in the version that made the result; a version from before each
     *     version needed a name gives the practice's slug. Null when the version is unknown.
     * @param teamItemId the team item whose version the result read
     * @param versionId the submitted version that the result read
     * @param recordedAt when the review recorded the result
     * @param problemIdentities each problem's identity within its practice and item, for the problems that have one.
     *     It matches a problem to a decision and to an earlier choice, and never leaves the server.
     * @param places the elements of the version that the result and then its problems cite, each once. An element that
     *     the version does not store is left out: nothing could open it.
     */
    record SealedTeamResult(
            AdmittedResultSnapshot result,
            @Nullable String practiceName,
            long teamItemId,
            UUID versionId,
            Instant recordedAt,
            Map<UUID, String> problemIdentities,
            List<Place> places) {
        public SealedTeamResult {
            problemIdentities = Map.copyOf(problemIdentities);
            places = List.copyOf(places);
        }

        /** The places in the work that the result itself cites. Its problems cite their own. */
        public List<EvidenceCitation> citations() {
            return result.candidate().evidence().citations();
        }
    }

    /** One element of one stored snapshot of the work. */
    record Place(UUID snapshotId, String elementId) {}

    record PreviousTeamReview(UUID reviewId, Instant sealedAt, List<SealedTeamResult> results) {
        public PreviousTeamReview {
            results = List.copyOf(results);
        }
    }
}
