package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.checks.ProblemHistory;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.hibernate.jpa.HibernateHints;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface PracticesPrivacyRepository extends Repository<ReviewCheck, UUID> {
    /** Each text has one known writer. The account a Check is about did not write the Check. */
    @Query(value = """
        SELECT why FROM case_expectation WHERE workspace_id=:ws AND changed_by=:account
        UNION ALL
        SELECT reason FROM check_mark WHERE workspace_id=:ws AND created_by_id=:account AND reason IS NOT NULL
        UNION ALL
        SELECT removal_reason FROM check_mark WHERE workspace_id=:ws AND removed_by_id=:account AND removal_reason IS NOT NULL
        UNION ALL
        SELECT a.comment FROM feedback_response a
          JOIN finding f ON f.workspace_id=a.workspace_id AND f.id=a.feedback_id
          JOIN review_check c ON c.workspace_id=f.workspace_id AND c.id=f.check_id
         WHERE a.workspace_id=:ws AND c.about_account_id=:account AND a.comment IS NOT NULL
        UNION ALL
        SELECT quote FROM evidence
         WHERE workspace_id=:ws AND writer_account_ids=ARRAY[CAST(:account AS bigint)] AND quote IS NOT NULL
        """, nativeQuery = true)
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FETCH_SIZE, value = "256"))
    Stream<String> authoredWords(long ws, long account);

    interface CheckText {
        UUID getReviewId();

        UUID getCheckId();

        String getWords();
    }

    /** Keep field boundaries. Two adjacent fields do not make a quotation. */
    @Query(value = """
        SELECT c.review_id AS "reviewId", c.id AS "checkId", t.words AS "words"
          FROM review_check c
          CROSS JOIN LATERAL (
            SELECT v.words FROM (VALUES (c.summary),(c.explanation),(c.example_note),
                                        (CAST(c.warrants AS text)),(CAST(c.facts AS text))) v(words)
            UNION ALL
            SELECT v.words FROM finding f
              CROSS JOIN LATERAL (VALUES (f.statement),(f.explanation),(f.next_step),(CAST(f.basis AS text))) v(words)
             WHERE f.workspace_id=c.workspace_id AND f.check_id=c.id
            UNION ALL
            SELECT e.quote FROM evidence e WHERE e.workspace_id=c.workspace_id AND e.check_id=c.id
          ) t
         WHERE c.workspace_id=:ws AND t.words IS NOT NULL
        """, nativeQuery = true)
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FETCH_SIZE, value = "256"))
    Stream<CheckText> checkText(long ws);

    interface Annotation {
        UUID getId();

        String getField();

        String getWords();
    }

    @Query(value = """
        SELECT id, 'expectation' AS field, why AS words FROM case_expectation WHERE workspace_id=:ws
        UNION ALL
        SELECT id, 'reason', reason FROM check_mark WHERE workspace_id=:ws
        UNION ALL
        SELECT id, 'removal', removal_reason FROM check_mark WHERE workspace_id=:ws AND removal_reason IS NOT NULL
        UNION ALL
        SELECT id, 'response', comment FROM feedback_response WHERE workspace_id=:ws AND comment IS NOT NULL
        """, nativeQuery = true)
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FETCH_SIZE, value = "256"))
    Stream<Annotation> annotations(long ws);

    @Modifying
    @Transactional(propagation = Propagation.MANDATORY)
    @Query(
            value = "UPDATE check_mark SET reason='[erased]' WHERE workspace_id=:ws AND id IN (:ids)",
            nativeQuery = true)
    int eraseReasons(long ws, List<UUID> ids);

    @Modifying
    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = """
        UPDATE check_mark SET removal_reason='[erased]' WHERE workspace_id=:ws AND id IN (:ids)
        """, nativeQuery = true)
    int eraseRemovalReasons(long ws, List<UUID> ids);

    @Modifying
    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = """
        UPDATE feedback_response SET comment='[erased]' WHERE workspace_id=:ws AND id IN (:ids)
        """, nativeQuery = true)
    int eraseComments(long ws, List<UUID> ids);

    @Modifying
    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = """
        UPDATE case_expectation SET why='[erased]', revision=revision+1 WHERE workspace_id=:ws AND id IN (:ids)
        """, nativeQuery = true)
    int eraseExpectations(long ws, List<UUID> ids);

    /** The function deletes only the cases of this workspace. */
    @Query(
            value = "SELECT public.erase_evaluation_case_sources(:workspaceId,:kinds,CAST(:items AS bigint[]))",
            nativeQuery = true)
    long eraseCases(long workspaceId, @Nullable String kinds, Long @Nullable [] items);

    @Query(value = "SELECT public.erase_evaluation_case_sources(:workspaceId,NULL,NULL)", nativeQuery = true)
    long eraseWorkspaceCases(long workspaceId);

    /**
     * Locks every review of the work, in the id order of every check deletion: a review of an item, one that lists an
     * item, and one that a check about the person belongs to.
     */
    @Query(value = """
        SELECT v.id AS "id", v.status AS "status" FROM review v WHERE v.workspace_id=:ws AND v.id IN (
            SELECT q.id FROM review q
            WHERE (CAST(:person AS bigint) IS NULL AND CAST(:copied AS jsonb) IS NULL) AND q.workspace_id=:ws AND (CAST(:kinds AS text) IS NULL OR q.item_kind=:kinds)
              AND (:everySource OR q.item_id=ANY(CAST(:itemIds AS bigint[])))
             UNION SELECT m.review_id FROM review_item m
            WHERE ((CAST(:person AS bigint) IS NULL AND CAST(:copied AS jsonb) IS NULL)
                OR EXISTS(SELECT 1 FROM public.review_people(m.workspace_id,m.review_id) a WHERE a.account_id=CAST(:person AS bigint)))
              AND m.workspace_id=:ws AND (CAST(:kinds AS text) IS NULL OR m.item_kind=:kinds)
              AND (:everySource OR m.item_id=ANY(CAST(:itemIds AS bigint[])))
             UNION SELECT r.review_id FROM review_check r
            WHERE ((CAST(:person AS bigint) IS NULL AND CAST(:copied AS jsonb) IS NULL) OR r.about_account_id=CAST(:person AS bigint)) AND r.workspace_id=:ws AND (CAST(:kinds AS text) IS NULL OR r.item_kind=:kinds)
              AND (:everySource OR r.item_id=ANY(CAST(:itemIds AS bigint[])))
             UNION SELECT q.id FROM review q
              JOIN review_item_copied_identity copy ON copy.workspace_id=q.workspace_id AND copy.review_id=q.id
              JOIN jsonb_to_record(CAST(:copied AS jsonb)) AS person("providerType" text, "serverId" bigint, subject text, "teamId" text)
                ON copy.provider_type=person."providerType" AND copy.server_id=person."serverId"
                AND copy.subject=person.subject AND copy.team_id=person."teamId"
            WHERE q.workspace_id=:ws AND q.origin='TRIAL' AND (CAST(:kinds AS text) IS NULL OR q.item_kind=:kinds)
              AND (:everySource OR q.item_id=ANY(CAST(:itemIds AS bigint[])))
            ) ORDER BY v.id FOR UPDATE
        """, nativeQuery = true)
    List<LockedReview> lockReviews(
            long ws,
            @Nullable String kinds,
            boolean everySource,
            Long[] itemIds,
            @Nullable Long person,
            @Nullable String copied);

    @Query(value = """
        SELECT id FROM review WHERE workspace_id=:ws AND saved_case_id IS NOT NULL AND (CAST(:kinds AS text) IS NULL OR item_kind=:kinds)
          AND (:everySource OR item_id=ANY(CAST(:itemIds AS bigint[]))) ORDER BY id FOR UPDATE
        """, nativeQuery = true)
    List<UUID> lockSavedTrials(long ws, @Nullable String kinds, boolean everySource, Long[] itemIds);

    interface LockedReview {
        UUID getId();

        String getStatus();
    }

    @Query(
            value =
                    "SELECT r.id FROM review_check r WHERE r.workspace_id=:ws AND (CAST(:kinds AS text) IS NULL OR r.item_kind=:kinds)"
                            + " AND (:everySource OR r.item_id=ANY(CAST(:itemIds AS bigint[])))"
                            + " AND (CAST(:person AS bigint) IS NULL OR r.about_account_id=CAST(:person AS bigint))",
            nativeQuery = true)
    List<UUID> checkIds(long ws, @Nullable String kinds, boolean everySource, Long[] itemIds, @Nullable Long person);

    /**
     * Ends the text of each quote that the account wrote and that a check of this work still holds, also in a check
     * about somebody else. The row and its digest stay.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE evidence e SET quote=NULL
        WHERE e.workspace_id=:ws AND e.writer_account_ids @> ARRAY[:person] AND e.quote IS NOT NULL
          AND EXISTS(SELECT 1 FROM review_check r WHERE r.workspace_id=e.workspace_id AND r.id=e.check_id
            AND (CAST(:kinds AS text) IS NULL OR r.item_kind=:kinds) AND (:everySource OR r.item_id=ANY(CAST(:itemIds AS bigint[]))))
        """, nativeQuery = true)
    int endQuotesBy(long ws, @Nullable String kinds, boolean everySource, Long[] itemIds, long person);

    /** The work whose checks still hold a quote of these items, and when the first such check was recorded. */
    @Query(value = """
        SELECT r.item_id AS "itemId",MIN(r.recorded_at) AS since
        FROM evidence e JOIN review_check r ON r.workspace_id=e.workspace_id AND r.id=e.check_id
        WHERE e.workspace_id=:ws AND e.item_id=ANY(CAST(:itemIds AS bigint[])) AND e.quote IS NOT NULL
        GROUP BY r.item_id ORDER BY r.item_id
        """, nativeQuery = true)
    List<ErasedOfItem> quoting(long ws, Long[] itemIds);

    /**
     * Ends the text of each quote of these items that a check of other work still holds. The row and its digest stay.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE evidence e SET quote=NULL
        WHERE e.workspace_id=:ws AND e.item_id=ANY(CAST(:itemIds AS bigint[])) AND e.quote IS NOT NULL
        """, nativeQuery = true)
    int endQuotesOf(long ws, Long[] itemIds);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(
            value = "DELETE FROM review_check WHERE workspace_id=:ws AND id=ANY(CAST(:ids AS uuid[]))",
            nativeQuery = true)
    int deleteChecks(long ws, UUID[] ids);

    /**
     * Forgets that a review judged a practice on an item once all of its checks for them are in {@code ids}. The
     * identities that this record copied go with it.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        DELETE FROM review_item m WHERE m.workspace_id=:ws AND EXISTS(
          SELECT 1 FROM review_check r WHERE r.workspace_id=m.workspace_id AND r.review_id=m.review_id
            AND r.practice_id=m.practice_id AND r.item_id=m.item_id
          GROUP BY r.review_id HAVING bool_and(r.id=ANY(CAST(:ids AS uuid[]))))
        """, nativeQuery = true)
    int deleteJudgedItems(long ws, UUID[] ids);

    interface ErasedOfItem {
        long getItemId();

        Instant getSince();
    }

    /** For each item of these checks: when the first was recorded. */
    @Query(value = """
        SELECT r.item_id AS "itemId",MIN(r.recorded_at) AS since
        FROM review_check r WHERE r.workspace_id=:ws AND r.id=ANY(CAST(:ids AS uuid[]))
        GROUP BY r.item_id ORDER BY r.item_id
        """, nativeQuery = true)
    List<ErasedOfItem> itemsOf(long ws, UUID[] ids);

    /** Locks the problems that these checks say something about, seen or not. */
    @Query(value = """
        SELECT p.id FROM problem p WHERE p.workspace_id=:ws AND p.id IN(
          SELECT s.problem_id FROM\s""" + ProblemHistory.ROWS + """
        s WHERE s.workspace_id=:ws AND s.check_id=ANY(CAST(:ids AS uuid[])))
        ORDER BY p.id FOR UPDATE
        """, nativeQuery = true)
    List<UUID> lockSightedProblems(long ws, UUID[] ids);

    /** A problem goes with the last check that says something about it. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        DELETE FROM problem p WHERE p.workspace_id=:ws AND p.id=ANY(CAST(:problems AS uuid[]))
          AND NOT EXISTS(SELECT 1 FROM\s""" + ProblemHistory.ROWS + """
        s WHERE s.workspace_id=p.workspace_id AND s.problem_id=p.id)
        """, nativeQuery = true)
    int deleteProblemsWithoutFinding(long ws, UUID[] problems);

    /** Locks the workspace's reviews in id order, the order check retention takes them in. */
    @Query(value = "SELECT id FROM review WHERE workspace_id=:ws ORDER BY id FOR UPDATE", nativeQuery = true)
    List<UUID> lockWorkspaceReviews(long ws);

    /** Locks the workspace's checks in id order, the order every deletion of checks takes them in. */
    @Query(value = "SELECT id FROM review_check WHERE workspace_id=:ws ORDER BY id FOR UPDATE", nativeQuery = true)
    List<UUID> lockWorkspaceChecks(long ws);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "DELETE FROM review_item WHERE workspace_id=:ws", nativeQuery = true)
    int deleteWorkspaceMembers(long ws);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "DELETE FROM review_check WHERE workspace_id=:ws", nativeQuery = true)
    int deleteWorkspaceChecks(long ws);

    /** A problem belongs to its item and to no check, so no deletion of a check takes it. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "DELETE FROM problem WHERE workspace_id=:ws", nativeQuery = true)
    int deleteWorkspaceProblems(long ws);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "DELETE FROM review WHERE workspace_id=:ws", nativeQuery = true)
    int deleteWorkspaceReviews(long ws);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "DELETE FROM review_batch WHERE workspace_id=:ws", nativeQuery = true)
    int deleteWorkspaceBatches(long ws);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "DELETE FROM review_schedule WHERE workspace_id=:ws", nativeQuery = true)
    int deleteWorkspaceSchedules(long ws);

    @WorkspaceAgnostic("Locks attribution for two globally locked, verified accounts during absorption")
    @Query(
            value =
                    "SELECT id FROM review_check WHERE about_account_id IN (:claimed,:unclaimed) ORDER BY id::text FOR UPDATE",
            nativeQuery = true)
    List<UUID> lockAccountChecks(long claimed, long unclaimed);

    /**
     * Two checks of the two accounts for one item, practice, role and workflow need no rule here, also when one
     * review holds both: they stay, and one replaces the other as soon as both name the claimed account.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Moves immutable check attribution between two globally locked, verified accounts")
    @Modifying
    @Query(
            value = "UPDATE review_check SET about_account_id=:claimed WHERE about_account_id=:unclaimed",
            nativeQuery = true)
    int reassignChecks(long claimed, long unclaimed);

    /**
     * Both accounts can hold a problem of one item, practice and role under one key. They were found as two problems
     * and stay two: the moved one keeps its findings and gets a key that no workflow gives.
     */
    @Transactional(propagation = Propagation.MANDATORY)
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

    @Transactional(propagation = Propagation.MANDATORY)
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

    @WorkspaceAgnostic("Verifies that the absorbed global account no longer owns check attribution")
    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM review_check WHERE about_account_id=:account)
          OR EXISTS(SELECT 1 FROM problem WHERE about_account_id=:account)
          OR EXISTS(SELECT 1 FROM evidence WHERE writer_account_ids @> ARRAY[:account])
        """, nativeQuery = true)
    boolean hasAccountChecks(long account);

    @Query(value = """
        SELECT id FROM review_check WHERE workspace_id=:ws AND review_id IN (:reviews) ORDER BY id
        """, nativeQuery = true)
    List<UUID> runtimeChecks(long ws, List<UUID> reviews);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE review_target SET closure=NULL,closure_digest=NULL,thread=NULL
        WHERE workspace_id=:ws AND review_id IN (:reviews)
        """, nativeQuery = true)
    int clearRuntimeClosures(long ws, List<UUID> reviews);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        DELETE FROM run_event e USING review_assignment a
        WHERE e.workspace_id=:ws AND a.workspace_id=e.workspace_id AND a.run_id=e.run_id AND a.review_id IN (:reviews)
        """, nativeQuery = true)
    int deleteRuntimeEvents(long ws, List<UUID> reviews);

    @Query(value = """
        SELECT id FROM review_check WHERE workspace_id=:ws AND review_id=:review AND evidence_copy_id=:copy ORDER BY id
        """, nativeQuery = true)
    List<UUID> historicalChecks(long ws, UUID review, UUID copy);
}
