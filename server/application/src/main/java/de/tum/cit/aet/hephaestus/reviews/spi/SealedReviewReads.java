package de.tum.cit.aet.hephaestus.reviews.spi;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
