package de.tum.cit.aet.hephaestus.reviews.runs.spi;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.RawCheckAccess;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.AdmittedCheckSnapshot;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The sealed rows of a review, for the review handler in Mentoring. */
@RawCheckAccess
public interface SealedReviewReads {

    /**
     * The admitted checks and their problems of a board review whose feedback Hephaestus writes, or none. Every check
     * reads a version that is still available, and names no person. A review with any check frozen by an active erasure
     * or based on a suppressed source returns none.
     */
    List<SealedBoardCheck> forBoard(long workspaceId, long boardId, UUID reviewId);

    /**
     * The latest review of the same board that recorded its first check before {@code reviewId} did, with its rows as
     * {@link #forBoard} reads them. Empty when {@link #forBoard} returns none for it: an older review is never read in
     * its place.
     */
    Optional<PreviousBoardReview> previousForBoard(long workspaceId, long boardId, UUID reviewId);

    record PreviousBoardReview(UUID reviewId, List<SealedBoardCheck> checks) {
        public PreviousBoardReview {
            checks = List.copyOf(checks);
        }
    }

    /**
     * @param practiceName the name that the practice had in the version that made the check; a version from before each
     *     version needed a name gives the practice's slug. Null when the version is unknown.
     * @param versionId the version of the board that the check read
     * @param recordedAt when the review recorded the check
     * @param problemIdentities each problem's identity within its practice and item, for the problems that have one.
     *     It matches a problem to a decision and to an earlier choice, and never leaves the server.
     */
    record SealedBoardCheck(
            AdmittedCheckSnapshot check,
            @Nullable String practiceName,
            UUID versionId,
            Instant recordedAt,
            Map<UUID, String> problemIdentities) {
        public SealedBoardCheck {
            problemIdentities = Map.copyOf(problemIdentities);
        }

        /** The places in the work that the check itself cites. Its problems cite their own. */
        public List<EvidenceCitation> citations() {
            return check.candidate().evidence().citations();
        }
    }
}
