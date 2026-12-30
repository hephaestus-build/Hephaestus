package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface PracticesPrivacyRepository extends Repository<Result, UUID> {
    /** The function deletes only the captures of this workspace. */
    @Query(
            value = "SELECT public.erase_calibration_sources(:workspaceId,:kinds,CAST(:items AS bigint[]))",
            nativeQuery = true)
    long eraseCases(long workspaceId, String kinds, Long @Nullable [] items);

    @Query(value = "SELECT public.erase_calibration_sources(:workspaceId,NULL,NULL)", nativeQuery = true)
    long eraseWorkspaceCases(long workspaceId);

    /**
     * Locks every review of the work, in the id order of every result deletion: a review of an item, one that lists an
     * item, and one that a result about the person belongs to.
     */
    @Query(value = """
        SELECT v.id AS "id", v.status AS "status" FROM review v WHERE v.workspace_id=:ws AND v.id IN (
            SELECT q.id FROM review q
            WHERE (CAST(:person AS bigint) IS NULL AND CAST(:copied AS jsonb) IS NULL) AND q.workspace_id=:ws AND q.item_kind LIKE :kinds
              AND (:everySource OR q.item_id=ANY(CAST(:itemIds AS bigint[])))
             UNION SELECT m.review_id FROM review_item m
            WHERE ((CAST(:person AS bigint) IS NULL AND CAST(:copied AS jsonb) IS NULL)
                OR EXISTS(SELECT 1 FROM public.review_people(m.workspace_id,m.review_id) a WHERE a.account_id=CAST(:person AS bigint)))
              AND m.workspace_id=:ws AND m.item_kind LIKE :kinds
              AND (:everySource OR m.item_id=ANY(CAST(:itemIds AS bigint[])))
             UNION SELECT r.review_id FROM result r
            WHERE ((CAST(:person AS bigint) IS NULL AND CAST(:copied AS jsonb) IS NULL) OR r.person_account_id=CAST(:person AS bigint)) AND r.workspace_id=:ws AND r.item_kind LIKE :kinds
              AND (:everySource OR r.item_id=ANY(CAST(:itemIds AS bigint[])))
             UNION SELECT q.id FROM review q
              JOIN review_item_copied_identity copy ON copy.workspace_id=q.workspace_id AND copy.review_id=q.id
              JOIN jsonb_to_record(CAST(:copied AS jsonb)) AS person("providerType" text, "providerOrigin" text, subject text, "teamId" text)
                ON copy.provider_type=person."providerType" AND copy.provider_origin=person."providerOrigin"
                AND copy.subject=person.subject AND copy.team_id=person."teamId"
            WHERE q.workspace_id=:ws AND q.origin='TRIAL' AND q.item_kind LIKE :kinds
              AND (:everySource OR q.item_id=ANY(CAST(:itemIds AS bigint[])))
            ) ORDER BY v.id FOR UPDATE
        """, nativeQuery = true)
    List<LockedReview> lockReviews(
            long ws, String kinds, boolean everySource, Long[] itemIds, @Nullable Long person, @Nullable String copied);

    @Query(value = """
        SELECT id FROM review WHERE workspace_id=:ws AND saved_case_id IS NOT NULL AND item_kind LIKE :kinds
          AND (:everySource OR item_id=ANY(CAST(:itemIds AS bigint[]))) ORDER BY id FOR UPDATE
        """, nativeQuery = true)
    List<UUID> lockSavedTrials(long ws, String kinds, boolean everySource, Long[] itemIds);

    interface LockedReview {
        UUID getId();

        String getStatus();
    }

    /** The reviews among {@code reviews} with a job that is active or not settled, in id order. */
    @Query(value = """
        SELECT DISTINCT j.review_id FROM review_job j
         WHERE j.workspace_id=:ws AND j.review_id=ANY(CAST(:reviews AS uuid[]))
           AND (j.status IN ('QUEUED','RUNNING') OR j.processing_status IN ('NONE','PENDING'))
         ORDER BY j.review_id
        """, nativeQuery = true)
    List<UUID> reviewsWithOpenJob(long ws, UUID[] reviews);

    /** Every review of the workspace with a job that is active or not settled, in id order. */
    @Query(value = """
        SELECT DISTINCT j.review_id FROM review_job j
         WHERE j.workspace_id=:ws
           AND (j.status IN ('QUEUED','RUNNING') OR j.processing_status IN ('NONE','PENDING'))
         ORDER BY j.review_id
        """, nativeQuery = true)
    List<UUID> reviewsWithOpenJob(long ws);

    @Query(
            value = "SELECT r.id FROM result r WHERE r.workspace_id=:ws AND r.item_kind LIKE :kinds"
                    + " AND (:everySource OR r.item_id=ANY(CAST(:itemIds AS bigint[])))"
                    + " AND (CAST(:person AS bigint) IS NULL OR r.person_account_id=CAST(:person AS bigint))",
            nativeQuery = true)
    List<UUID> resultIds(long ws, String kinds, boolean everySource, Long[] itemIds, @Nullable Long person);

    @Modifying
    @Query(value = """
        DELETE FROM review_attempt_input i WHERE i.workspace_id=:ws AND EXISTS(SELECT 1 FROM review_item m
         WHERE m.job_id=i.job_id AND m.workspace_id=i.workspace_id AND m.item_id=ANY(CAST(:itemIds AS bigint[])))
        """, nativeQuery = true)
    int deleteCapturedWork(long ws, Long[] itemIds);

    /** Deletes the contents of the steps of the open jobs of these items, and returns the steps cleared. */
    @Query(value = """
        SELECT public.clear_review_steps(:ws, ARRAY(SELECT DISTINCT j.id FROM review_job j
          JOIN review_item m ON m.job_id=j.id AND m.workspace_id=j.workspace_id
          WHERE j.workspace_id=:ws AND m.item_id=ANY(CAST(:itemIds AS bigint[]))
            AND j.status IN ('QUEUED','RUNNING') AND j.admission_digest IS NULL), CAST(NULL AS uuid))
        """, nativeQuery = true)
    long clearStepsOfOpenJobs(long ws, Long[] itemIds);

    @Modifying
    @Query(value = "DELETE FROM result WHERE workspace_id=:ws AND id=ANY(CAST(:ids AS uuid[]))", nativeQuery = true)
    int deleteResults(long ws, UUID[] ids);

    /** Locks the workspace's reviews in id order, the order result retention takes them in. */
    @Query(value = "SELECT id FROM review WHERE workspace_id=:ws ORDER BY id FOR UPDATE", nativeQuery = true)
    List<UUID> lockWorkspaceReviews(long ws);

    /** Locks the workspace's results in id order, the order every deletion of results takes them in. */
    @Query(value = "SELECT id FROM result WHERE workspace_id=:ws ORDER BY id FOR UPDATE", nativeQuery = true)
    List<UUID> lockWorkspaceResults(long ws);

    @Modifying
    @Query(value = "DELETE FROM review_item WHERE workspace_id=:ws", nativeQuery = true)
    int deleteWorkspaceMembers(long ws);

    @Modifying
    @Query(value = "DELETE FROM result WHERE workspace_id=:ws", nativeQuery = true)
    int deleteWorkspaceResults(long ws);

    @Modifying
    @Query(value = "DELETE FROM review WHERE workspace_id=:ws", nativeQuery = true)
    int deleteWorkspaceReviews(long ws);

    @Modifying
    @Query(value = "DELETE FROM review_batch WHERE workspace_id=:ws", nativeQuery = true)
    int deleteWorkspaceBatches(long ws);

    @Modifying
    @Query(value = "DELETE FROM review_schedule WHERE workspace_id=:ws", nativeQuery = true)
    int deleteWorkspaceSchedules(long ws);

    @WorkspaceAgnostic("Locks attribution parents for two globally locked, verified accounts during absorption")
    @Query(
            value = "SELECT id FROM review WHERE (requested_by_id=:unclaimed AND saved_case_id IS NOT NULL)"
                    + " OR id IN(SELECT review_id FROM result WHERE person_account_id IN"
                    + " (:claimed,:unclaimed)) ORDER BY id::text FOR UPDATE",
            nativeQuery = true)
    List<UUID> lockAccountReviews(long claimed, long unclaimed);

    @WorkspaceAgnostic("Locks attribution for two globally locked, verified accounts during absorption")
    @Query(
            value =
                    "SELECT id FROM result WHERE person_account_id IN (:claimed,:unclaimed) ORDER BY id::text FOR UPDATE",
            nativeQuery = true)
    List<UUID> lockAccountResults(long claimed, long unclaimed);

    @WorkspaceAgnostic("Resolves overlapping current claims before verified account attribution is combined")
    @Modifying
    @Query(value = """
        WITH ranked AS (
         SELECT r.id,ROW_NUMBER() OVER(PARTITION BY r.workspace_id,r.practice_id,r.item_id ORDER BY v.ordered_at DESC,r.recorded_at DESC,v.id::text DESC) AS ordinal
         FROM result r JOIN review v ON v.id=r.review_id AND v.workspace_id=r.workspace_id
         WHERE r.person_account_id IN (:claimed,:unclaimed) AND r.ended_at IS NULL
        ) UPDATE result r SET ended_at=GREATEST(:at,r.recorded_at),end_reason='OUTRANKED'
        FROM ranked WHERE ranked.id=r.id AND ranked.ordinal>1
        """, nativeQuery = true)
    int endOverlappingClaims(long claimed, long unclaimed, Instant at);

    @WorkspaceAgnostic("Moves immutable result attribution between two globally locked, verified accounts")
    @Modifying
    @Query(
            value = "UPDATE result SET person_account_id=:claimed WHERE person_account_id=:unclaimed",
            nativeQuery = true)
    int reassignResults(long claimed, long unclaimed);

    @WorkspaceAgnostic("Moves frozen member attribution between two globally locked, verified accounts")
    @Query(value = "SELECT public.reassign_review_people(:claimed,:unclaimed)", nativeQuery = true)
    int reassignMembers(long claimed, long unclaimed);

    @WorkspaceAgnostic("Verifies that the absorbed global account no longer owns result attribution")
    @Query(value = "SELECT EXISTS(SELECT 1 FROM result WHERE person_account_id=:account)", nativeQuery = true)
    boolean hasAccountResults(long account);

    @Query(value = """
        SELECT id FROM result WHERE workspace_id=:ws AND review_id IN (:reviews) ORDER BY id
        """, nativeQuery = true)
    List<UUID> runtimeResults(long ws, List<UUID> reviews);

    @Modifying
    @Query(value = """
        UPDATE review_target SET closure=NULL,closure_digest=NULL,thread=NULL
        WHERE workspace_id=:ws AND review_id IN (:reviews)
        """, nativeQuery = true)
    int clearRuntimeClosures(long ws, List<UUID> reviews);

    @Modifying
    @Query(value = """
        DELETE FROM run_event e USING review_assignment a
        WHERE e.workspace_id=:ws AND a.workspace_id=e.workspace_id AND a.run_id=e.run_id AND a.review_id IN (:reviews)
        """, nativeQuery = true)
    int deleteRuntimeEvents(long ws, List<UUID> reviews);

    @Query(value = """
        SELECT id FROM result WHERE workspace_id=:ws AND review_id=:review AND evidence_copy_id=:copy ORDER BY id
        """, nativeQuery = true)
    List<UUID> historicalResults(long ws, UUID review, UUID copy);
}
