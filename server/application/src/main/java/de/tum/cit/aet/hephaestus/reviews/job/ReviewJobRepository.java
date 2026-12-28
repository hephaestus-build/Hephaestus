package de.tum.cit.aet.hephaestus.reviews.job;

import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunOrder.EFFECTIVE_BAND;
import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunOrder.EVENT_FRESHNESS;
import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunOrder.REVIEW_SOURCE;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewAttemptHistory.RetainedJob;
import de.tum.cit.aet.hephaestus.reviews.review.PrivateReviews;
import de.tum.cit.aet.hephaestus.reviews.review.TeamAudience;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewFeedbackModels;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Repository
public interface ReviewJobRepository extends JpaRepository<ReviewJob, UUID>, ReviewFeedbackModels {
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.job.ReviewAttemptHistory$RetainedJob(
            j.id, j.runId, j.reviewId, j.status, j.processingStatus, j.startedAt, j.completedAt, j.input)
        FROM ReviewJob j WHERE j.workspaceId = :workspaceId AND j.runId IN :runIds
        """)
    List<RetainedJob> findRetainedJobs(long workspaceId, Collection<UUID> runIds);

    /** Only the producer that writes from the job's frozen model depends on that model for feedback. */
    @Override
    @NativeQuery("""
        SELECT j.review_id FROM review_job j WHERE j.workspace_id = :workspaceId AND j.review_id IN (:reviews)
         AND j.feedback_producer = 'LEGACY'
         AND j.config_snapshot -> 'programsOnly' = 'true'::jsonb
         AND j.config_snapshot -> 'feedback' IS NULL
        """)
    List<UUID> reviewsWithoutFeedbackModel(long workspaceId, Collection<UUID> reviews);

    /** The runs of the jobs that did not end before {@code endedSince}, team reviews aside. */
    @Query("""
        SELECT j.runId FROM ReviewJob j
        WHERE j.workspaceId = :workspaceId AND (j.completedAt IS NULL OR j.completedAt >= :endedSince)
          AND\s""" + TeamAudience.JPQL_JOB)
    List<UUID> findRunsNotEndedBefore(long workspaceId, Instant endedSince);

    Optional<ReviewJob> findByReviewIdAndWorkspaceIdAndStatusIn(
            UUID reviewId, long workspaceId, Collection<ReviewJobStatus> statuses);

    boolean existsByReviewIdAndWorkspaceIdAndCancellationReason(
            UUID reviewId, long workspaceId, ReviewJobCancellationReason cancellationReason);

    /**
     * The {@link RefusalOutcome} of the last job of the review that a boundary refused, because its work could no longer
     * go on (ADR 0134). Empty when no boundary refused one. A job that has not ended does not count.
     */
    @Query(value = """
        SELECT outcome FROM review_job WHERE review_id=:reviewId AND workspace_id=:workspaceId
          AND outcome IN ('AUTHORITY_CHANGED', 'PRACTICES_DISABLED', 'TEAM_AI_NOT_PERMITTED')
          AND completed_at IS NOT NULL
        ORDER BY completed_at DESC LIMIT 1
        """, nativeQuery = true)
    Optional<String> findAuthorityRefusal(@Param("reviewId") UUID reviewId, @Param("workspaceId") long workspaceId);

    @Query(
            "SELECT j.id FROM ReviewJob j WHERE j.reviewId=:reviewId AND j.workspaceId=:workspaceId AND j.status IN :statuses")
    Optional<UUID> findActiveId(
            @Param("reviewId") UUID reviewId,
            @Param("workspaceId") long workspaceId,
            @Param("statuses") Collection<ReviewJobStatus> statuses);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ReviewJob j WHERE j.workspaceId = :workspaceId")
    int deleteAllByWorkspaceId(@Param("workspaceId") Long workspaceId);

    @Query("SELECT j FROM ReviewJob j  WHERE j.id = :id AND j.workspaceId = :workspaceId")
    Optional<ReviewJob> findByIdAndWorkspaceId(@Param("id") UUID id, @Param("workspaceId") Long workspaceId);

    /**
     * Deletes the recorded files of the job's captured work, because its results are final or its source may no longer be
     * read. A later attempt captures again.
     */
    @Modifying
    @Query(
            value = "DELETE FROM review_attempt_input WHERE workspace_id = :workspaceId AND job_id = :id",
            nativeQuery = true)
    int deleteCapturedWork(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    /** Whether this job of the review still holds the admission that its seal recorded. */
    @Query("SELECT count(j) > 0 FROM ReviewJob j WHERE j.id = :id AND j.workspaceId = :workspaceId"
            + " AND j.reviewId = :reviewId AND j.admissionDigest = :digest")
    boolean holdsAdmission(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("digest") String digest);

    /** The attempt whose results this job of the review admitted, while it still holds the seal's admission. */
    @Query("SELECT j.admissionAttempt FROM ReviewJob j WHERE j.id = :id AND j.workspaceId = :workspaceId"
            + " AND j.reviewId = :reviewId AND j.admissionDigest = :digest AND j.admissionAttempt IS NOT NULL")
    Optional<Integer> admittedAttempt(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("digest") String digest);

    /** The jobs of the review that admitted results. */
    @Query(CALL + "WHERE j.reviewId = :reviewId AND j.workspaceId = :workspaceId"
            + " AND j.admissionAttempt IS NOT NULL AND j.admissionDigest IS NOT NULL")
    List<ReviewJobCall> findAdmitted(@Param("reviewId") UUID reviewId, @Param("workspaceId") long workspaceId);

    /** The capture manifest that each job retains, read without the rest of its capture, input and output. */
    @Query(value = """
        SELECT j.id,j.review_id AS "reviewId",CAST(j.capture->'manifest' AS text) AS manifest
        FROM review_job j WHERE j.workspace_id=:workspaceId AND j.id IN (:ids)
        """, nativeQuery = true)
    List<CaptureManifest> findCaptureManifests(
            @Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    interface CaptureManifest {
        UUID getId();

        UUID getReviewId();

        /** The manifest as JSON text, or {@code null} when the job retains no capture or no manifest. */
        @Nullable
        String getManifest();
    }

    /** The job that a run drives, in the run's workspace. */
    Optional<ReviewJob> findByRunIdAndWorkspaceId(UUID runId, long workspaceId);

    /**
     * For whom a run reviews: one row for each developer of its job's assignments, or one row without a developer. The
     * assignments of a private review ({@link PrivateReviews}) name nobody, so its one row holds the member who asked
     * for it. It has no row once an erasure removed that member.
     */
    interface ReviewedPerson {
        Instant getRequestedAt();

        ReviewAudience getAudience();

        /**
         * Null for a scan, and where the job's assignment names no developer. Never null for a private review: it is the
         * member who asked.
         */
        @Nullable
        Long getAccountId();

        /** Whether an attempt of the review started already. */
        boolean getStarted();

        /** Whether it is a private review. */
        boolean getPrivateReview();
    }

    @NativeQuery("""
        SELECT DISTINCT v.created_at AS "requestedAt", v.audience AS "audience",
            CASE WHEN
        """ + PrivateReviews.REVIEW_V + """
                 THEN v.requested_by_id
                 WHEN v.kind IN ('ITEM','TRIAL') THEN CAST(m.detail ->> 'developerId' AS bigint) END AS "accountId",
            (v.checks ->> 'startedAt') IS NOT NULL AS "started",
            COALESCE(""" + PrivateReviews.REVIEW_V + """
                , FALSE) AS "privateReview"
        FROM review_job j
        JOIN review v ON v.id = j.review_id AND v.workspace_id = j.workspace_id
        LEFT JOIN review_item m ON m.review_id = v.id AND m.workspace_id = v.workspace_id
            AND EXISTS (SELECT 1 FROM jsonb_array_elements(j.input -> 'assignments') a
                        WHERE CAST(a ->> 'practiceId' AS bigint) = m.practice_id
                          AND CAST(a ->> 'itemId' AS bigint) = m.item_id)
        WHERE j.run_id = :runId AND j.workspace_id = :workspaceId
            AND NOT (""" + PrivateReviews.REVIEW_V + """
                     AND v.requested_by_id IS NULL)
        """)
    List<ReviewedPerson> findReviewedPeople(@Param("runId") UUID runId, @Param("workspaceId") long workspaceId);

    /**
     * The fields of a review job that a sandbox request reads, without the capture. With a repository tree, the capture
     * lists the citable text of every captured file, megabytes that each request would otherwise parse and copy.
     */
    record ReviewJobCall(
            UUID id,
            long workspaceId,
            UUID reviewId,
            UUID runId,
            ReviewJobStatus status,
            int attempt,
            @Nullable Instant executionStartedAt,
            JsonNode configSnapshot,
            ReviewJobInput input,
            @Nullable Integer admissionAttempt,
            @Nullable String admissionDigest) {
        /** Whether the job admitted results, as {@code ResultAdmissionService.isAdmitted} decides for the entity. */
        public boolean admitted() {
            return admissionAttempt != null && admissionDigest != null;
        }

        /** {@link ReviewJob#isHeldBy(UUID, int)} for the fields of a request. */
        public boolean isHeldBy(UUID runId, int attempt) {
            return status == ReviewJobStatus.RUNNING && this.attempt == attempt && this.runId.equals(runId);
        }
    }

    String CALL = """
        SELECT new de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository$ReviewJobCall(
            j.id, j.workspaceId, j.reviewId, j.runId, j.status, j.attempt, j.executionStartedAt, j.configSnapshot, j.input,
            j.admissionAttempt, j.admissionDigest)
        FROM ReviewJob j
        """;

    @Query(CALL + "WHERE j.id = :id AND j.workspaceId = :workspaceId")
    Optional<ReviewJobCall> findCall(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    @Query(CALL + "WHERE j.runId = :runId AND j.workspaceId = :workspaceId")
    Optional<ReviewJobCall> findCallByRun(@Param("runId") UUID runId, @Param("workspaceId") long workspaceId);

    /** The composition claim that the run's job stored in its capture, read without the rest of the capture. */
    @NativeQuery("""
        SELECT j.id, (j.capture -> 'compositionClaim')::text
        FROM review_job j
        WHERE j.run_id = :runId AND j.workspace_id = :workspaceId
        """)
    Optional<CompositionClaim> findCompositionClaimByRun(
            @Param("runId") UUID runId, @Param("workspaceId") long workspaceId);

    record CompositionClaim(UUID id, @Nullable String claim) {}

    /** Whether the claim of the run numbered {@code epoch} composes, and was taken only to withhold what is open. */
    @NativeQuery("""
        SELECT EXISTS (
            SELECT 1 FROM review_job j
            WHERE j.run_id = :runId AND j.workspace_id = :workspaceId
              AND j.capture -> 'compositionClaim' ->> 'runId' = CAST(:runId AS text)
              AND j.capture -> 'compositionClaim' ->> 'epoch' = CAST(:epoch AS text)
              AND j.capture -> 'compositionClaim' -> 'snapshot' ->> 'withholdOnly' IS NOT NULL)
        """)
    boolean claimOnlyWithholds(
            @Param("runId") UUID runId, @Param("workspaceId") long workspaceId, @Param("epoch") int epoch);

    /** A job blocks a purge until it ends and settlement marks it DONE or FAILED. */
    @Query("SELECT CASE WHEN COUNT(j) > 0 THEN true ELSE false END FROM ReviewJob j "
            + "WHERE j.workspaceId = :workspaceId AND ("
            + "j.status IN ("
            + "de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus.QUEUED, "
            + "de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus.RUNNING) OR "
            + "j.processingStatus IN ("
            + "de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus.NONE, "
            + "de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus.PENDING))")
    boolean existsPurgeBlockingWork(@Param("workspaceId") Long workspaceId);

    /**
     * The practices of a job: each one is a session of the measurement with one model call in flight. A historical job
     * with no recorded assignments counts as one.
     */
    String PRACTICES = """
        CASE WHEN jsonb_typeof(j.input->'assignments')='array'
             THEN GREATEST(1, jsonb_array_length(j.input->'assignments')) ELSE 1 END""";

    /**
     * A running measurement and its pool limits. An idle pool has one row without a measurement.
     */
    interface PoolLoad {
        @Nullable
        UUID getJobId();

        int getPractices();

        @Nullable
        Integer getSessionLimit();

        @Nullable
        Instant getStartedAt();

        int getLearnedLimit();

        @Nullable
        Integer getMaxConcurrentCalls();
    }

    @WorkspaceAgnostic("A model pool is shared by the workspaces whose models it serves; the load names no workspace")
    @Query(
            value = """
        SELECT m.id AS "jobId", COALESCE(m.practices, 0) AS practices, m."sessionLimit",
               m.started_at AS "startedAt", p.learned_limit AS "learnedLimit",
               p.max_concurrent_calls AS "maxConcurrentCalls"
        FROM llm_call_pool p
        LEFT JOIN LATERAL (
          SELECT j.id, j.started_at,
        """ + PRACTICES + " AS practices, CAST(j.config_snapshot->>'" + ReviewPoolAdmission.SESSION_LIMIT
                    + """
        ' AS integer) AS "sessionLimit"
          FROM review_job j
          JOIN agent_run r ON r.id=j.run_id AND r.workspace_id=j.workspace_id
          WHERE j.call_pool_id=p.id AND j.status='RUNNING' AND r.kind='REVIEW' AND r.state='LEASED'
        ) m ON TRUE
        WHERE p.id=:poolId
        """,
            nativeQuery = true)
    List<PoolLoad> poolLoad(@Param("poolId") long poolId);

    /**
     * The model that a queued measurement froze at its submission: only the reference that names its model pool, read
     * from the job's snapshot. The rest of the snapshot stays in the database.
     */
    interface QueuedModel {
        UUID getJobId();

        UUID getRunId();

        @Nullable
        Integer getSchemaVersion();

        @Nullable
        String getConnectionScope();

        @Nullable
        Long getConnectionId();

        @Nullable
        Long getModelId();

        @Nullable
        Long getWorkspaceId();

        int getPractices();

        /** Whether the job's last capture found a practice that does not apply. No model decides such a practice. */
        boolean getInapplicable();
    }

    String QUEUED_COLUMNS = PRACTICES + " AS practices," + """
               COALESCE(jsonb_path_query_array(j.capture, '$.readiness.applicability.*.absent') @> 'true', false)
                   AS inapplicable,
               j.id AS "jobId",
               j.run_id AS "runId", (j.config_snapshot->>'schemaVersion')::int AS "schemaVersion",
               j.config_snapshot->'model'->>'connectionScope' AS "connectionScope",
               (j.config_snapshot->'model'->>'connectionId')::bigint AS "connectionId",
               (j.config_snapshot->'model'->>'modelId')::bigint AS "modelId",
               (j.config_snapshot->'model'->>'workspaceId')::bigint AS "workspaceId"
        """;

    String QUEUED_MODEL = "SELECT " + QUEUED_COLUMNS + " FROM review_job j\n";

    /** A queued measurement whose sandbox started, and how long it has reserved its pool's place. */
    interface StartingModel extends QueuedModel {
        /** Seconds on the database clock since its sandbox existed and its run was due, whichever came later. */
        long getReservedSeconds();
    }

    /**
     * The models of due measurements whose sandbox has started but has not claimed the run yet. Each still takes its
     * pool's place: the pool load counts it only once its claim leases the run. A run that a hold or a backoff put back
     * to a later time is not due, so its idle sandbox takes no place. A pool deferral returns the sandbox too.
     */
    @WorkspaceAgnostic(
            "A model pool is shared by the workspaces whose models it serves; the read returns model references only")
    @Query(value = "SELECT " + QUEUED_COLUMNS + """
             , GREATEST(0, CAST(EXTRACT(EPOCH FROM clock_timestamp() - GREATEST(s.created_at, r.available_at))
                                AS bigint)) AS "reservedSeconds"
          FROM review_job j
        JOIN agent_run r ON r.id=j.run_id AND r.workspace_id=j.workspace_id
        JOIN workspace w ON w.id=r.workspace_id AND w.status='ACTIVE'
        JOIN agent_sandbox s ON s.workspace_id=r.workspace_id AND s.subject_key=r.concurrency_key
        WHERE j.status='QUEUED' AND r.kind='REVIEW' AND r.state='QUEUED' AND r.available_at <= clock_timestamp()
          AND (r.hold_reason IS DISTINCT FROM 'MODEL_POOL' OR r.deferred_until IS NULL
               OR r.deferred_until <= clock_timestamp())
          AND (r.deadline IS NULL OR r.deadline > clock_timestamp()) AND s.state IN ('REQUESTED','READY')
        """, nativeQuery = true)
    List<StartingModel> findStartingModels();

    /**
     * The models of the workspace's due measurements that have no live sandbox: the reviews that the dispatch asks the
     * pools about. The same due rule as {@link #findStartingModels}; the caller checks that the workspace is active.
     */
    @Query(value = QUEUED_MODEL + """
        JOIN agent_run r ON r.id=j.run_id AND r.workspace_id=j.workspace_id
        WHERE j.workspace_id=:workspaceId AND j.status='QUEUED' AND r.kind='REVIEW' AND r.state='QUEUED'
          AND r.available_at <= clock_timestamp()
          AND (r.hold_reason IS DISTINCT FROM 'MODEL_POOL' OR r.deferred_until IS NULL
               OR r.deferred_until <= clock_timestamp())
          AND (r.deadline IS NULL OR r.deadline > clock_timestamp())
          AND NOT EXISTS (SELECT 1 FROM agent_sandbox s
                           WHERE s.workspace_id=r.workspace_id AND s.subject_key=r.concurrency_key
                             AND s.state IN ('REQUESTED','READY'))
        """, nativeQuery = true)
    List<QueuedModel> findDueModels(@Param("workspaceId") long workspaceId);

    /** The models of the queued jobs of these runs, read in one statement before the runs are claimed. */
    @WorkspaceAgnostic(
            "The dispatch reads a page of due runs of every workspace for their shared model pools; model references only")
    @Query(value = QUEUED_MODEL + """
        WHERE j.run_id IN (:runIds) AND j.status='QUEUED'
        """, nativeQuery = true)
    List<QueuedModel> findQueuedModels(@Param("runIds") Collection<UUID> runIds);

    /**
     * A ready first measurement that ranks ahead of this retry. Its tentative lease counts in neither workspace's
     * rank. The claim already holds the maintenance barrier. Do not lock candidates that may need the pool lock.
     */
    @WorkspaceAgnostic("The pool serves multiple active workspaces; the read returns whether earlier work exists")
    @Query(
            value = """
            WITH claimant AS MATERIALIZED (
                SELECT r.workspace_id, r.id, (""" + EFFECTIVE_BAND + """
                  ) AS band, (""" + REVIEW_SOURCE + """
                  ) AS source, (""" + EVENT_FRESHNESS + """
                  ) AS freshness, r.available_at, (SELECT count(*) FROM agent_run l WHERE l.workspace_id = r.workspace_id
                    AND l.state = 'LEASED' AND l.id <> r.id) AS leased
                  FROM agent_run r
                 WHERE r.id = :runId AND r.workspace_id = :workspaceId AND r.state = 'LEASED'
            )
            SELECT EXISTS (
                SELECT 1 FROM review_job j
                JOIN agent_run r ON r.id = j.run_id AND r.workspace_id = j.workspace_id
                LEFT JOIN (SELECT workspace_id, count(*) AS leased FROM agent_run WHERE state = 'LEASED'
                           AND id <> :runId GROUP BY workspace_id) busy ON busy.workspace_id = r.workspace_id
                CROSS JOIN LATERAL (
                    SELECT j.config_snapshot->'model' AS model,
                           j.config_snapshot->'model'->>'modelId' AS model_id,
                           j.config_snapshot->'model'->>'connectionId' AS connection_id
                ) frozen
                CROSS JOIN LATERAL (
                    SELECT CASE WHEN pg_input_is_valid(frozen.model_id, 'bigint')
                                THEN CAST(frozen.model_id AS bigint) END AS model_id,
                           CASE WHEN pg_input_is_valid(frozen.connection_id, 'bigint')
                                THEN CAST(frozen.connection_id AS bigint) END AS connection_id
                ) catalog
                WHERE j.status = 'QUEUED' AND j.admitted_at IS NULL
                  AND r.workspace_id IN (:activeWorkspaces)
                  AND r.kind = 'REVIEW' AND r.state = 'QUEUED' AND r.available_at <= clock_timestamp()
                  AND (r.deferred_until IS NULL OR r.deferred_until <= clock_timestamp())
                  AND (r.deadline IS NULL OR r.deadline > clock_timestamp())
                  AND (r.start_within_seconds IS NULL
                       OR r.available_at + make_interval(secs => r.start_within_seconds) > clock_timestamp())
                  AND NOT EXISTS (SELECT 1 FROM agent_run s
                      WHERE s.workspace_id = r.workspace_id AND s.concurrency_key = r.concurrency_key
                        AND (s.state = 'LEASED' OR (s.state = 'QUEUED' AND (s.created_at, s.id) < (r.created_at, r.id))))
                  AND (""" + EFFECTIVE_BAND + """
                       , COALESCE(busy.leased, 0),\s"""
                    + REVIEW_SOURCE + """
                       ,\s""" + EVENT_FRESHNESS + """
                       , r.available_at, r.id)
                      < (SELECT band, leased, source, freshness, available_at, id FROM claimant)
                  AND j.config_snapshot->'schemaVersion' = to_jsonb(CAST(:schema AS integer))
                  AND :poolId = CASE frozen.model->>'connectionScope'
                    WHEN 'INSTANCE' THEN (
                        SELECT m.call_pool_id FROM llm_model m
                         WHERE m.id = catalog.model_id AND m.connection_id = catalog.connection_id)
                    WHEN 'WORKSPACE' THEN (
                        SELECT m.call_pool_id FROM workspace_llm_model m
                         WHERE m.id = catalog.model_id AND m.connection_id = catalog.connection_id
                           AND m.workspace_id = j.workspace_id
                           AND frozen.model->'workspaceId' = to_jsonb(j.workspace_id))
                  END
            )
            """,
            nativeQuery = true)
    boolean hasEarlierFirstMeasurement(
            @Param("runId") UUID runId,
            @Param("workspaceId") long workspaceId,
            @Param("poolId") long poolId,
            @Param("schema") int schema,
            @Param("agingSeconds") long agingSeconds,
            @Param("activeWorkspaces") Collection<Long> activeWorkspaces);

    @WorkspaceAgnostic("Bounded server completion pass; each selected job is reloaded under its own workspace")
    @Query(value = """
        SELECT j.id,j.workspace_id AS "workspaceId",j.review_id AS "reviewId"
        FROM review_job j
        WHERE j.status NOT IN ('QUEUED','RUNNING') AND j.processing_status IN ('NONE','PENDING')
        ORDER BY j.completed_at,j.id LIMIT :limit OFFSET :skipped
        """, nativeQuery = true)
    List<CompletionCandidate> findTerminalForProcessing(@Param("limit") int limit, @Param("skipped") int skipped);

    interface CompletionCandidate {
        UUID getId();

        long getWorkspaceId();

        UUID getReviewId();
    }

    @Query(
            value = "SELECT EXISTS(SELECT 1 FROM review_job WHERE workspace_id=:ws AND review_id=:review AND status"
                    + " NOT IN ('QUEUED','RUNNING') AND processing_status IN ('NONE','PENDING'))",
            nativeQuery = true)
    boolean hasUnsettledInvocation(@Param("ws") long workspaceId, @Param("review") UUID reviewId);

    List<ReviewJob> findByStatus(ReviewJobStatus status);

    /**
     * Takes the attempt's scan call lease when no live lease holds it: one model call of a scan attempt at a time, on
     * any server replica ({@code ScanCallLeases}).
     *
     * @return the job, when this call took the lease
     */
    @Transactional
    @Query(value = """
            UPDATE review_job SET scan_call_lease = :lease, scan_call_until = now() + :ttlSeconds * interval '1 second'
             WHERE id = :id AND workspace_id = :workspaceId
               AND (scan_call_lease IS NULL OR scan_call_until < now())
            RETURNING id
            """, nativeQuery = true)
    Optional<UUID> takeScanCallLease(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("lease") UUID lease,
            @Param("ttlSeconds") long ttlSeconds);

    /** Releases the lease, unless another call took it after it expired. */
    @Transactional
    @Query(value = """
            UPDATE review_job SET scan_call_lease = NULL, scan_call_until = NULL
             WHERE id = :id AND workspace_id = :workspaceId AND scan_call_lease = :lease
            RETURNING id
            """, nativeQuery = true)
    Optional<UUID> releaseScanCallLease(
            @Param("id") UUID id, @Param("workspaceId") long workspaceId, @Param("lease") UUID lease);

    /** Extends the leases that one replica's calls hold, by their jobs and their random lease ids. */
    @WorkspaceAgnostic("Renews only leases that this replica took; each random lease id names one job")
    @Transactional
    @Query(value = """
            UPDATE review_job SET scan_call_until = now() + :ttlSeconds * interval '1 second'
             WHERE id IN (:ids) AND scan_call_lease IN (:leases)
            RETURNING id
            """, nativeQuery = true)
    List<UUID> renewScanCallLeases(
            @Param("ids") Collection<UUID> ids,
            @Param("leases") Collection<UUID> leases,
            @Param("ttlSeconds") long ttlSeconds);

    /** The parent before the job, as the review service locks it before it changes the review; no parent state changes here. */
    @WorkspaceAgnostic("Run-based claim; parent join includes its workspace")
    @Query(value = """
            SELECT r.id FROM review r JOIN review_job j ON j.review_id=r.id AND j.workspace_id=r.workspace_id
            WHERE j.run_id=:runId AND j.status='QUEUED' FOR UPDATE OF r SKIP LOCKED
            """, nativeQuery = true)
    Optional<UUID> lockParentForQueuedClaim(@Param("runId") UUID runId);

    /**
     * Locks the queued job of a run that this claim leased and records the claim's attempt on it: the only writer of
     * {@code attempt}. Skipped when a lifecycle write holds the job. No later step of the job changes the number, also
     * when this claim gives the job back.
     */
    @Query(
            value = "UPDATE review_job SET attempt = :attempt WHERE workspace_id = :workspaceId AND id ="
                    + " (SELECT j.id FROM review_job j WHERE j.run_id = :runId AND j.workspace_id = :workspaceId"
                    + " AND j.status = 'QUEUED' FOR UPDATE OF j SKIP LOCKED) RETURNING id",
            nativeQuery = true)
    Optional<UUID> lockForClaim(
            @Param("runId") UUID runId, @Param("workspaceId") long workspaceId, @Param("attempt") int attempt);

    /**
     * The queued job of a run that this claim leased, locked and with the claim's attempt; empty when a lifecycle write
     * holds it. The caller has not loaded the job before in its transaction: it would read the earlier number.
     */
    default Optional<ReviewJob> lockQueuedByRun(AgentRunFence fence) {
        return lockForClaim(fence.runId(), fence.workspaceId(), ReviewRunKind.attempt(fence.epoch()))
                .flatMap(this::findById);
    }

    /** The job that a run drives, unlocked: a fenced write then takes the job's locks in their order. */
    @Query("SELECT j.id FROM ReviewJob j WHERE j.runId = :runId AND j.workspaceId = :workspaceId")
    Optional<UUID> findIdByRun(@Param("runId") UUID runId, @Param("workspaceId") long workspaceId);

    /** The review locked before finding a completed job whose composition can resume. */
    @Query(value = """
            SELECT r.id FROM review r WHERE r.workspace_id=:workspaceId AND r.id=:reviewId FOR UPDATE
            """, nativeQuery = true)
    Optional<UUID> lockParentByReview(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /**
     * The parent of a run's job, locked before the job, as every writer of the review and its job takes them. A new row
     * below the review does not wait for it: the row of a model call comes after the lock of its run, which the caller
     * takes later. The writers of results, feedback and jobs lock the review too, so they still wait.
     */
    @WorkspaceAgnostic("Run-based lock; the run carries its workspace")
    @Query(value = """
            SELECT r.id FROM review r JOIN review_job j ON j.review_id=r.id AND j.workspace_id=r.workspace_id
            WHERE j.run_id=:runId AND j.workspace_id=:workspaceId FOR NO KEY UPDATE OF r
            """, nativeQuery = true)
    Optional<UUID> lockParentByRun(@Param("runId") UUID runId, @Param("workspaceId") long workspaceId);

    /**
     * The parent of a run's job, shared until the caller's transaction ends; empty while another transaction changes it.
     * Calls of one review share it, and a writer of the review waits for them.
     */
    @Query(value = """
            SELECT r.id FROM review r JOIN review_job j ON j.review_id=r.id AND j.workspace_id=r.workspace_id
            WHERE j.run_id=:runId AND j.workspace_id=:workspaceId FOR SHARE OF r SKIP LOCKED
            """, nativeQuery = true)
    Optional<UUID> shareParentByRunOrSkip(@Param("runId") UUID runId, @Param("workspaceId") long workspaceId);

    /** As {@link #shareParentByRunOrSkip}, for the job. The caller shares the parent first. */
    @Query(value = """
            SELECT j.id FROM review_job j
            WHERE j.run_id=:runId AND j.workspace_id=:workspaceId FOR SHARE OF j SKIP LOCKED
            """, nativeQuery = true)
    Optional<UUID> shareByRunOrSkip(@Param("runId") UUID runId, @Param("workspaceId") long workspaceId);

    /** As {@link #lockParentByRun}, for the job. */
    @WorkspaceAgnostic("ID-based lock; the caller holds the job's run")
    @Query(value = """
            SELECT r.id FROM review r JOIN review_job j ON j.review_id=r.id AND j.workspace_id=r.workspace_id
            WHERE j.id=:jobId FOR NO KEY UPDATE OF r
            """, nativeQuery = true)
    Optional<UUID> lockParentOfJob(@Param("jobId") UUID jobId);

    /** The job of a run, locked: the run's reaper takes it before it takes the run back. */
    @WorkspaceAgnostic("Run-based lock; the run carries its workspace")
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT j FROM ReviewJob j WHERE j.runId = :runId AND j.workspaceId = :workspaceId")
    Optional<ReviewJob> lockByRun(@Param("runId") UUID runId, @Param("workspaceId") long workspaceId);

    /** Holds the row through the status transition so a concurrent execution-start CAS cannot win afterward. */
    @WorkspaceAgnostic("ID-based locked recovery read; caller performs a fenced status transition")
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT j FROM ReviewJob j WHERE j.id = :id")
    Optional<ReviewJob> lockById(@Param("id") UUID id);

    /** @return rows updated (0 or 1); 0 means a concurrent transition won. */
    @WorkspaceAgnostic("ID-based status transition; job ID from workspace-scoped context")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ReviewJob j SET j.status = :newStatus, j.completedAt = :now, j.errorMessage = :error "
            + "WHERE j.id = :id AND j.status IN :fromStatuses")
    int transitionStatus(
            @Param("id") UUID id,
            @Param("newStatus") ReviewJobStatus newStatus,
            @Param("now") Instant now,
            @Param("error") @Nullable String error,
            @Param("fromStatuses") Collection<ReviewJobStatus> fromStatuses);

    /**
     * Ends the RUNNING attempt like {@link #transitionStatus}, fenced on its run and attempt: a late terminal write of an
     * attempt whose run was requeued cannot end the attempt that runs now, on any worker.
     *
     * @return rows updated (0 or 1)
     */
    @WorkspaceAgnostic("ID-based fenced transition; job ID + owner from worker-local execution context")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ReviewJob j SET j.status = :newStatus, j.completedAt = :now, j.errorMessage = :error "
            + "WHERE j.id = :id AND j.status = 'RUNNING' AND j.runId = :runId AND j.attempt = :attempt")
    int transitionStatusOwnedBy(
            @Param("id") UUID id,
            @Param("newStatus") ReviewJobStatus newStatus,
            @Param("now") Instant now,
            @Param("error") @Nullable String error,
            @Param("runId") UUID runId,
            @Param("attempt") int attempt);

    /**
     * Unfenced by the run: a requester's cancel ends whichever attempt runs, and its run with it.
     *
     * @return rows updated (0 or 1)
     */
    @WorkspaceAgnostic("ID-based cancel; job ID from worker-local drain or user-scoped admin call")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ReviewJob j SET j.status = de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus.CANCELLED, "
            + "j.completedAt = :now, j.errorMessage = :error, j.cancellationReason = :reason "
            + "WHERE j.id = :id AND j.status IN :fromStatuses")
    int transitionToCancelled(
            @Param("id") UUID id,
            @Param("now") Instant now,
            @Param("error") @Nullable String error,
            @Param("reason") ReviewJobCancellationReason reason,
            @Param("fromStatuses") Collection<ReviewJobStatus> fromStatuses);

    @WorkspaceAgnostic("ID-based execution-start fence; job ID + owner from worker-local execution context")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ReviewJob j SET j.executionStartedAt = :now "
            + "WHERE j.id = :id AND j.status = 'RUNNING' AND j.executionStartedAt IS NULL "
            + "AND j.runId = :runId AND j.attempt = :attempt")
    int markExecutionStarted(
            @Param("id") UUID id, @Param("runId") UUID runId, @Param("attempt") int attempt, @Param("now") Instant now);

    /**
     * Records only this run's descriptor; unrelated capture fields remain unchanged. The caller then asks for the
     * claim's live lease in the same transaction.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            value = "UPDATE review_job j SET capture=jsonb_set(COALESCE(j.capture,'{}'::jsonb),"
                    + "'{compositionClaim}',CAST(:snapshot AS jsonb))"
                    + " WHERE j.id=:id AND j.workspace_id=:workspaceId AND j.run_id=:runId AND j.status='RUNNING'"
                    + " AND j.attempt=:attempt",
            nativeQuery = true)
    int saveCompositionClaim(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("runId") UUID runId,
            @Param("attempt") int attempt,
            @Param("snapshot") String snapshot);

    /** Ends the RUNNING attempt refused. {@code details} replaces the job's output; null when the outcome says all. */
    @WorkspaceAgnostic("ID-based refusal transition; job ID + owner from worker-local execution context")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ReviewJob j SET j.status = 'FAILED', j.completedAt = :now, j.outcome = :outcome, "
            + "j.output = :details, j.measuredStatus = NULL, j.measuredError = NULL "
            + "WHERE j.id = :id AND j.runId = :runId AND j.attempt = :attempt AND j.status = 'RUNNING'")
    int transitionToRefused(
            @Param("id") UUID id,
            @Param("runId") UUID runId,
            @Param("attempt") int attempt,
            @Param("now") Instant now,
            @Param("outcome") RefusalOutcome outcome,
            @Param("details") @Nullable JsonNode details);

    /**
     * Ends the job of a run that a boundary refused because it may no longer go on (ADR 0134). Its outcome tells
     * settlement why; admitted results stay. Fenced on the run, which the caller ends in the same transaction.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ReviewJob j SET j.status = 'FAILED', j.completedAt = :now, j.errorMessage = :error, "
            + "j.outcome = :outcome, "
            + "j.output = NULL, j.measuredStatus = NULL, j.measuredError = NULL "
            + "WHERE j.id = :id AND j.workspaceId = :workspaceId AND j.runId = :runId "
            + "AND j.status IN ('RUNNING', 'QUEUED')")
    int failForAuthority(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("runId") UUID runId,
            @Param("now") Instant now,
            @Param("error") String error,
            @Param("outcome") RefusalOutcome outcome);

    /**
     * Ends an admitted attempt whose decisions nothing confirmed. The outcome tells settlement why; results stay.
     *
     * @param status the status that the caller read under the job's lock. A holder ends its running job; only the
     *     reaper, which no attempt holds the job against, ends a waiting one.
     */
    @WorkspaceAgnostic("ID-based fenced terminal write; caller locks the run and its job")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ReviewJob j SET j.status = 'FAILED', j.completedAt = :now, j.outcome = :outcome, "
            + "j.output = NULL, j.measuredStatus = NULL, j.measuredError = NULL "
            + "WHERE j.id = :id AND j.runId = :runId AND j.attempt = :attempt "
            + "AND j.admissionDigest IS NOT NULL AND j.status = :status")
    int failCompositionUnconfirmed(
            @Param("id") UUID id,
            @Param("runId") UUID runId,
            @Param("attempt") int attempt,
            @Param("status") ReviewJobStatus status,
            @Param("now") Instant now,
            @Param("outcome") RefusalOutcome outcome);

    /** The current database time, including time spent waiting for a row lock in this transaction. */
    @WorkspaceAgnostic("Reads the database clock for attempt leases")
    @Query(value = "SELECT clock_timestamp()", nativeQuery = true)
    Instant databaseClock();

    /** The database clock, which every lease compares with: the transaction's start, or this statement's without one. */
    @WorkspaceAgnostic("Reads the database clock")
    @Query(value = "SELECT now()", nativeQuery = true)
    Instant databaseNow();

    /**
     * The ended composition that delivery proof can resume, while its original, unerased capsule is retained: the
     * completed job, locked, with the run it ended on. The caller asks the run whether a retry is left.
     */
    interface Resumable {
        UUID getId();

        UUID getRunId();
    }

    @Query(value = """
        SELECT j.id, j.run_id AS "runId" FROM review_job j
        WHERE j.workspace_id=:workspaceId AND j.review_id=:reviewId AND j.status='COMPLETED' AND j.admission_digest IS NOT NULL
          AND COALESCE(j.feedback_producer,'LEGACY')='LEGACY'
          AND EXISTS(SELECT 1 FROM review_composition_basis b WHERE b.workspace_id=j.workspace_id AND b.job_id=j.id
            AND b.expires_at>clock_timestamp())
          AND EXISTS(SELECT 1 FROM feedback f WHERE f.workspace_id=j.workspace_id AND f.review_id=j.review_id
            AND f.destination='ON_WORK' AND jsonb_exists(f.composition,'readback') AND NOT jsonb_exists(f.composition,'stop')
            AND NOT EXISTS(SELECT 1 FROM feedback newer WHERE newer.workspace_id=f.workspace_id AND newer.replaces_id=f.id))
        FOR UPDATE OF j
        """, nativeQuery = true)
    Optional<Resumable> lockResumableComposition(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /** Queues the resumed composition on the run that continues the ended one. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
        UPDATE review_job SET status='QUEUED', run_id=:runId, started_at=NULL, completed_at=NULL,
          execution_started_at=NULL
        WHERE id=:id AND workspace_id=:workspaceId AND status='COMPLETED'
        """, nativeQuery = true)
    int queueOnRun(@Param("id") UUID id, @Param("workspaceId") long workspaceId, @Param("runId") UUID runId);

    /**
     * Hands the running attempt back to the queue, keeping what it admitted and staged; its run is requeued in the same
     * transaction. The next attempt gets its own number when its claim takes the next epoch.
     *
     * @return rows updated (0 or 1)
     */
    @WorkspaceAgnostic("ID-based fenced requeue; the caller holds the attempt's run")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ReviewJob j SET j.status = 'QUEUED', j.startedAt = null, j.executionStartedAt = null"
            + " WHERE j.id = :id AND j.status = 'RUNNING' AND j.runId = :runId AND j.attempt = :attempt")
    int requeueRunning(@Param("id") UUID id, @Param("runId") UUID runId, @Param("attempt") int attempt);

    /**
     * Hands the running attempt's admitted job on to the run that composes it: the job waits on that run, keeping what
     * it admitted and staged. The caller ended the attempt's run and queued the next in the same transaction.
     *
     * @return rows updated (0 or 1)
     */
    @WorkspaceAgnostic("ID-based fenced hand-on; the caller holds the attempt's run")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ReviewJob j SET j.status = 'QUEUED', j.runId = :nextRunId, j.startedAt = null,"
            + " j.executionStartedAt = null"
            + " WHERE j.id = :id AND j.status = 'RUNNING' AND j.runId = :runId AND j.attempt = :attempt")
    int queueOnNextRun(
            @Param("id") UUID id,
            @Param("runId") UUID runId,
            @Param("attempt") int attempt,
            @Param("nextRunId") UUID nextRunId);

    /**
     * Hands the running attempt's admitted job on to the run that composes it, keeping the ended measuring run as the
     * job's history. A job hands off once: a second hand-off finds the column set and updates nothing.
     *
     * @return rows updated (0 or 1)
     */
    @WorkspaceAgnostic("ID-based fenced hand-off; the caller holds the attempt's run")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            value = "UPDATE review_job SET status = 'QUEUED', run_id = :nextRunId, handed_off_run_id = :runId,"
                    + " started_at = NULL, execution_started_at = NULL"
                    + " WHERE id = :id AND status = 'RUNNING' AND run_id = :runId AND handed_off_run_id IS NULL"
                    + " AND attempt = :attempt",
            nativeQuery = true)
    int handOffToRun(
            @Param("id") UUID id,
            @Param("runId") UUID runId,
            @Param("attempt") int attempt,
            @Param("nextRunId") UUID nextRunId);

    /** The caller bound the workspace: the steps show no row without it. */
    @Query("SELECT DISTINCT j.reviewId FROM ReviewJob j"
            + " WHERE j.workspaceId = :workspaceId AND j.reviewId IN :reviewIds AND (j.output IS NOT NULL"
            + " OR j.outcome IS NOT NULL OR j.measuredStatus IS NOT NULL"
            + " OR function('jsonb_exists',j.capture,'unreadIssues') = true"
            + " OR EXISTS (SELECT 1 FROM ReviewCompositionBasis b"
            + " WHERE b.workspaceId = j.workspaceId AND b.jobId = j.id)"
            + " OR EXISTS (SELECT 1 FROM ReviewStep s"
            + " WHERE s.workspaceId = j.workspaceId AND s.jobId = j.id AND s.content IS NOT NULL))")
    List<UUID> findReviewsHoldingOutput(
            @Param("workspaceId") long workspaceId, @Param("reviewIds") Collection<UUID> reviewIds);

    /**
     * Clears the output that can quote work that is gone, with the outcome and the measurement's end beside it. The
     * capture receipt stays for admission replay. It leaves the persistence context alone, because an erasure still
     * writes entities of its own.
     */
    @Modifying(flushAutomatically = true)
    @Query(
            value = "UPDATE review_job SET capture = capture - 'unreadIssues',"
                    + " output = NULL, outcome = NULL, measured_status = NULL, measured_error = NULL"
                    + " WHERE workspace_id = :workspaceId"
                    + " AND review_id = ANY(CAST(:reviewIds AS uuid[]))"
                    + " AND (output IS NOT NULL OR outcome IS NOT NULL OR measured_status IS NOT NULL"
                    + " OR capture->'unreadIssues' IS NOT NULL)"
                    + " AND processing_status IN ('DONE','FAILED')",
            nativeQuery = true)
    int clearSettledOutputs(@Param("workspaceId") long workspaceId, @Param("reviewIds") UUID[] reviewIds);

    /**
     * Deletes the contents of the steps of these reviews, and leaves the steps. A job that can still go on keeps them.
     *
     * @return the steps cleared
     */
    @Query(value = """
        SELECT public.clear_review_steps(:workspaceId, ARRAY(SELECT j.id FROM review_job j
          WHERE j.workspace_id=:workspaceId AND j.review_id=ANY(CAST(:reviewIds AS uuid[]))
            AND (j.admission_digest IS NOT NULL OR j.status NOT IN ('QUEUED','RUNNING'))), CAST(NULL AS uuid))
        """, nativeQuery = true)
    long clearSteps(@Param("workspaceId") long workspaceId, @Param("reviewIds") UUID[] reviewIds);

    /**
     * Deletes the contents of the steps of this job, also while it can still go on, unless its results are final. A later
     * attempt needs none of them: with the recorded files gone, it captures the work again, and a cancelled job has no
     * later attempt.
     *
     * @return the steps cleared
     */
    @Query(value = """
        SELECT public.clear_review_steps(:workspaceId, ARRAY(SELECT j.id FROM review_job j
          WHERE j.workspace_id=:workspaceId AND j.id=:id AND j.admission_digest IS NULL), CAST(NULL AS uuid))
        """, nativeQuery = true)
    long clearStepsWithoutResult(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    /**
     * Deletes the contents of the steps of jobs that ended before {@code cutoff}, of ended jobs whose copy of the work
     * has no complete receipt, and of steps of open jobs that began before {@code cutoff} on a copy that expired.
     *
     * @return the steps cleared
     */
    @WorkspaceAgnostic("Cross-workspace retention batch; caller is @WorkspaceAgnostic retention service")
    @Query(value = "SELECT public.expire_review_steps(:cutoff, :batchSize)", nativeQuery = true)
    long expireSteps(@Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);

    @Query("SELECT COUNT(r) > 0 FROM Review r"
            + " WHERE r.workspaceId = :workspaceId AND r.id = :reviewId AND r.cancelRequested = true")
    boolean isReviewCancelled(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /** Settlement reads the capture, the outcome and the measurement's end, so only a settled job loses them. */
    @WorkspaceAgnostic("Cross-workspace retention batch; caller is @WorkspaceAgnostic retention service")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            value = "UPDATE review_job SET capture = NULL, output = NULL, outcome = NULL, measured_status = NULL,"
                    + " measured_error = NULL WHERE id IN ("
                    + "  SELECT id FROM review_job "
                    + "  WHERE status IN ('COMPLETED','FAILED','TIMED_OUT','CANCELLED') "
                    + "  AND completed_at < :cutoff "
                    + "  AND processing_status IN ('DONE','FAILED') "
                    + "  AND (capture IS NOT NULL OR output IS NOT NULL OR outcome IS NOT NULL"
                    + "    OR measured_status IS NOT NULL) "
                    + "  LIMIT :batchSize"
                    + ")",
            nativeQuery = true)
    int stripTerminalPayloads(@Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);

    @WorkspaceAgnostic("Cross-workspace retention batch; caller is @WorkspaceAgnostic retention service")
    // A list result runs as a query, which neither flushes nor clears; Hibernate flushes before a native statement.
    @Query(
            value = "DELETE FROM review_job WHERE id IN (" + "  SELECT j.id FROM review_job j "
                    + "  WHERE j.status IN ('COMPLETED','FAILED','TIMED_OUT','CANCELLED') "
                    + "  AND j.completed_at < :cutoff "
                    + "  AND j.processing_status IN ('DONE','FAILED') "
                    + "  LIMIT :batchSize"
                    + ") RETURNING run_id AS \"runId\", handed_off_run_id AS \"handedOffRunId\"",
            nativeQuery = true)
    List<DeletedJob> deleteUnreferencedTerminalRowsOlderThan(
            @Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);

    /** A deleted job's runs, which retention deletes in the same transaction. */
    interface DeletedJob {
        UUID getRunId();

        @Nullable
        UUID getHandedOffRunId();

        default List<UUID> runs() {
            UUID handedOff = getHandedOffRunId();
            return handedOff == null ? List.of(getRunId()) : List.of(getRunId(), handedOff);
        }
    }

    String NOT_ADMITTED = "j.admissionDigest IS NULL";

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT j FROM ReviewJob j WHERE j.id = :id AND j.workspaceId = :workspaceId")
    Optional<ReviewJob> findByIdAndWorkspaceIdForUpdate(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE ReviewJob j SET j.capture = :capture WHERE j.id = :id AND j.workspaceId = :workspaceId"
            + " AND j.runId = :runId AND j.attempt = :attempt AND j.status = 'RUNNING'")
    int updateCapture(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("runId") UUID runId,
            @Param("attempt") int attempt,
            @Param("capture") JsonNode capture);

    /**
     * Whether the attempt that holds the job published its preparation; empty for an attempt that does not hold it. Reads
     * the row, not a cached entity. The caller then asks for the claim's live lease.
     */
    @Query(value = """
            SELECT CASE WHEN capture->>'runId'=CAST(:runId AS text)
                AND capture->>'attempt'=CAST(:attempt AS text)
                AND jsonb_typeof(capture->'program')='object' AND capture->>'programDigest' IS NOT NULL
                AND (execution_started_at IS NOT NULL OR capture->'program'->>'image' IS NULL)
                THEN true ELSE false END
            FROM review_job
            WHERE id=:id AND workspace_id=:workspaceId AND run_id=:runId AND attempt=:attempt AND status='RUNNING'
            """, nativeQuery = true)
    Optional<Boolean> hasPublishedPreparation(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("runId") UUID runId,
            @Param("attempt") int attempt);

    @Modifying(flushAutomatically = true)
    @Query(
            value = "UPDATE review_job SET capture = jsonb_set(COALESCE(capture, '{}'::jsonb), '{preparationFailure}',"
                    + " CAST(:diagnosis AS jsonb)) WHERE id = :id AND workspace_id = :workspaceId AND status ="
                    + " 'FAILED' AND run_id = :runId AND attempt = :attempt",
            nativeQuery = true)
    int recordPreparationFailure(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("attempt") int attempt,
            @Param("runId") UUID runId,
            @Param("diagnosis") String diagnosis);

    /**
     * Keeps a diagnosis on a running attempt's capture, under {@code key}: a review program's crash in its sandbox
     * ({@link RunnerEnd#PROGRAM_FAILURE_KEY}), which the error of a job whose retries run out names, or the server's own
     * error while it answered the attempt's results ({@link AttemptServerErrors#SERVER_ERROR_KEY}), which the attempt's
     * terminal error names.
     */
    @Modifying(flushAutomatically = true)
    @Query(
            value =
                    "UPDATE review_job SET capture = jsonb_set(COALESCE(capture, '{}'::jsonb), ARRAY[CAST(:key AS text)],"
                            + " CAST(:diagnosis AS jsonb)) WHERE id = :id AND workspace_id = :workspaceId AND status ="
                            + " 'RUNNING' AND run_id = :runId AND attempt = :attempt",
            nativeQuery = true)
    int recordDiagnosis(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("attempt") int attempt,
            @Param("runId") UUID runId,
            @Param("key") String key,
            @Param("diagnosis") String diagnosis);

    /**
     * Appends {@code correction}, a JSON array of one entry, to the list of corrections in a running attempt's capture.
     * Unrelated capture fields remain unchanged.
     */
    @Modifying(flushAutomatically = true)
    @Query(
            value = "UPDATE review_job SET capture = jsonb_set(COALESCE(capture, '{}'::jsonb), '{corrections}',"
                    + " COALESCE(capture -> 'corrections', '[]'::jsonb) || CAST(:correction AS jsonb))"
                    + " WHERE id = :id AND workspace_id = :workspaceId AND status = 'RUNNING' AND run_id = :runId"
                    + " AND attempt = :attempt",
            nativeQuery = true)
    int recordCorrection(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("attempt") int attempt,
            @Param("runId") UUID runId,
            @Param("correction") String correction);

    /**
     * Drops the list of captured files from an admitted capture that no attempt reads any more. A running job keeps it.
     * Its own transaction: a caller may run outside one.
     */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query(
            value = "UPDATE review_job SET capture = capture #- '{manifest,files}' #- '{manifest,citableTexts}' WHERE"
                    + " id = :jobId AND workspace_id = :workspaceId AND run_id = :runId"
                    + " AND attempt = :attempt AND status <> 'RUNNING' AND admission_digest IS NOT NULL",
            nativeQuery = true)
    int expireCaptureInventory(
            @Param("jobId") UUID jobId,
            @Param("workspaceId") long workspaceId,
            @Param("attempt") int attempt,
            @Param("runId") UUID runId);
}
