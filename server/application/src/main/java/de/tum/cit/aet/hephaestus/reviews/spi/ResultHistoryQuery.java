package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@RawObservationAccess
public interface ResultHistoryQuery {
    int MAX_LIMIT = 1000;

    List<ResultHistoryEntry> forDeveloper(long workspaceId, long developerAccountId, Instant since, int limit);

    boolean recordedBetween(long workspaceId, long developerAccountId, Instant after, Instant through);

    List<ResultHistoryEntry> forItem(long workspaceId, long itemId, long practiceId, int limit);

    Optional<ResultHistoryEntry> find(long workspaceId, UUID resultId, long viewerAccountId, SourceUsePurpose purpose);

    /** {@link #find} of many results in one read, keyed by result id; a result the viewer may not read is absent. */
    Map<UUID, ResultHistoryEntry> findAll(
            long workspaceId, Collection<UUID> resultIds, long viewerAccountId, SourceUsePurpose purpose);

    /** The result one problem belongs to, as {@link #find} reads it for the viewer; empty when the viewer may not. */
    Optional<ResultHistoryEntry> findOfProblem(
            long workspaceId, UUID problemId, long viewerAccountId, SourceUsePurpose purpose);

    /**
     * Which of these reviews' results and feedback the review {@code readerId} may read as context: its own, and those
     * of the reviews created at {@code ReviewHistoryStart} or later. A caller reads its newest rows first and then drops
     * the rows of the others.
     */
    Set<UUID> reviewsReadAsContext(long workspaceId, UUID readerId, Collection<UUID> reviewIds);

    /** What the assignment's review may read as context ({@link #reviewsReadAsContext}). */
    List<ResultHistoryEntry> forAssignment(long workspaceId, ReviewAssignmentId assignment, int limit);
}
