package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.hibernate.jpa.HibernateHints;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.modulith.NamedInterface;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@NamedInterface(name = "review", propagate = false)
@Transactional(readOnly = true)
public interface ReviewRepository extends JpaRepository<Review, UUID>, ReviewQueries {
    String REVIEWED_WORK = "kind='ITEM'";

    /** A saved trial belongs to its comparison, whose routes check the access to the case: Review.isSavedTrial. */
    String IN_REVIEW_HISTORY = "q.checks->>'savedTrial' IS DISTINCT FROM 'true'";

    /** The review's pinned producer, NULL until its first seal chooses one. */
    @Query(
            value = "SELECT feedback_producer FROM review WHERE workspace_id = :workspaceId AND id = :reviewId",
            nativeQuery = true)
    Optional<String> findFeedbackProducer(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /** The review's status, without loading the review. */
    @Query(value = "SELECT status FROM review WHERE workspace_id = :workspaceId AND id = :reviewId", nativeQuery = true)
    Optional<String> findStatus(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /**
     * Those of the reviews whose results and feedback are context for a later review: the reviews created since the
     * stored start of the review history, or all of them without a start. An earlier review can name people on its
     * records whose words it did not copy, and a review that reads a record names its people again. So a later review
     * reads none of them. Every other reader still finds them: an erasure, a withdrawal, a replacement, and the
     * developer themselves.
     *
     * <p>Only an upgrade writes the start. Nothing else may write or delete that row: without it, reviews read the
     * private records of the earlier reviews again.
     *
     * <p>The native query sees the pending changes of the named table. Without the hint it flushes the whole session of
     * a caller that prepares feedback.
     */
    @QueryHints(@QueryHint(name = HibernateHints.HINT_NATIVE_SPACES, value = "review"))
    @Query(
            value = "SELECT r.id FROM review r WHERE r.workspace_id = :workspaceId AND r.id IN (:ids)"
                    + " AND NOT EXISTS (SELECT 1 FROM review_history h WHERE r.created_at < h.since)",
            nativeQuery = true)
    Set<UUID> findIdsReadAsContext(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    /** Pins the board writer. The entity never writes the column. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE review SET feedback_producer = 'BOARD'
        WHERE workspace_id = :workspaceId AND id = :reviewId AND feedback_producer IS NULL
        """, nativeQuery = true)
    int pinBoardFeedback(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /**
     * Whether a later review of the item, not cancelled and not a trial, takes the practice over from this one: it
     * already judged it, or it is still open with the practice selected. A later review that ended without
     * measuring the practice takes nothing over.
     */
    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM review o JOIN review r ON r.workspace_id=o.workspace_id AND r.item_id=o.item_id
          WHERE o.workspace_id=:workspaceId AND o.id=:reviewId AND r.kind='ITEM' AND r.id<>o.id
            AND r.ordered_at>o.ordered_at AND r.status<>'CANCELLED'
            AND (EXISTS(SELECT 1 FROM review_item n WHERE n.workspace_id=r.workspace_id AND n.review_id=r.id
                   AND n.item_id=r.item_id AND n.practice_id=:practiceId AND n.state='JUDGED')
              OR (r.status IN ('QUEUED','RUNNING') AND EXISTS(SELECT 1 FROM review_practice p
                   WHERE p.workspace_id=r.workspace_id AND p.review_id=r.id AND p.practice_id=:practiceId
                     AND p.status IN ('QUEUED','READY','RUNNING')))))
        """, nativeQuery = true)
    boolean existsNewerReviewTakingOverPractice(long workspaceId, UUID reviewId, long practiceId);

    /**
     * Whether newer reviews of the same item, not trials, ended complete or partial with a result and judged every
     * practice that this review judged (RV3 V6). A practice that no newer review measured keeps this review.
     */
    @Query(value = """
        WITH newer AS (
          SELECT r.id FROM review o JOIN review r ON r.workspace_id=o.workspace_id AND r.item_id=o.item_id
          WHERE o.workspace_id=:workspaceId AND o.id=:reviewId AND r.kind='ITEM' AND r.id<>o.id
            AND r.ordered_at>o.ordered_at AND r.status IN ('COMPLETE','PARTIAL')
            AND EXISTS(SELECT 1 FROM review_check first WHERE first.workspace_id=r.workspace_id AND first.review_id=r.id))
        SELECT EXISTS(SELECT 1 FROM newer) AND NOT EXISTS(
          SELECT 1 FROM review_item m WHERE m.workspace_id=:workspaceId AND m.review_id=:reviewId
            AND m.state='JUDGED' AND NOT EXISTS(
              SELECT 1 FROM review_item n JOIN newer ON newer.id=n.review_id
              WHERE n.workspace_id=:workspaceId AND n.item_id=m.item_id AND n.practice_id=m.practice_id
                AND n.state='JUDGED'))
        """, nativeQuery = true)
    boolean existNewerSealedReviewsOfEveryPractice(long workspaceId, UUID reviewId);

    /** The item's queued event reviews, oldest first: each one a newer occasion can replace before its claim. */
    @Query(value = """
        SELECT r.id FROM review r WHERE r.workspace_id=:workspaceId AND r.item_id=:itemId AND r.kind='ITEM'
          AND r.origin='EVENT' AND r.status='QUEUED' AND NOT r.cancel_requested
        ORDER BY r.ordered_at, r.id
        """, nativeQuery = true)
    List<UUID> findQueuedEventReviewIds(long workspaceId, long itemId);

    /** Whether another review of the item at {@code version}, not a trial, is still queued or running. */
    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM review r WHERE r.workspace_id=:workspaceId AND r.item_id=:itemId AND r.kind='ITEM'
          AND r.item_version=:version AND r.id<>:reviewId
          AND r.status IN ('QUEUED','RUNNING'))
        """, nativeQuery = true)
    boolean existsOtherOpenReviewAtVersion(long workspaceId, long itemId, String version, UUID reviewId);

    /** The occasion of the newest event review of the item at {@code version}. */
    @Query(value = """
        SELECT r.event_id FROM review r WHERE r.workspace_id=:workspaceId AND r.item_id=:itemId AND r.kind='ITEM'
          AND r.origin='EVENT' AND r.event_id IS NOT NULL AND r.item_version=:version
        ORDER BY r.ordered_at DESC, r.id DESC LIMIT 1
        """, nativeQuery = true)
    Optional<UUID> newestEventOccasionAtVersion(long workspaceId, long itemId, String version);

    /**
     * The result counts of item reviews, per review and practice: the results each review recorded, of those that
     * {@link BoardAudience#STAFF_CHECK} admits.
     */
    @Query(value = """
        SELECT r.review_id AS reviewId,r.practice_id AS practiceId,
          COUNT(*) FILTER(WHERE r.outcome='MET') AS met,
          COUNT(*) FILTER(WHERE r.outcome='NOT_MET') AS notMet,
          COUNT(*) FILTER(WHERE r.outcome='DOES_NOT_APPLY') AS doesNotApply,
          COUNT(*) FILTER(WHERE r.outcome='COULD_NOT_DETERMINE') AS couldNotDetermine
        FROM review_check r WHERE r.workspace_id=:ws AND r.review_id IN (:ids) AND\s""" + BoardAudience.STAFF_CHECK + """
         GROUP BY r.review_id,r.practice_id
        """, nativeQuery = true)
    List<PracticeCheckCounts> itemCheckCounts(long ws, Collection<UUID> ids);

    interface PracticeCheckCounts extends CheckCounts {
        UUID getReviewId();

        long getPracticeId();
    }

    interface CheckCounts {
        long getMet();

        long getNotMet();

        long getDoesNotApply();

        long getCouldNotDetermine();
    }

    @WorkspaceAgnostic("Route unfinished reviews to their workspace before reading protected assignments")
    @Query(value = """
        SELECT DISTINCT workspace_id FROM review WHERE kind IN ('ITEM','TRIAL')
        AND status IN ('QUEUED','RUNNING') ORDER BY workspace_id
        """, nativeQuery = true)
    List<Long> unfinishedReviewWorkspaces();

    interface Running {
        UUID getId();

        long getWorkspaceId();
    }

    @WorkspaceAgnostic("An emergency stop ends the running reviews of every workspace; each one ends in its own")
    @Query(value = """
        SELECT r.id AS id, r.workspace_id AS "workspaceId" FROM review r
        WHERE r.status = 'RUNNING' AND COALESCE(CAST(r.checks ->> 'startedAt' AS timestamptz), r.created_at) <= :at
        ORDER BY r.workspace_id, r.id
        """, nativeQuery = true)
    List<Running> runningSince(@Param("at") Instant at);

    @WorkspaceAgnostic("Selects workspaces with expired proof; each workspace is erased in its own scoped transaction")
    @Query(value = """
        SELECT DISTINCT workspace_id
        FROM review_check WHERE recorded_at<=:cutoff UNION SELECT DISTINCT workspace_id FROM review
        WHERE origin='TRIAL' AND report IS NOT NULL AND completed_at<=:trialCutoff ORDER BY workspace_id
        """, nativeQuery = true)
    List<Long> workspacesWithExpiredProof(Instant cutoff, Instant trialCutoff);

    /**
     * Clears the report of each trial that ended at or before the cutoff: the report is what cites someone's work. The
     * trial's row stays, as every review's does, and job retention removes its jobs and runs. It locks the trials in id
     * order first, the order a workspace purge locks them in.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE review SET report=NULL WHERE workspace_id=:workspaceId AND id IN (SELECT id FROM review
        WHERE workspace_id=:workspaceId AND origin='TRIAL' AND report IS NOT NULL AND completed_at<=:cutoff
        ORDER BY id FOR UPDATE)
        """, nativeQuery = true)
    int clearExpiredTrialReports(long workspaceId, Instant cutoff);

    @Query(value = """
        SELECT r.id FROM review r JOIN review_practice p ON p.workspace_id=r.workspace_id AND p.review_id=r.id
        WHERE r.workspace_id=:workspaceId AND r.requested_by_id=:accountId AND r.kind='TRIAL'
          AND r.status='COMPLETE' AND p.practice_version_id=:versionId
        ORDER BY r.completed_at DESC,r.id DESC LIMIT 1
        """, nativeQuery = true)
    Optional<UUID> lastTrialForEstimate(long workspaceId, long accountId, long versionId);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.review.TrialReviews$TrialRun(
            p.practiceVersionId, r.id,
            CASE WHEN cast(function('jsonb_extract_path_text', r.checks, 'savedTrial') AS String) = 'true'
                 THEN true ELSE false END,
            r.status, p.status, r.createdAt)
        FROM Review r JOIN ReviewPractice p ON p.workspaceId = r.workspaceId AND p.reviewId = r.id
        WHERE r.workspaceId = :workspaceId AND r.origin = de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin.TRIAL
          AND p.practiceVersionId IN :versionIds
        """)
    List<TrialReviews.TrialRun> findTrialRuns(long workspaceId, Collection<Long> versionIds);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.review.TrialReviews$TrialState(
            p.practiceId, r.id, r.status, p.status)
        FROM Review r JOIN ReviewPractice p ON p.workspaceId = r.workspaceId AND p.reviewId = r.id
        WHERE r.workspaceId = :workspaceId AND r.origin = de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin.TRIAL
          AND p.practiceId IN :practiceIds ORDER BY r.id
        """)
    List<TrialReviews.TrialState> findTrialStates(long workspaceId, Collection<Long> practiceIds);

    @Query(value = """
        SELECT r.id FROM review r
        JOIN review_practice p ON p.workspace_id=r.workspace_id AND p.review_id=r.id
        WHERE r.workspace_id=:workspaceId AND r.origin='TRIAL' AND p.practice_id=:practiceId
        ORDER BY r.id FOR UPDATE OF r
        """, nativeQuery = true)
    List<UUID> lockTrialsOf(long workspaceId, long practiceId);

    /** The reviews that still hold a question which a session asked in this time, in the order of their locks. */
    @Query(value = """
        SELECT id FROM review WHERE workspace_id=:workspaceId AND cause_source='SESSION' AND question IS NOT NULL
          AND created_at BETWEEN :from AND :to ORDER BY id
        """, nativeQuery = true)
    List<UUID> askedBySessions(long workspaceId, Instant from, Instant to);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true)
    @Query(
            value =
                    "UPDATE review SET question=NULL,question_sources=NULL WHERE workspace_id=:workspaceId AND id IN (:ids)",
            nativeQuery = true)
    void eraseQuestions(long workspaceId, Collection<UUID> ids);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(
            value = "DELETE FROM review WHERE workspace_id = :workspaceId AND origin = 'TRIAL' AND id IN (:trials)",
            nativeQuery = true)
    void deleteTrials(long workspaceId, Collection<UUID> trials);

    /**
     * The reviews of this kind of item that completed since {@code since} and whose cost shows what a review costs. A
     * trial runs one practice, so its cost would pull the mean of a complete review down.
     */
    @Query(value = """
        SELECT r.id FROM review r
        WHERE r.workspace_id = :workspaceId AND r.item_kind = :itemKind AND r.""" + REVIEWED_WORK + """

          AND r.status IN ('COMPLETE', 'PARTIAL') AND r.completed_at >= :since
        """, nativeQuery = true)
    List<UUID> findCompletedSince(long workspaceId, String itemKind, Instant since);

    long countByWorkspaceIdAndKindNotAndCreatedAtGreaterThanEqual(long workspaceId, ReviewKind kind, Instant since);

    long countByWorkspaceIdAndRequestedByIdAndOriginAndCreatedAtGreaterThanEqual(
            long workspaceId, long accountId, ReviewOrigin origin, Instant since);

    /** Whether a person asked for a review of the item since then. One that ended because practices went off,
     * or because an admin stopped the instance, does not count. */
    @Query("""
        SELECT count(r) > 0 FROM Review r
        WHERE r.workspaceId = :workspaceId AND r.itemId = :itemId AND r.origin = 'REQUEST'
          AND r.createdAt >= :since
          AND (r.causeSource IS NULL OR r.causeSource <> 'SESSION')
          AND (r.stopReason IS NULL OR r.stopReason NOT IN ('PRACTICES_DISABLED', 'EMERGENCY_STOP'))
        """)
    boolean existsRequestSince(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("since") Instant since);

    /** The look of the item's session with the same item, revision and question that waits or runs. */
    @Query("""
        SELECT r.id FROM Review r
        WHERE r.workspaceId = :workspaceId AND r.itemId = :itemId AND r.requestDigest = :digest
          AND r.causeSource = 'SESSION' AND r.status IN ('QUEUED', 'RUNNING') AND NOT r.cancelRequested
        ORDER BY r.createdAt LIMIT 1
        """)
    Optional<UUID> findSameLook(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("digest") String digest);

    @Query("""
        SELECT count(r) FROM Review r
        WHERE r.workspaceId = :workspaceId AND r.itemId = :itemId AND r.itemVersion = :version
          AND r.kind = 'ITEM' AND r.causeSource = 'SESSION'
        """)
    long countLooks(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("version") String version);

    boolean existsByWorkspaceIdAndItemIdAndStatusInAndKindNot(
            long workspaceId, long itemId, Collection<ReviewStatus> statuses, ReviewKind kind);

    @WorkspaceAgnostic("Hashes the supplied model snapshot without reading tenant rows")
    @Query(value = "SELECT review_model_digest(CAST(:models AS jsonb))", nativeQuery = true)
    String modelDigest(@Param("models") String models);

    @Query("SELECT new de.tum.cit.aet.hephaestus.reviews.review.ReviewVersionFacts("
            + "r.itemId, r.itemVersion, r.versionKind) FROM Review r"
            + " WHERE r.id = :reviewId AND r.workspaceId = :workspaceId")
    Optional<ReviewVersionFacts> findVersionFacts(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    @Query("SELECT new de.tum.cit.aet.hephaestus.reviews.review.ReviewAudienceRow("
            + "r.itemId, r.kind, r.origin, r.audience) FROM Review r"
            + " WHERE r.id = :reviewId AND r.workspaceId = :workspaceId")
    Optional<ReviewAudienceRow> findAudienceRow(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    Optional<Review> findByIdAndWorkspaceId(UUID id, long workspaceId);

    /**
     * The request of a board review ({@link BoardReviews}) or of a review with a person's question; empty for any other
     * review, also for one that a session asks for.
     */
    @Query(
            value = "SELECT v.requested_by_id AS \"requestedById\" FROM review v"
                    + " WHERE v.id = :reviewId AND v.workspace_id = :workspaceId AND (" + BoardReviews.REVIEW_V
                    + " OR (v.question IS NOT NULL AND v.cause_source IS DISTINCT FROM 'SESSION'))",
            nativeQuery = true)
    Optional<BoardRequest> findBoardRequest(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    @Query(
            value = "SELECT v.id FROM review v WHERE v.workspace_id = :workspaceId AND v.item_id = :itemId"
                    + " AND v.kind = 'ITEM' AND " + BoardReviews.REVIEW_V + " ORDER BY v.created_at DESC, v.id",
            nativeQuery = true)
    List<UUID> findOfBoard(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** See {@link #findBoardRequest}. */
    interface BoardRequest {
        /** Null once the person's data was removed. */
        @Nullable
        Long getRequestedById();
    }

    /** The board reviews that the account asked for. */
    @WorkspaceAgnostic("A person's export and erasure span workspaces")
    @Query(
            value = "SELECT v.id FROM review v WHERE v.requested_by_id = :accountId AND " + BoardReviews.REVIEW_V,
            nativeQuery = true)
    List<UUID> findBoardReviewsOf(@Param("accountId") long accountId);

    /** The review of the board; empty for any other review, as for an unknown one. */
    @Query(
            value = "SELECT v.* FROM review v WHERE v.id = :reviewId AND v.workspace_id = :workspaceId"
                    + " AND v.item_id = :itemId AND " + BoardReviews.REVIEW_V,
            nativeQuery = true)
    Optional<Review> findOfBoard(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("reviewId") UUID reviewId);

    /** The newest reviews of the board, the newest first. */
    @Query(
            value = "SELECT v.* FROM review v WHERE v.workspace_id = :workspaceId AND v.item_id = :itemId AND "
                    + BoardReviews.REVIEW_V + " ORDER BY v.created_at DESC, v.id DESC LIMIT :limit",
            nativeQuery = true)
    List<Review> findNewestOfBoard(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("limit") int limit);

    /**
     * How many of the member's board reviews of the version, made with exactly these practice versions, failed,
     * stopped partway or were cancelled: each one lets the member ask again.
     *
     * @param practiceVersions {@code practiceId:versionId} in practice order, joined with commas
     */
    @Query(
            value = "SELECT count(*) FROM review v WHERE v.workspace_id = :workspaceId AND v.item_id = :itemId"
                    + " AND v.item_version = :version AND v.requested_by_id = :accountId AND "
                    + BoardReviews.REVIEW_V + """
                     AND v.status IN ('FAILED', 'PARTIAL', 'CANCELLED')
                     AND CAST(:practiceVersions AS text) = (
                         SELECT string_agg(rp.practice_id || ':' || rp.practice_version_id, ',' ORDER BY rp.practice_id)
                         FROM review_practice rp
                         WHERE rp.review_id = v.id AND rp.workspace_id = v.workspace_id)
                    """,
            nativeQuery = true)
    long countRetriableOfBoard(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("version") String version,
            @Param("accountId") long accountId,
            @Param("practiceVersions") String practiceVersions);

    List<Review> findByWorkspaceIdAndIdIn(long workspaceId, Collection<UUID> ids);

    /**
     * The copies of the work whose words each review can hold: its own, and that of each review of the same item that
     * began before it ended. A run is told the problems that earlier reviews found. A null copy names a review that
     * read its work without a copy, or whose copy was withdrawn.
     */
    @Query(value = """
        SELECT r.id AS "reviewId", r.item_id AS "itemId", o.runtime_manifest_id AS "copyId" FROM review r
        JOIN review o ON o.workspace_id=r.workspace_id AND o.item_id=r.item_id
        WHERE r.workspace_id=:workspaceId AND r.id IN (:ids)
          AND (o.id=r.id OR ((r.completed_at IS NULL OR o.created_at<=r.completed_at)
            AND (o.runtime_manifest_id IS NOT NULL OR o.checks->>'startedAt' IS NOT NULL
              OR EXISTS(SELECT 1 FROM review_check x WHERE x.workspace_id=o.workspace_id AND x.review_id=o.id))))
        """, nativeQuery = true)
    List<ReadCopy> readCopies(long workspaceId, Collection<UUID> ids);

    interface ReadCopy {
        UUID getReviewId();

        long getItemId();

        @Nullable
        UUID getCopyId();
    }

    Optional<Review> findByWorkspaceIdAndRequestKey(long workspaceId, UUID requestKey);

    List<Review> findByWorkspaceIdAndRequestedByIdAndRequestKeyIn(
            long workspaceId, long requestedById, Collection<UUID> requestKeys);

    Optional<Review> findByWorkspaceIdAndEventId(long workspaceId, UUID eventId);

    @Query("""
        SELECT r.eventId FROM Review r
        WHERE r.workspaceId = :workspaceId AND r.itemId = :itemId AND r.eventId IN :eventIds
        """)
    Set<UUID> findCommittedEventIds(long workspaceId, long itemId, Collection<UUID> eventIds);

    boolean existsByWorkspaceIdAndBatchIdAndItemIdAndStatusNot(
            long workspaceId, UUID batchId, long itemId, ReviewStatus status);

    List<Review> findByWorkspaceIdAndBatchIdOrderByCreatedAtAsc(long workspaceId, UUID batchId);

    List<Review> findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(long workspaceId, long itemId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Review r WHERE r.id = :id AND r.workspaceId = :workspaceId")
    Optional<Review> lockByIdAndWorkspaceId(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** Every review with jobs to run, whoever may read it. Use it for counts and decisions, never for a list. */
    @Query(
            value =
                    "SELECT q.id FROM review q WHERE q.workspace_id = :workspaceId AND q.status IN ('QUEUED','RUNNING')",
            nativeQuery = true)
    Set<UUID> findActiveIds(@Param("workspaceId") long workspaceId);

    /** The reviews with jobs to run that the reader may read (ADR 0125 decision 14; ADR 0118 decision 8). */
    @Query(value = """
        SELECT q.id FROM review q
        WHERE q.workspace_id = :workspaceId AND q.status IN ('QUEUED','RUNNING')
          AND (q.requested_by_id = :reader OR q.kind <> 'TRIAL')
          AND\s""" + IN_REVIEW_HISTORY + " AND NOT " + BoardAudience.REVIEW_HIDDEN, nativeQuery = true)
    Set<UUID> findReadableActiveIds(@Param("workspaceId") long workspaceId, @Param("reader") long reader);

    /** The review held against a delete, or nothing when it is gone or a delete holds it. It never waits. */
    @Query(value = """
            SELECT id FROM review WHERE workspace_id = :workspaceId AND id = :reviewId
            FOR KEY SHARE SKIP LOCKED
            """, nativeQuery = true)
    Optional<UUID> tryHoldKey(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);
}
