package de.tum.cit.aet.hephaestus.work.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A team review and the observations of it that one reader may read, for a module that does not own reviews (ADR 0167
 * decision 3). It takes the team from the review and asks the content audience guard for the review at every call. A
 * reader who may read the review reads each of its observations: reuse never crosses a team boundary. The member routes
 * of the team's reviews read through it too. The guard reads the account's status, so a caller adds no status check.
 */
public interface TeamReviewObservations {
    /**
     * The names that {@link Page#status()} takes: those of the review status. They stay stable. This module cannot name
     * the practices enums, so a practices test holds each of these sets equal to its enum's names, and a rename fails
     * the build, not a caller's wire.
     */
    Set<String> STATUSES = Set.of("QUEUED", "RUNNING", "COMPLETE", "PARTIAL", "FAILED", "CANCELLED");

    /** The names of {@link #STATUSES} that a closed review takes. A closed review does not reopen. */
    Set<String> CLOSED_STATUSES = Set.of("COMPLETE", "PARTIAL", "FAILED", "CANCELLED");

    /** The names that {@link Observation#outcome()} takes: those of the result outcome. */
    Set<String> OUTCOMES = Set.of("MET", "NOT_MET", "DOES_NOT_APPLY", "COULD_NOT_DETERMINE");

    /** The names that {@link Problem#severity()} takes: those of the problem severity. */
    Set<String> SEVERITIES = Set.of("CRITICAL", "MAJOR", "MINOR", "TRIVIAL");

    /** The most observations on one page, here and on the member route. */
    int MAX_PAGE_SIZE = 100;

    /**
     * The review and one page of its observations, newest first, or empty for a review that the account may not read,
     * of another workspace, unknown, not a team review, or of no version that the workspace stores: the caller answers
     * it as for an unknown review. Once the version that the review read ended, or while a restriction withholds its
     * source, the page has no observation and {@link Page#evidenceAvailable()} is false.
     *
     * @param cursor {@link Page#nextCursor()} of the page before, or null for the first page
     * @param size the most observations on the page, from 1 to {@link #MAX_PAGE_SIZE}
     */
    Optional<Page> read(long workspaceId, UUID reviewId, long accountId, @Nullable String cursor, int size);

    /**
     * The latest review of each of {@code itemIds}, as {@link #read} admits it to the account: the review asked for last
     * on the highest version of the item that has a review that {@link #read} admits. A later review of a lower version
     * does not replace it. Empty for an account that may not read the team's reviews. An item with no such review is
     * absent. The summary holds no observation: a caller reads them with {@link #read}.
     *
     * @param itemIds the team items to look up: each one costs a guarded read
     * @return the latest review of each item, by the team item
     */
    Map<Long, Latest> latest(long workspaceId, UUID teamId, long accountId, Collection<Long> itemIds);

    /**
     * @param versionId the submitted version that the review read
     * @param sequence the number of that version in its item
     * @param status the review's status, one of {@link #STATUSES}
     * @param evidenceAvailable false once that version has ended
     * @param requestedAt when the review was asked for
     */
    record Latest(
            UUID reviewId,
            UUID versionId,
            int sequence,
            String status,
            boolean evidenceAvailable,
            Instant requestedAt) {}

    /**
     * @param teamId the team project that the review belongs to; a caller that acts for one team compares it
     * @param itemId the team item of the version that the review read
     * @param versionId the submitted version that the review read
     * @param sequence the number of that version in its item
     * @param status the review's status, one of {@link #STATUSES}
     */
    record Page(
            UUID reviewId,
            UUID teamId,
            long itemId,
            UUID versionId,
            int sequence,
            String status,
            boolean evidenceAvailable,
            List<Observation> observations,
            @Nullable String nextCursor) {
        public Page {
            observations = List.copyOf(observations);
        }
    }

    /**
     * One observation. The summaries are null where the sources that the observation rests on may not be used for
     * delivered feedback.
     *
     * @param outcome one of {@link #OUTCOMES}
     * @param anchors the elements of the reviewed submitted version that the observation's citations and its
     *     problems' citations name, as the server admitted them, without duplicates and in citation order (the
     *     observation's own first, then each problem's in its order). Empty when the summary is withheld. An element
     *     whose snapshot is gone stays, with no snapshot id.
     * @param notRead the line that says what the review did not read, or null when it knows of nothing that it left out
     *     or the summary is withheld
     */
    record Observation(
            UUID observationId,
            String practiceSlug,
            String practiceName,
            String outcome,
            @Nullable String summary,
            Instant recordedAt,
            List<Problem> problems,
            List<Anchor> anchors,
            @Nullable String notRead) {
        public Observation {
            problems = List.copyOf(problems);
            anchors = List.copyOf(anchors);
        }
    }

    /**
     * One cited element within a snapshot of a submitted version.
     *
     * @param snapshotId null once the snapshot is gone: an end deletes the version's snapshots
     */
    record Anchor(UUID versionId, @Nullable UUID snapshotId, String elementId) {}

    /** @param severity one of {@link #SEVERITIES} */
    record Problem(
            UUID problemId, String severity, @Nullable String summary) {}
}
