package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewSetupRefDTO;
import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.review.report.ScanMembershipQueries;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReviewRepository extends JpaRepository<Review, UUID>, ReviewQueries, ScanMembershipQueries {
    String SUBMITTED_TEAM_REVIEWS_WITH_RESULTS = """
        SELECT q.id AS "id", q.item_id AS "itemId", q.item_version AS "itemVersion" FROM review q
        WHERE q.workspace_id = :workspaceId AND q.audience = 'TEAM' AND q.version_kind = 'SUBMITTED_VERSION'
          AND q.audience_team_id = ANY(CAST(:teamIds AS uuid[]))
          AND EXISTS (SELECT 1 FROM result r WHERE r.workspace_id = q.workspace_id AND r.review_id = q.id)
        """;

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

    /** The review's report as the database holds it now, not as an entity loaded earlier holds it. */
    @Query(
            value = "SELECT CAST(report AS text) FROM review WHERE workspace_id = :workspaceId AND id = :reviewId",
            nativeQuery = true)
    Optional<String> findStoredReport(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /** Whether the database still holds the review's report now. */
    @Query(
            value = "SELECT EXISTS (SELECT 1 FROM review WHERE workspace_id = :workspaceId AND id = :reviewId"
                    + " AND report IS NOT NULL)",
            nativeQuery = true)
    boolean hasStoredReport(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /** The review's status, without loading the review. */
    @Query(value = "SELECT status FROM review WHERE workspace_id = :workspaceId AND id = :reviewId", nativeQuery = true)
    Optional<String> findStatus(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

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
          WHERE o.workspace_id=:workspaceId AND o.id=:reviewId AND r.kind='ITEM' AND r.origin<>'TRIAL' AND r.id<>o.id
            AND r.ordered_at>o.ordered_at AND r.status<>'CANCELLED'
            AND (EXISTS(SELECT 1 FROM review_item n WHERE n.workspace_id=r.workspace_id AND n.review_id=r.id
                   AND n.item_id=r.item_id AND n.practice_id=:practiceId AND n.state IN ('JUDGED','REUSED'))
              OR (r.status IN ('QUEUED','RUNNING') AND EXISTS(SELECT 1 FROM review_practice p
                   WHERE p.workspace_id=r.workspace_id AND p.review_id=r.id AND p.practice_id=:practiceId
                     AND p.status IN ('QUEUED','READY','RUNNING')))))
        """, nativeQuery = true)
    boolean existsNewerReviewTakingOverPractice(long workspaceId, UUID reviewId, long practiceId);

    /** Whether a newer review of the same item, not a trial, has sealed complete or partial (RV3 V6). */
    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM review o JOIN review r ON r.workspace_id=o.workspace_id AND r.item_id=o.item_id
          WHERE o.workspace_id=:workspaceId AND o.id=:reviewId AND r.kind='ITEM' AND r.origin<>'TRIAL' AND r.id<>o.id
            AND r.ordered_at>o.ordered_at AND r.sealed_at IS NOT NULL AND r.status IN ('COMPLETE','PARTIAL'))
        """, nativeQuery = true)
    boolean existsNewerSealedReview(long workspaceId, UUID reviewId);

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
          AND r.origin<>'TRIAL' AND r.item_version=:version AND r.id<>:reviewId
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

    /** The result counts of item reviews, per review and practice: the results each review recorded. */
    @Query(value = """
        SELECT r.review_id AS reviewId,r.practice_id AS practiceId,
          COUNT(*) FILTER(WHERE r.outcome='MET') AS met,
          COUNT(*) FILTER(WHERE r.outcome='NOT_MET') AS notMet,
          COUNT(*) FILTER(WHERE r.outcome='DOES_NOT_APPLY') AS doesNotApply,
          COUNT(*) FILTER(WHERE r.outcome='COULD_NOT_DETERMINE') AS couldNotDetermine
        FROM result r WHERE r.workspace_id=:ws AND r.review_id IN (:ids) GROUP BY r.review_id,r.practice_id
        """, nativeQuery = true)
    List<PracticeResultCounts> itemResultCounts(long ws, Collection<UUID> ids);

    /** The result counts of scans, per review and practice: each result a member of the scan retains, once. */
    @Query(value = """
        SELECT m.review_id AS reviewId,r.practice_id AS practiceId,
          COUNT(DISTINCT r.id) FILTER(WHERE r.outcome='MET') AS met,
          COUNT(DISTINCT r.id) FILTER(WHERE r.outcome='NOT_MET') AS notMet,
          COUNT(DISTINCT r.id) FILTER(WHERE r.outcome='DOES_NOT_APPLY') AS doesNotApply,
          COUNT(DISTINCT r.id) FILTER(WHERE r.outcome='COULD_NOT_DETERMINE') AS couldNotDetermine
        FROM review_item m JOIN result r ON r.id=m.result_id AND r.workspace_id=m.workspace_id
        WHERE m.workspace_id=:ws AND m.review_id IN (:ids) GROUP BY m.review_id,r.practice_id
        """, nativeQuery = true)
    List<PracticeResultCounts> scanResultCounts(long ws, Collection<UUID> ids);

    interface PracticeResultCounts extends ResultCounts {
        UUID getReviewId();

        long getPracticeId();
    }

    /** The feedback counts of each review on the page, per state, in one read. */
    @Query(
            value = "SELECT f.review_id AS reviewId,f.state,count(*) AS count FROM feedback f WHERE"
                    + " f.workspace_id=:ws AND f.review_id IN (:ids)"
                    + " AND " + TeamAudience.FEEDBACK_AVAILABLE
                    + " GROUP BY f.review_id,f.state",
            nativeQuery = true)
    List<ReviewFeedbackStateCount> feedbackCounts(long ws, Collection<UUID> ids, String endedReviews);

    interface ReviewFeedbackStateCount extends FeedbackStateCount {
        UUID getReviewId();
    }

    interface ResultCounts {
        long getMet();

        long getNotMet();

        long getDoesNotApply();

        long getCouldNotDetermine();
    }

    interface FeedbackStateCount {
        FeedbackState getState();

        long getCount();
    }

    @WorkspaceAgnostic("The scan driver discovers active work across workspaces before scoped assignment checks")
    @Query(
            value = "SELECT * FROM review WHERE kind='SCAN' AND status IN ('QUEUED','RUNNING')"
                    + " ORDER BY created_at,id::text",
            nativeQuery = true)
    List<Review> activeScans(Pageable page);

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

    // A call counts its measured cost, or its upper bound while it has no price (agent.usage
    // LlmUsageEventRepository.SPEND); a review with a call of neither has no known cost.
    @Query(value = """
        WITH costs AS (SELECT q.id,
            sum(CASE WHEN u.cost_bound_usd IS NOT NULL AND (u.call_state='OPEN' OR u.pricing_state='UNPRICED')
              THEN u.cost_bound_usd WHEN u.pricing_state<>'UNPRICED' THEN u.cost_usd END) AS cost,
            bool_or(u.pricing_state='UNPRICED' AND u.cost_bound_usd IS NULL) AS unpriced
          FROM review q JOIN item i ON i.id=q.item_id AND i.workspace_id=q.workspace_id
          JOIN llm_usage_event u ON u.review_id=q.id AND u.workspace_id=q.workspace_id
          WHERE q.workspace_id=:workspaceId AND i.kind=:itemKind AND q.status IN ('COMPLETE','PARTIAL')
            AND q.completed_at>=:since GROUP BY q.id)
        SELECT CASE WHEN bool_or(unpriced) THEN NULL ELSE avg(cost) END FROM costs
        """, nativeQuery = true)
    @Nullable
    BigDecimal meanCostPerReviewUsd(long workspaceId, String itemKind, Instant since);

    long countByWorkspaceIdAndCreatedAtGreaterThanEqual(long workspaceId, Instant since);

    long countByWorkspaceIdAndRequestedByIdAndOriginAndCreatedAtGreaterThanEqual(
            long workspaceId, long accountId, ReviewOrigin origin, Instant since);

    boolean existsByWorkspaceIdAndItemIdAndOriginAndCreatedAtGreaterThanEqual(
            long workspaceId, long itemId, ReviewOrigin origin, Instant since);

    boolean existsByWorkspaceIdAndItemIdAndStatusInAndOriginNot(
            long workspaceId, long itemId, Collection<ReviewStatus> statuses, ReviewOrigin origin);

    long countByWorkspaceIdAndOriginAndStatusIn(
            long workspaceId, ReviewOrigin origin, Collection<ReviewStatus> statuses);

    @WorkspaceAgnostic("Hashes the supplied model snapshot without reading tenant rows")
    @Query(value = "SELECT review_model_digest(CAST(:models AS jsonb))", nativeQuery = true)
    String modelDigest(@Param("models") String models);

    @Query("SELECT new de.tum.cit.aet.hephaestus.practices.review.ReviewVersionFacts("
            + "r.itemId, r.itemVersion, r.versionKind) FROM Review r"
            + " WHERE r.id = :reviewId AND r.workspaceId = :workspaceId")
    Optional<ReviewVersionFacts> findVersionFacts(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    @Query("SELECT new de.tum.cit.aet.hephaestus.practices.review.ReviewAudienceRow("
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
          AND r.kind = 'ITEM' AND r.origin <> 'TRIAL' AND r.completed_at IS NOT NULL
        ORDER BY r.ordered_at DESC, r.created_at DESC, r.id DESC LIMIT 1
        """, nativeQuery = true)
    Optional<String> findBaselineVersion(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("practiceId") long practiceId);

    Optional<Review> findByIdAndWorkspaceId(UUID id, long workspaceId);

    /**
     * The review's own item, and whether the review is team work by its audience or by a practice that scans items of a
     * kind that starts with {@code teamPrefix}. The database confines each assignment of a scan to an item of the kind
     * that its practice declares, and each assignment of an item review to the review's item, so this covers every
     * assignment without reading them. Empty when the workspace holds no such review.
     */
    @Query(value = """
            SELECT v.item_id AS itemId,
                v.audience = 'TEAM' OR (v.kind = 'SCAN' AND EXISTS (
                    SELECT 1 FROM review_practice p JOIN practice_version pv
                        ON pv.id = p.practice_version_id AND pv.workspace_id = p.workspace_id
                    WHERE p.review_id = v.id AND p.workspace_id = v.workspace_id
                        AND starts_with(pv.definition -> 'scan' ->> 'itemKind', :teamPrefix))) AS team
            FROM review v WHERE v.id = :reviewId AND v.workspace_id = :workspaceId
            """, nativeQuery = true)
    Optional<TeamWorkShape> teamWorkShape(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("teamPrefix") String teamPrefix);

    /** See {@link #teamWorkShape}. */
    interface TeamWorkShape {
        long getItemId();

        boolean getTeam();
    }

    List<Review> findByWorkspaceIdAndIdIn(long workspaceId, Collection<UUID> ids);

    Optional<Review> findByWorkspaceIdAndRequestKey(long workspaceId, UUID requestKey);

    /** A review that a request key started. */
    interface KeyedReview {
        UUID getRequestKey();

        UUID getId();
    }

    /** The reviews that {@code requestKeys} already started in the workspace: one statement for a whole schedule. */
    @Query("""
        SELECT r.requestKey AS requestKey, r.id AS id FROM Review r
         WHERE r.workspaceId = :workspaceId AND r.requestKey IN :requestKeys
        """)
    List<KeyedReview> findByRequestKeys(
            @Param("workspaceId") long workspaceId, @Param("requestKeys") Collection<UUID> requestKeys);

    /** The scheduled reviews of a setup since {@code since}: the reviews of one due time, which share its budget. */
    @Query("""
        SELECT r.id FROM Review r
         WHERE r.workspaceId = :workspaceId AND r.setupId = :setupId
           AND r.origin = de.tum.cit.aet.hephaestus.practices.spi.ReviewOrigin.SCHEDULE AND r.createdAt >= :since
        """)
    Set<UUID> findScheduledIdsSince(
            @Param("workspaceId") long workspaceId, @Param("setupId") UUID setupId, @Param("since") Instant since);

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
        SELECT new de.tum.cit.aet.hephaestus.practices.review.dto.ReviewSetupRefDTO(s.id, s.name)
          FROM ReviewSetup s
         WHERE s.workspaceId = :workspaceId AND s.id IN :setupIds
        """)
    List<ReviewSetupRefDTO> findSetupRefs(
            @Param("workspaceId") long workspaceId, @Param("setupIds") Collection<UUID> setupIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Review r WHERE r.id = :id AND r.workspaceId = :workspaceId")
    Optional<Review> lockByIdAndWorkspaceId(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /**
     * Filters on the stored status of a scan, as its row shows it. Newest first by {@link TeamAudience#REVIEW_LISTED_AT}
     * for a reader of {@code readableTeams}, then by id, which is random: a team scan that the reader may not read
     * sorts by its UTC day.
     */
    @Query(
            value = "SELECT q.* FROM review q WHERE " + SCANS_WHERE + " ORDER BY " + TeamAudience.REVIEW_LISTED_AT
                    + " DESC,q.id DESC",
            countQuery = "SELECT count(*) FROM review q WHERE " + SCANS_WHERE,
            nativeQuery = true)
    Page<Review> findScans(
            @Param("kind") String kind,
            @Param("workspaceId") long workspaceId,
            @Param("repositoryItemId") @Nullable Long repositoryItemId,
            @Param("status") @Nullable String status,
            @Param("readableTeams") String readableTeams,
            Pageable pageable);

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
          AND NOT (q.origin = 'TRIAL' AND q.requested_by_id IS DISTINCT FROM :reader) AND NOT\s""" + TeamAudience.REVIEW_HIDDEN, nativeQuery = true)
    Set<UUID> findReadableActiveIds(
            @Param("workspaceId") long workspaceId,
            @Param("readableTeams") String readableTeams,
            @Param("reader") long reader);

    String SCANS_WHERE = "q.workspace_id=:workspaceId AND q.kind=:kind"
            + " AND (CAST(:repositoryItemId AS bigint) IS NULL OR q.item_id=:repositoryItemId)"
            + " AND (CAST(:status AS varchar) IS NULL OR q.status=:status)";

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
