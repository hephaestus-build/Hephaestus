package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewSetupRefDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanMembershipQueries;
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
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "review", propagate = false)
public interface ReviewRepository extends JpaRepository<Review, UUID>, ReviewQueries, ScanMembershipQueries {
    /** Counts of reviewed work include item reviews and scans. Prefix with the review alias. */
    String REVIEWED_WORK = "kind IN ('ITEM','SCAN')";

    /** SQL counterpart of Review.hiddenFromReviewHistory. The case may already have ended. */
    String IN_REVIEW_HISTORY = "(q." + REVIEWED_WORK
            + " OR (q.requested_by_id=:reader AND q.checks->>'savedTrial' IS DISTINCT FROM 'true'))";

    String SUBMITTED_TEAM_REVIEWS_WITH_RESULTS = """
        SELECT q.id AS "id", q.item_id AS "itemId", q.item_version AS "itemVersion" FROM review q
        WHERE q.workspace_id = :workspaceId AND q.audience = 'TEAM' AND q.version_kind = 'SUBMITTED_VERSION'
          AND q.audience_team_id = ANY(CAST(:teamIds AS uuid[]))
          AND EXISTS (SELECT 1 FROM result r WHERE r.workspace_id = q.workspace_id AND r.review_id = q.id)
        """;

    /** With a later review, only an earlier review whose queued feedback that personal review can replace. */
    @Query(value = """
        SELECT r.* FROM review r
        WHERE r.workspace_id = :workspaceId AND r.id = :reviewId
          AND (CAST(:laterReview AS uuid) IS NULL OR EXISTS (
            SELECT 1 FROM review later WHERE later.workspace_id = :workspaceId
              AND later.id = :laterReview AND later.audience = 'PERSONAL'
              AND (r.ordered_at, r.created_at, r.id) < (later.ordered_at, later.created_at, later.id)))
        """, nativeQuery = true)
    Optional<Review> findBefore(long workspaceId, UUID reviewId, @Nullable UUID laterReview);

    /** The submitted versions whose results can appear on the reader's shared routes. */
    @Query(value = SUBMITTED_TEAM_REVIEWS_WITH_RESULTS, nativeQuery = true)
    List<SubmittedReviewRow> findSubmittedTeamReviewsWithResults(long workspaceId, String teamIds);

    /** A review of a submitted version as the version check reads it, without loading the review. */
    interface SubmittedReviewRow {
        UUID getId();

        long getItemId();

        @Nullable
        String getItemVersion();
    }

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

    /** Pins the first producer: the column is never written again, and the entity never writes it. */
    @Modifying
    @Query(value = """
        UPDATE review SET feedback_producer = :producer
        WHERE workspace_id = :workspaceId AND id = :reviewId AND feedback_producer IS NULL
        """, nativeQuery = true)
    int pinFeedbackProducer(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("producer") String producer);

    /**
     * Writes the review's first seal once: its earliest result, or {@code at}. A review whose first results the
     * previous release recorded thus keeps the earliest of them.
     */
    @Modifying
    @Query(value = """
        UPDATE review SET sealed_at = LEAST(:at, (SELECT min(s.recorded_at) FROM result s
            WHERE s.workspace_id = review.workspace_id AND s.review_id = review.id))
        WHERE workspace_id = :workspaceId AND id = :reviewId AND sealed_at IS NULL
        """, nativeQuery = true)
    int recordFirstSeal(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId, @Param("at") Instant at);

    /**
     * Whether a later review of the item, not cancelled and not a trial, takes the practice over from this one: it
     * already judged or reused it, or it is still open with the practice selected. A later review that ended without
     * measuring the practice takes nothing over.
     */
    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM review o JOIN review r ON r.workspace_id=o.workspace_id AND r.item_id=o.item_id
          WHERE o.workspace_id=:workspaceId AND o.id=:reviewId AND r.kind='ITEM' AND r.id<>o.id
            AND r.ordered_at>o.ordered_at AND r.status<>'CANCELLED'
            AND (EXISTS(SELECT 1 FROM review_item n WHERE n.workspace_id=r.workspace_id AND n.review_id=r.id
                   AND n.item_id=r.item_id AND n.practice_id=:practiceId AND n.state IN ('JUDGED','REUSED'))
              OR (r.status IN ('QUEUED','RUNNING') AND EXISTS(SELECT 1 FROM review_practice p
                   WHERE p.workspace_id=r.workspace_id AND p.review_id=r.id AND p.practice_id=:practiceId
                     AND p.status IN ('QUEUED','READY','RUNNING')))))
        """, nativeQuery = true)
    boolean existsNewerReviewTakingOverPractice(long workspaceId, UUID reviewId, long practiceId);

    /**
     * Whether newer reviews of the same item, not trials, have sealed complete or partial and judged every practice
     * that this review judged (RV3 V6). A practice that no newer review measured keeps this review. A newer review that
     * reused the result writes no feedback about it, so it takes nothing over.
     */
    @Query(value = """
        WITH newer AS (
          SELECT r.id FROM review o JOIN review r ON r.workspace_id=o.workspace_id AND r.item_id=o.item_id
          WHERE o.workspace_id=:workspaceId AND o.id=:reviewId AND r.kind='ITEM' AND r.id<>o.id
            AND r.ordered_at>o.ordered_at AND r.sealed_at IS NOT NULL AND r.status IN ('COMPLETE','PARTIAL'))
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
     * {@link TeamAudience#STAFF_RESULT} admits.
     */
    @Query(value = """
        SELECT r.review_id AS reviewId,r.practice_id AS practiceId,
          COUNT(*) FILTER(WHERE r.outcome='MET') AS met,
          COUNT(*) FILTER(WHERE r.outcome='NOT_MET') AS notMet,
          COUNT(*) FILTER(WHERE r.outcome='DOES_NOT_APPLY') AS doesNotApply,
          COUNT(*) FILTER(WHERE r.outcome='COULD_NOT_DETERMINE') AS couldNotDetermine
        FROM result r WHERE r.workspace_id=:ws AND r.review_id IN (:ids) AND\s""" + TeamAudience.STAFF_RESULT + """
         GROUP BY r.review_id,r.practice_id
        """, nativeQuery = true)
    List<PracticeResultCounts> itemResultCounts(
            long ws, Collection<UUID> ids, String readableTeams, String endedReviews);

    /**
     * The result counts of scans, per review and practice: each result a member of the scan retains, once, of those
     * that {@link TeamAudience#STAFF_RESULT} admits.
     */
    @Query(value = """
        SELECT m.review_id AS reviewId,r.practice_id AS practiceId,
          COUNT(DISTINCT r.id) FILTER(WHERE r.outcome='MET') AS met,
          COUNT(DISTINCT r.id) FILTER(WHERE r.outcome='NOT_MET') AS notMet,
          COUNT(DISTINCT r.id) FILTER(WHERE r.outcome='DOES_NOT_APPLY') AS doesNotApply,
          COUNT(DISTINCT r.id) FILTER(WHERE r.outcome='COULD_NOT_DETERMINE') AS couldNotDetermine
        FROM review_item m JOIN result r ON r.id=m.result_id AND r.workspace_id=m.workspace_id
        WHERE m.workspace_id=:ws AND m.review_id IN (:ids) AND\s""" + TeamAudience.STAFF_RESULT + """
         GROUP BY m.review_id,r.practice_id
        """, nativeQuery = true)
    List<PracticeResultCounts> scanResultCounts(
            long ws, Collection<UUID> ids, String readableTeams, String endedReviews);

    interface PracticeResultCounts extends ResultCounts {
        UUID getReviewId();

        long getPracticeId();
    }

    interface ResultCounts {
        long getMet();

        long getNotMet();

        long getDoesNotApply();

        long getCouldNotDetermine();
    }

    @WorkspaceAgnostic("The scan driver discovers active work across workspaces before scoped assignment checks")
    @Query(
            value = "SELECT id AS reviewId,workspace_id AS workspaceId FROM review WHERE kind='SCAN'"
                    + " AND status IN ('QUEUED','RUNNING') ORDER BY created_at,id::text",
            nativeQuery = true)
    List<ActiveScanRow> activeScans(Pageable page);

    interface ActiveScanRow {
        UUID getReviewId();

        long getWorkspaceId();
    }

    @WorkspaceAgnostic("Selects workspaces with expired proof; each workspace is erased in its own scoped transaction")
    @Query(value = """
        SELECT DISTINCT workspace_id FROM review WHERE kind='SCAN' AND completed_at<=:cutoff AND
        COALESCE((report->>'expired')::boolean,false)=false UNION SELECT DISTINCT workspace_id
        FROM result WHERE recorded_at<=:cutoff UNION SELECT DISTINCT workspace_id FROM review
        WHERE origin='TRIAL' AND report IS NOT NULL AND completed_at<=:trialCutoff ORDER BY workspace_id
        """, nativeQuery = true)
    List<Long> workspacesWithExpiredProof(Instant cutoff, Instant trialCutoff);

    @Query(value = """
        SELECT id FROM review WHERE workspace_id=:workspaceId AND kind='SCAN' AND completed_at<=:cutoff
        AND COALESCE((report->>'expired')::boolean,false)=false ORDER BY id::text
        """, nativeQuery = true)
    List<UUID> expiredScanIds(long workspaceId, Instant cutoff);

    /**
     * Clears the report of each trial that ended at or before the cutoff: the report is what cites someone's work. The
     * trial's row stays, as every review's does, and job retention removes its jobs and runs. It locks the trials in id
     * order first, the order a workspace purge locks them in.
     */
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
                 THEN null ELSE r.requestedById END,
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

    @Modifying
    @Query(value = """
        DELETE FROM review WHERE workspace_id = :workspaceId AND origin = 'TRIAL' AND id IN (
            SELECT r.id FROM review r
            JOIN review_practice p ON p.workspace_id=r.workspace_id AND p.review_id=r.id
            WHERE r.workspace_id=:workspaceId AND r.origin='TRIAL' AND p.practice_id=:practiceId
            ORDER BY r.id FOR UPDATE OF r)
        """, nativeQuery = true)
    void deleteTrialsOf(long workspaceId, long practiceId);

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

    /** Whether a person asked for a review of the item since then. One that ended because practices went off does not count. */
    @Query("""
        SELECT count(r) > 0 FROM Review r
        WHERE r.workspaceId = :workspaceId AND r.itemId = :itemId AND r.origin = 'REQUEST'
          AND r.createdAt >= :since
          AND (r.stopReason IS NULL OR r.stopReason <> 'PRACTICES_DISABLED')
        """)
    boolean existsRequestSince(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("since") Instant since);

    boolean existsByWorkspaceIdAndItemIdAndStatusInAndKindNot(
            long workspaceId, long itemId, Collection<ReviewStatus> statuses, ReviewKind kind);

    long countByWorkspaceIdAndKindAndStatusIn(long workspaceId, ReviewKind kind, Collection<ReviewStatus> statuses);

    /** Lets one server at a time start a trial of the workspace. It does not wait, and it ends with the transaction. */
    @Query(
            value =
                    "SELECT pg_try_advisory_xact_lock(hashtextextended('trial-start:' || CAST(:workspaceId AS text), 0))",
            nativeQuery = true)
    boolean tryHoldTrialStart(@Param("workspaceId") long workspaceId);

    @WorkspaceAgnostic("Hashes the supplied model snapshot without reading tenant rows")
    @Query(value = "SELECT review_model_digest(CAST(:models AS jsonb))", nativeQuery = true)
    String modelDigest(@Param("models") String models);

    @Query("SELECT new de.tum.cit.aet.hephaestus.reviews.review.ReviewVersionFacts("
            + "r.itemId, r.itemVersion, r.versionKind) FROM Review r"
            + " WHERE r.id = :reviewId AND r.workspaceId = :workspaceId")
    Optional<ReviewVersionFacts> findVersionFacts(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    @Query("SELECT new de.tum.cit.aet.hephaestus.reviews.review.ReviewAudienceRow("
            + "r.itemId, r.kind, r.origin, r.audience, r.audienceTeamId) FROM Review r"
            + " WHERE r.id = :reviewId AND r.workspaceId = :workspaceId")
    Optional<ReviewAudienceRow> findAudienceRow(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /**
     * The version that the newest earlier closed review read for the practice, of the same item and review setup as
     * {@code reviewId}, a trial aside. Review rows stay when the results of an ended version are deleted, so this names
     * the baseline also then.
     */
    @Query(value = """
        SELECT r.item_version FROM review current
        JOIN review r ON r.workspace_id = current.workspace_id AND r.item_id = current.item_id
          AND r.setup_id IS NOT DISTINCT FROM current.setup_id
          AND (r.ordered_at, r.created_at, r.id) < (current.ordered_at, current.created_at, current.id)
        JOIN review_practice p ON p.review_id = r.id AND p.workspace_id = r.workspace_id
        WHERE current.workspace_id = :workspaceId AND current.id = :reviewId AND p.practice_id = :practiceId
          AND r.kind = 'ITEM' AND r.completed_at IS NOT NULL
        ORDER BY r.ordered_at DESC, r.created_at DESC, r.id DESC LIMIT 1
        """, nativeQuery = true)
    Optional<String> findBaselineVersion(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("practiceId") long practiceId);

    Optional<Review> findByIdAndWorkspaceId(UUID id, long workspaceId);

    /**
     * The review's own item, audience and kind, one row for each distinct version that it pins, or one row with no
     * version. Empty when the workspace holds no such review.
     */
    @Query(value = """
            SELECT DISTINCT v.item_id AS "itemId", v.audience AS audience, v.kind AS kind,
                p.practice_version_id AS "versionId"
            FROM review v LEFT JOIN review_practice p ON p.review_id = v.id AND p.workspace_id = v.workspace_id
                AND p.practice_version_id IS NOT NULL
            WHERE v.id = :reviewId AND v.workspace_id = :workspaceId
            """, nativeQuery = true)
    List<TeamWorkShape> teamWorkShape(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /** See {@link #teamWorkShape}. */
    interface TeamWorkShape {
        long getItemId();

        String getAudience();

        String getKind();

        @Nullable
        Long getVersionId();
    }

    /** The request of a private review ({@link PrivateReviews}); empty for any other review. */
    @Query(
            value = "SELECT v.requested_by_id AS \"requestedById\" FROM review v"
                    + " WHERE v.id = :reviewId AND v.workspace_id = :workspaceId AND " + PrivateReviews.REVIEW_V,
            nativeQuery = true)
    Optional<PrivateRequest> findPrivateRequest(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /** See {@link #findPrivateRequest}. */
    interface PrivateRequest {
        /** Null once the person's data was removed. */
        @Nullable
        Long getRequestedById();
    }

    /** The private reviews that the account asked for. */
    @WorkspaceAgnostic("A person's export and erasure span workspaces")
    @Query(
            value = "SELECT v.id FROM review v WHERE v.requested_by_id = :accountId AND " + PrivateReviews.REVIEW_V,
            nativeQuery = true)
    List<UUID> findPrivateIdsOf(@Param("accountId") long accountId);

    /** The member's own private review; empty for any other review, as for an unknown one. */
    @Query(
            value = "SELECT v.* FROM review v WHERE v.id = :reviewId AND v.workspace_id = :workspaceId"
                    + " AND v.requested_by_id = :accountId AND " + PrivateReviews.REVIEW_V,
            nativeQuery = true)
    Optional<Review> findPrivate(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("accountId") long accountId);

    /** The member's private review of the item that they asked for last. */
    @Query(
            value = "SELECT v.* FROM review v WHERE v.workspace_id = :workspaceId AND v.item_id = :itemId"
                    + " AND v.requested_by_id = :accountId AND " + PrivateReviews.REVIEW_V
                    + " ORDER BY v.created_at DESC, v.id DESC LIMIT 1",
            nativeQuery = true)
    Optional<Review> findNewestPrivate(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("accountId") long accountId);

    /**
     * How many of the member's private reviews of the version, made with exactly these practice versions, failed,
     * stopped partway or were cancelled: each one lets the member ask again.
     *
     * @param practiceVersions {@code practiceId:versionId} in practice order, joined with commas
     */
    @Query(
            value = "SELECT count(*) FROM review v WHERE v.workspace_id = :workspaceId AND v.item_id = :itemId"
                    + " AND v.item_version = :version AND v.requested_by_id = :accountId AND "
                    + PrivateReviews.REVIEW_V + """
                     AND v.status IN ('FAILED', 'PARTIAL', 'CANCELLED')
                     AND CAST(:practiceVersions AS text) = (
                         SELECT string_agg(rp.practice_id || ':' || rp.practice_version_id, ',' ORDER BY rp.practice_id)
                         FROM review_practice rp
                         WHERE rp.review_id = v.id AND rp.workspace_id = v.workspace_id)
                    """,
            nativeQuery = true)
    long countRetriablePrivate(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("version") String version,
            @Param("accountId") long accountId,
            @Param("practiceVersions") String practiceVersions);

    List<Review> findByWorkspaceIdAndIdIn(long workspaceId, Collection<UUID> ids);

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

    /**
     * The scans of an item with the same setup and the same team as a review, newest first: the candidates for its
     * baseline (ADR 0167 decision 6). Both compare null-safe. A setup can serve several teams, and a team review whose
     * setup was deleted has no setup, so the team is matched on its own.
     */
    @Query(value = """
        SELECT q.* FROM review q
        WHERE q.workspace_id = :workspaceId AND q.item_id = :itemId AND q.kind = 'SCAN'
          AND q.setup_id IS NOT DISTINCT FROM CAST(:setupId AS uuid)
          AND q.audience_team_id IS NOT DISTINCT FROM CAST(:teamId AS uuid)
        ORDER BY q.ordered_at DESC
        """, nativeQuery = true)
    List<Review> findScansOfSetupAndTeam(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("setupId") @Nullable UUID setupId,
            @Param("teamId") @Nullable UUID teamId);

    /** The name of each review setup of {@code setupIds} that still exists. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewSetupRefDTO(s.id, s.name)
          FROM ReviewSetup s
         WHERE s.workspaceId = :workspaceId AND s.id IN :setupIds
        """)
    List<ReviewSetupRefDTO> findSetupRefs(
            @Param("workspaceId") long workspaceId, @Param("setupIds") Collection<UUID> setupIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Review r WHERE r.id = :id AND r.workspaceId = :workspaceId")
    Optional<Review> lockByIdAndWorkspaceId(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** Operational fields only. Access to a saved case and the test report remains with the requester. */
    @Query(value = """
        SELECT CAST(q.checks->>'comparisonId' AS uuid) AS comparisonId,
               q.created_at AS startedAt, q.status AS state, a.hold_reason AS hold,
               a.lease_epoch + CASE WHEN a.state='QUEUED' THEN 1 ELSE 0 END AS attempt,
               usage.models, usage.tokens, q.completed_at AS completedAt
        FROM review q
        LEFT JOIN LATERAL (SELECT r.hold_reason,r.lease_epoch,r.state FROM review_job j
             JOIN agent_run r ON r.workspace_id=j.workspace_id AND r.id=j.run_id
             WHERE j.workspace_id=q.workspace_id AND j.review_id=q.id ORDER BY r.created_at DESC LIMIT 1) a ON true
        LEFT JOIN LATERAL (SELECT string_agg(DISTINCT e.model, ', ' ORDER BY e.model) AS models,
             SUM(e.input_tokens+e.cache_read_tokens+e.cache_write_tokens+e.output_tokens) FILTER (WHERE e.call_state='ENDED') AS tokens
             FROM llm_usage_event e WHERE e.workspace_id=q.workspace_id AND e.review_id=q.id) usage ON true
        WHERE q.workspace_id=:ws AND q.kind='TRIAL' AND q.checks->>'savedTrial'='true'
          AND q.checks->>'comparisonId' IN (
            SELECT x.checks->>'comparisonId' FROM review x WHERE x.workspace_id=:ws AND x.kind='TRIAL'
             AND x.status IN ('QUEUED','RUNNING') AND x.checks->>'savedTrial'='true')
        ORDER BY q.created_at,q.id
        """, nativeQuery = true)
    List<ActiveComparison> activeComparisons(long ws);

    interface ActiveComparison {
        UUID getComparisonId();

        Instant getStartedAt();

        String getState();

        @Nullable
        Instant getCompletedAt();

        @Nullable
        String getHold();

        @Nullable
        Integer getAttempt();

        @Nullable
        String getModels();

        @Nullable
        Long getTokens();
    }

    @Query(value = """
        SELECT j.id AS jobId, a.lease_epoch + CASE WHEN a.state='QUEUED' THEN 1 ELSE 0 END AS attempt,
          string_agg(DISTINCT e.model, ', ' ORDER BY e.model) AS models,
          SUM(e.input_tokens+e.cache_read_tokens+e.cache_write_tokens+e.output_tokens) FILTER (WHERE e.call_state='ENDED') AS tokens
        FROM review_job j JOIN agent_run a ON a.workspace_id=j.workspace_id AND a.id=j.run_id
        LEFT JOIN llm_usage_event e ON e.workspace_id=a.workspace_id AND e.run_id=a.id
        WHERE j.workspace_id=:ws AND j.id IN :ids GROUP BY j.id,a.lease_epoch,a.state
        """, nativeQuery = true)
    List<JobUsage> jobUsage(long ws, Collection<UUID> ids);

    interface JobUsage {
        UUID getJobId();

        int getAttempt();

        @Nullable
        String getModels();

        @Nullable
        Long getTokens();
    }

    /** One review per state, as in the review list. Do not recover a private clock from a bucket. */
    @Query(value = """
        WITH active AS (
           SELECT q.id, CASE WHEN j.status='RUNNING' THEN 'RUNNING'
                             WHEN r.hold_reason='BUDGET' THEN 'HELD' ELSE 'WAITING' END AS state,
                  CASE WHEN q.kind='TRIAL' THEN 'CALIBRATION'
                       WHEN bool_or(r.kind='REVIEW_COMPOSE') THEN 'MENTORING' ELSE 'REVIEW' END AS operation,
                  min(CASE WHEN j.status='RUNNING' AND r.started_at IS NOT NULL THEN r.started_at
                           WHEN r.hold_reason IS NOT NULL OR r.available_at>:now THEN r.created_at
                           ELSE r.available_at END) AS since
           FROM review q JOIN review_job j ON j.workspace_id=q.workspace_id AND j.review_id=q.id
           JOIN agent_run r ON r.workspace_id=j.workspace_id AND r.id=j.run_id
           WHERE q.workspace_id=:ws AND q.id=ANY(CAST(:ids AS uuid[])) AND j.status IN ('RUNNING','QUEUED')
           GROUP BY q.id,2
        )
        SELECT state,operation,count(*) AS amount,min(since) AS oldest,
               count(*) FILTER(WHERE since>:minute) AS fresh,
               count(*) FILTER(WHERE since<=:minute AND since>:five) AS waiting,
               count(*) FILTER(WHERE since<=:five) AS older
        FROM active GROUP BY state,operation ORDER BY state,operation
        """, nativeQuery = true)
    List<QueueGroup> queueGroups(long ws, UUID[] ids, Instant now, Instant minute, Instant five);

    interface QueueGroup {
        Instant getOldest();

        String getState();

        String getOperation();

        long getAmount();

        long getFresh();

        long getWaiting();

        long getOlder();
    }

    @Query(value = """
        SELECT count(*) FILTER (WHERE q.created_at>:hour AND q.created_at<=:now),
               count(*) FILTER (WHERE q.completed_at>:hour AND q.completed_at<=:now)
        FROM review q WHERE q.workspace_id=:ws AND (q.created_at>:hour OR q.completed_at>:hour)
          AND q.kind IN ('ITEM','SCAN') AND NOT\s""" + TeamAudience.REVIEW_HIDDEN, nativeQuery = true)
    ReviewFlow reviewFlow(long ws, String readableTeams, Instant hour, Instant now);

    record ReviewFlow(long arrived, long finished) {}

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
          AND\s""" + IN_REVIEW_HISTORY + " AND NOT " + TeamAudience.REVIEW_HIDDEN, nativeQuery = true)
    Set<UUID> findReadableActiveIds(
            @Param("workspaceId") long workspaceId,
            @Param("readableTeams") String readableTeams,
            @Param("reader") long reader);

    Optional<Review> findFirstByWorkspaceIdAndKindAndStatusInOrderByCreatedAtAsc(
            long workspaceId, ReviewKind kind, Collection<ReviewStatus> statuses);

    boolean existsByWorkspaceIdAndKindAndStatusIn(long workspaceId, ReviewKind kind, Collection<ReviewStatus> statuses);

    /** The review held against a delete, or nothing when it is gone or a delete holds it. It never waits. */
    @Query(value = """
            SELECT id FROM review WHERE workspace_id = :workspaceId AND id = :reviewId
            FOR KEY SHARE SKIP LOCKED
            """, nativeQuery = true)
    Optional<UUID> tryHoldKey(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);
}
