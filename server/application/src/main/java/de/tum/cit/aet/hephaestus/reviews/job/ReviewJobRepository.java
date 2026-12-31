package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ReviewJobRepository extends JpaRepository<ReviewJob, UUID> {

    interface FeedbackReaderOutcome {
        long getAccountId();

        String getPlace();

        String getOutcome();
    }

    @NativeQuery("""
        SELECT DISTINCT CAST(o.value->>'person' AS bigint) AS "accountId",
          o.value->>'place' AS place, o.value->>'outcome' AS outcome
        FROM review_job j CROSS JOIN LATERAL jsonb_each(
            CASE WHEN jsonb_typeof(j.capture->'feedbackOutcomes')='object' THEN j.capture->'feedbackOutcomes' END) o
        WHERE j.workspace_id=:workspaceId AND j.review_id=:reviewId
          AND (CAST(:accountId AS bigint) IS NULL OR CAST(o.value->>'person' AS bigint)=:accountId)
          AND o.value->>'outcome' IN ('WRITTEN','NOTHING_TO_SAY','FAILED','WITHHELD')
        """)
    List<FeedbackReaderOutcome> feedbackReaderOutcomes(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("accountId") @Nullable Long accountId);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ReviewJob j WHERE j.workspaceId = :workspaceId")
    int deleteAllByWorkspaceId(@Param("workspaceId") Long workspaceId);

    @Query("SELECT j FROM ReviewJob j  WHERE j.id = :id AND j.workspaceId = :workspaceId")
    Optional<ReviewJob> findByIdAndWorkspaceId(@Param("id") UUID id, @Param("workspaceId") Long workspaceId);

    /** Settlement reads the capture and the outcome, so only a settled job loses them. */
    @WorkspaceAgnostic("Cross-workspace retention batch; caller is @WorkspaceAgnostic retention service")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            value = "UPDATE review_job SET capture = NULL, output = NULL, outcome = NULL WHERE id IN ("
                    + "  SELECT id FROM review_job "
                    + "  WHERE status IN ('COMPLETED','FAILED','TIMED_OUT','CANCELLED') "
                    + "  AND completed_at < :cutoff "
                    + "  AND processing_status IN ('DONE','FAILED') "
                    + "  AND (capture IS NOT NULL OR output IS NOT NULL OR outcome IS NOT NULL) "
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
}
