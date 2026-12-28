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
     * The admitted results and their problems of a board review whose feedback the mentor writes, or none. Every result
     * reads a version that is still available, and names no person. A review with any result frozen by an active erasure
     * or based on a suppressed source returns none.
     */
    List<SealedBoardResult> forBoard(long workspaceId, long boardId, UUID reviewId);

    /**
     * The latest review of the same board that sealed before {@code reviewId}, with its rows as {@link #forBoard} reads
     * them. Empty when {@link #forBoard} returns none for it: an older review is never read in its place.
     */
    Optional<PreviousBoardReview> previousForBoard(long workspaceId, long boardId, UUID reviewId);

    /** When {@code reviewId} of the board sealed, if the mentor writes its feedback; empty for any other review. */
    Optional<Instant> sealedAt(long workspaceId, long boardId, UUID reviewId);

    /** Those of {@code versionIds} that are no available version of the board. */
    Set<UUID> endedVersions(long workspaceId, long boardId, Collection<UUID> versionIds);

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
     * @param versionId the version of the board that the result read
     * @param recordedAt when the review recorded the result
     * @param problemIdentities each problem's identity within its practice and item, for the problems that have one.
     *     It matches a problem to a decision and to an earlier choice, and never leaves the server.
     */
    record SealedBoardResult(
            AdmittedResultSnapshot result,
            @Nullable String practiceName,
            UUID versionId,
            Instant recordedAt,
            Map<UUID, String> problemIdentities) {
        public SealedBoardResult {
            problemIdentities = Map.copyOf(problemIdentities);
        }

        /** The places in the work that the result itself cites. Its problems cite their own. */
        public List<EvidenceCitation> citations() {
            return result.candidate().evidence().citations();
        }
    }

    record PreviousBoardReview(UUID reviewId, Instant sealedAt, List<SealedBoardResult> results) {
        public PreviousBoardReview {
            results = List.copyOf(results);
        }
    }
}
