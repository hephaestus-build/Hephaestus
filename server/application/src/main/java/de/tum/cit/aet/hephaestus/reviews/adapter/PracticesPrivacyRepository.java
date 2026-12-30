package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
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
    long eraseCases(long workspaceId, @Nullable String kinds, Long @Nullable [] items);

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
            WHERE ((CAST(:person AS bigint) IS NULL AND CAST(:copied AS jsonb) IS NULL) OR r.about_account_id=CAST(:person AS bigint)) AND r.workspace_id=:ws AND r.item_kind LIKE :kinds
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
                    + " AND (CAST(:person AS bigint) IS NULL OR r.about_account_id=CAST(:person AS bigint))",
            nativeQuery = true)
    List<UUID> resultIds(long ws, String kinds, boolean everySource, Long[] itemIds, @Nullable Long person);

    /**
     * Ends the text of each quote that the account wrote and that a result of this work still holds, also in a result
     * about somebody else. The row and its digest stay.
     */
    @Modifying
    @Query(value = """
        UPDATE evidence e SET quote=NULL
        WHERE e.workspace_id=:ws AND e.writer_account_ids @> ARRAY[:person] AND e.quote IS NOT NULL
          AND EXISTS(SELECT 1 FROM result r WHERE r.workspace_id=e.workspace_id AND r.id=e.result_id
            AND r.item_kind LIKE :kinds AND (:everySource OR r.item_id=ANY(CAST(:itemIds AS bigint[]))))
        """, nativeQuery = true)
    int endQuotesBy(long ws, String kinds, boolean everySource, Long[] itemIds, long person);

    /**
     * Ends the text of each quote of these items that a result of other work still holds. The row and its digest stay.
     */
    @Modifying
    @Query(value = """
        UPDATE evidence e SET quote=NULL
        WHERE e.workspace_id=:ws AND e.item_id=ANY(CAST(:itemIds AS bigint[])) AND e.quote IS NOT NULL
        """, nativeQuery = true)
    int endQuotesOf(long ws, Long[] itemIds);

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

    /**
     * Forgets that a review judged a practice on an item once all of its results for them are in {@code ids}. The
     * identities that this record copied go with it.
     */
    @Modifying
    @Query(value = """
        DELETE FROM review_item m WHERE m.workspace_id=:ws AND EXISTS(
          SELECT 1 FROM result r WHERE r.workspace_id=m.workspace_id AND r.review_id=m.review_id
            AND r.practice_id=m.practice_id AND r.item_id=m.item_id
          GROUP BY r.review_id HAVING bool_and(r.id=ANY(CAST(:ids AS uuid[]))))
        """, nativeQuery = true)
    int deleteJudgedItems(long ws, UUID[] ids);

    /** The problems that these results say something about, seen or not. */
    @Query(
            value = "SELECT DISTINCT s.problem_id FROM sighting s"
                    + " WHERE s.workspace_id=:ws AND s.result_id=ANY(CAST(:ids AS uuid[]))",
            nativeQuery = true)
    List<UUID> sightedProblems(long ws, UUID[] ids);

    /** A problem goes with the last result that says something about it. */
    @Modifying
    @Query(value = """
        DELETE FROM problem p WHERE p.workspace_id=:ws AND p.id=ANY(CAST(:problems AS uuid[]))
          AND NOT EXISTS(SELECT 1 FROM sighting s WHERE s.workspace_id=p.workspace_id AND s.problem_id=p.id)
        """, nativeQuery = true)
    int deleteProblemsWithoutSighting(long ws, UUID[] problems);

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

    /** A problem belongs to its item and to no result, so no deletion of a result takes it. */
    @Modifying
    @Query(value = "DELETE FROM problem WHERE workspace_id=:ws", nativeQuery = true)
    int deleteWorkspaceProblems(long ws);

    @Modifying
    @Query(value = "DELETE FROM review WHERE workspace_id=:ws", nativeQuery = true)
    int deleteWorkspaceReviews(long ws);

    @Modifying
    @Query(value = "DELETE FROM review_batch WHERE workspace_id=:ws", nativeQuery = true)
    int deleteWorkspaceBatches(long ws);

    @Modifying
    @Query(value = "DELETE FROM review_schedule WHERE workspace_id=:ws", nativeQuery = true)
    int deleteWorkspaceSchedules(long ws);

    @WorkspaceAgnostic("Locks attribution for two globally locked, verified accounts during absorption")
    @Query(
            value =
                    "SELECT id FROM result WHERE about_account_id IN (:claimed,:unclaimed) ORDER BY id::text FOR UPDATE",
            nativeQuery = true)
    List<UUID> lockAccountResults(long claimed, long unclaimed);

    /**
     * Two results of the two accounts for one item, practice, role and workflow need no rule here, also when one
     * review holds both: they stay, and one replaces the other as soon as both name the claimed account.
     */
    @WorkspaceAgnostic("Moves immutable result attribution between two globally locked, verified accounts")
    @Modifying
    @Query(value = "UPDATE result SET about_account_id=:claimed WHERE about_account_id=:unclaimed", nativeQuery = true)
    int reassignResults(long claimed, long unclaimed);

    /**
     * Both accounts can hold a problem of one item, practice and role under one key. They were found as two problems
     * and stay two: the moved one keeps its sightings and gets a key that no workflow gives.
     */
    @WorkspaceAgnostic("Moves the subject of each problem between two globally locked, verified accounts")
    @Modifying
    @Query(value = """
        UPDATE problem u SET about_account_id=:claimed,
          key=CASE WHEN EXISTS(SELECT 1 FROM problem c WHERE c.workspace_id=u.workspace_id AND c.item_id=u.item_id
              AND c.practice_id=u.practice_id AND c.about_account_id=:claimed
              AND c.about_role IS NOT DISTINCT FROM u.about_role AND c.key=u.key)
            THEN u.key || '~account-' || CAST(:unclaimed AS text) ELSE u.key END
        WHERE u.about_account_id=:unclaimed
        """, nativeQuery = true)
    int reassignProblems(long claimed, long unclaimed);

    @WorkspaceAgnostic("Moves the writers of each quote between two globally locked, verified accounts")
    @Modifying
    @Query(
            value = "UPDATE evidence SET writer_account_ids=array_replace(writer_account_ids,:unclaimed,:claimed)"
                    + " WHERE writer_account_ids @> ARRAY[:unclaimed]",
            nativeQuery = true)
    int reassignQuotes(long claimed, long unclaimed);

    @WorkspaceAgnostic("Locks all affected reviews and moves their members under a verified account claim")
    @Query(value = "SELECT public.reassign_review_people(:claimed,:unclaimed)", nativeQuery = true)
    int reassignMembers(long claimed, long unclaimed);

    @WorkspaceAgnostic("Verifies that the absorbed global account no longer owns result attribution")
    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM result WHERE about_account_id=:account)
          OR EXISTS(SELECT 1 FROM problem WHERE about_account_id=:account)
          OR EXISTS(SELECT 1 FROM evidence WHERE writer_account_ids @> ARRAY[:account])
        """, nativeQuery = true)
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
