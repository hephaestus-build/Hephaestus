package de.tum.cit.aet.hephaestus.reviews.check;

import de.tum.cit.aet.hephaestus.reviews.model.EvidenceVersion;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemHistory;
import de.tum.cit.aet.hephaestus.reviews.review.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.spi.RawCheckAccess;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.modulith.NamedInterface;
import org.springframework.transaction.annotation.Transactional;

@RawCheckAccess
@NamedInterface(name = "check", propagate = false)
public interface CheckRepository extends JpaRepository<ReviewCheck, UUID>, CheckQueries {
    @Query(
            value =
                    "SELECT * FROM review_check WHERE workspace_id=:workspaceId AND review_id=:review AND practice_id=:practice AND item_id=:item ORDER BY id",
            nativeQuery = true)
    List<ReviewCheck> ofAssignment(long workspaceId, UUID review, long practice, long item);

    /**
     * Candidates for the exact item's own trace. A request can have no checks, and a check about the reader
     * can come from a review somebody else requested. The trace checks the selected review again.
     */
    @Query(value = """
        SELECT q.id FROM review q
        WHERE q.workspace_id=:workspaceId AND q.item_id=:itemId
          AND ((q.kind='ITEM' AND q.origin='REQUEST' AND q.requested_by_id=:account AND\s""" + BoardAudience.REVIEW_Q + """
            )
            OR EXISTS (SELECT 1 FROM review_check r WHERE r.workspace_id=q.workspace_id AND r.review_id=q.id
              AND r.item_id=:itemId AND r.about_account_id=:account AND\s""" + BoardAudience.CHECK + """
            ))
        ORDER BY q.created_at DESC,q.id DESC LIMIT 1
        """, nativeQuery = true)
    Optional<UUID> latestOwnTraceId(long workspaceId, long itemId, long account);

    @Query(value = """
        SELECT r.* FROM review_check r
        WHERE r.workspace_id=:workspaceId AND r.item_id=:itemId AND r.about_account_id=:account
        AND r.practice_id=ANY(CAST(:enabled AS bigint[]))
        AND r.review_id=:reviewId
        AND\s""" + BoardAudience.CHECK + """
        ORDER BY r.recorded_at,r.id
        """, nativeQuery = true)
    List<ReviewCheck> ownItemAnswers(long workspaceId, UUID reviewId, long itemId, long account, Long[] enabled);

    /** Select a whole operational review, including any check whose subject is absent or different. */
    @Query(value = """
        WITH latest AS (
          SELECT DISTINCT ON (v.item_id) v.id, v.item_id FROM review v
          WHERE v.workspace_id=:workspaceId AND v.item_id IN (:items)
            AND v.kind='ITEM' AND v.status='COMPLETE' AND v.audience='OPERATIONAL'
            AND EXISTS (SELECT 1 FROM review_check subject WHERE subject.workspace_id=:workspaceId
              AND subject.review_id=v.id AND subject.item_id=v.item_id AND subject.about_account_id<>:reader)
          ORDER BY v.item_id, v.ordered_at DESC, v.id DESC
        )
        SELECT r.* FROM review_check r JOIN latest v ON v.id=r.review_id AND v.item_id=r.item_id
        WHERE r.workspace_id=:workspaceId AND\s""" + BoardAudience.STAFF_CHECK, nativeQuery = true)
    List<ReviewCheck> latestStaffActivityChecks(long workspaceId, long reader, Collection<Long> items);

    /** Whether the developer has a check in (after, through] that today's readers show. */
    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM review_check r WHERE r.workspace_id=:workspaceId AND r.about_account_id=:developerId
          AND r.recorded_at>:after AND r.recorded_at<=:through AND\s""" + BoardAudience.CHECK + ")", nativeQuery = true)
    boolean existsShownOfDeveloperBetween(
            @Param("workspaceId") long workspaceId,
            @Param("developerId") long developerId,
            @Param("after") Instant after,
            @Param("through") Instant through);

    // Partly delivered feedback counts: the developer saw the copy that appeared, as their own pages show it.
    @Query(value = """
        SELECT DISTINCT ON (b.check_id) b.check_id AS checkId,f.body,
          (SELECT string_agg(DISTINCT s.check_id::text, ',') FROM text_source s
             WHERE s.workspace_id=f.workspace_id AND s.feedback_id=f.id) AS basis
        FROM text_source b JOIN feedback f
          ON f.id=b.feedback_id AND f.workspace_id=b.workspace_id
        WHERE b.workspace_id=:workspaceId AND b.check_id IN (:ids)
          AND (f.state='DELIVERED' OR (f.state IN ('FAILED','UNCONFIRMED') AND f.delivered_at IS NOT NULL))
          AND f.destination IN ('ON_WORK','CONVERSATION') AND f.body IS NOT NULL
          AND NOT COALESCE((SELECT d.action='WITHDRAW' FROM feedback_decision d WHERE d.workspace_id=f.workspace_id AND d.feedback_id=f.id AND d.action IN ('WITHDRAW','RESTORE') ORDER BY d.decided_at DESC,d.id::text DESC LIMIT 1),false)
        ORDER BY b.check_id,f.delivered_at DESC,f.id::text DESC
        """, nativeQuery = true)
    List<DeliveredGuidance> deliveredGuidance(long workspaceId, Collection<UUID> ids);

    interface DeliveredGuidance {
        UUID getCheckId();

        String getBody();

        /** The ids of all checks that the feedback was written from, separated by commas. */
        String getBasis();
    }

    /** The checks about these items, without those of migrated history. */
    @Query(
            "SELECT r.id FROM ReviewCheck r WHERE r.workspaceId = :workspaceId AND r.itemId IN :itemIds AND r.evidenceVersion <> "
                    + EvidenceVersion.MIGRATED)
    List<UUID> findIdsOfItems(@Param("workspaceId") long workspaceId, @Param("itemIds") Collection<Long> itemIds);

    /** The ones among {@code ids} that are still stored. */
    @Query("SELECT r.id FROM ReviewCheck r WHERE r.workspaceId = :workspaceId AND r.id IN :ids")
    List<UUID> findStoredIds(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    /** The ones among {@code ids} that are stored with their words: a person's erasure clears migrated history. */
    @Query(
            value =
                    "SELECT id FROM review_check WHERE workspace_id = :workspaceId AND id = ANY(:ids) AND evidence_version <> "
                            + EvidenceVersion.MIGRATED,
            nativeQuery = true)
    Set<UUID> findIdsWithWords(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /**
     * Checks recorded before {@code cutoff} that no feedback cites and no running review reads.
     */
    @Query(value = """
        SELECT r.id FROM review_check r WHERE r.workspace_id=:workspaceId AND r.recorded_at<=:cutoff
        AND NOT EXISTS(SELECT 1 FROM text_source b WHERE b.workspace_id=r.workspace_id AND b.check_id=r.id)
        AND NOT EXISTS(SELECT 1 FROM review_item i JOIN review v ON v.id=i.review_id AND v.workspace_id=i.workspace_id WHERE i.workspace_id=r.workspace_id AND i.review_id=r.review_id AND i.practice_id=r.practice_id AND i.item_id=r.item_id AND v.completed_at IS NULL)
        ORDER BY r.id::text LIMIT :limit
        """, nativeQuery = true)
    List<UUID> expiredUnreferencedIds(long workspaceId, Instant cutoff, int limit);

    /** What the facts of a check leave out and a standing needs. */
    interface StandingDetail {
        UUID getId();

        @Nullable
        String getWorkflowKey();

        boolean getMarkedIncorrect();

        @Nullable
        Instant getReplacedAt();

        @Nullable
        String getSeverity();
    }

    // Each read of checks names its audience. The rows that reach this read passed the same fragment before.
    @Query(
            value = "SELECT r.id AS id, r.workflow_key AS \"workflowKey\", " + MARKED_INCORRECT
                    + " AS \"markedIncorrect\", r.replaced_at AS \"replacedAt\", " + SEVERITY
                    + " AS severity FROM review_check r"
                    + " WHERE r.workspace_id = :workspaceId AND r.id = ANY(CAST(:ids AS uuid[])) AND "
                    + BoardAudience.CHECK,
            nativeQuery = true)
    List<StandingDetail> findStandingDetails(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /** The ones among {@code ids} that a newer check replaced. */
    @Query(
            value =
                    "SELECT r.id FROM review_check r WHERE r.workspace_id = :workspaceId AND r.id = ANY(CAST(:ids AS uuid[])) AND "
                            + REPLACED,
            nativeQuery = true)
    List<UUID> findReplacedIds(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /** The ones among {@code ids} that a check recorded by {@code at} replaced. */
    @Query(
            value =
                    "SELECT r.id FROM review_check r WHERE r.workspace_id = :workspaceId AND r.id = ANY(CAST(:ids AS uuid[])) AND "
                            + REPLACED_BY_THEN,
            nativeQuery = true)
    List<UUID> findReplacedIdsAt(
            @Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids, @Param("at") Instant at);

    /** The developer's newest check that today's routes show. */
    @Query(value = """
        SELECT r.* FROM review_check r WHERE r.workspace_id=:workspaceId AND r.about_account_id=:developerId AND\s""" + BoardAudience.CHECK + """
        ORDER BY r.recorded_at DESC, r.id DESC LIMIT 1
        """, nativeQuery = true)
    Optional<ReviewCheck> findLatestShownOfDeveloper(
            @Param("workspaceId") long workspaceId, @Param("developerId") long developerId);

    Optional<ReviewCheck> findByIdAndWorkspaceId(UUID id, long workspaceId);

    /** A check by id, as today's routes show it: a board review's check reads as unknown. */
    @Query(value = """
        SELECT r.* FROM review_check r WHERE r.id=:id AND r.workspace_id=:workspaceId AND\s""" + BoardAudience.CHECK, nativeQuery = true)
    Optional<ReviewCheck> findShown(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** A finding visible in Practice reviews. Only operational checks qualify. */
    @Query(value = """
        SELECT r.* FROM review_check r WHERE r.id=:id AND r.workspace_id=:workspaceId AND\s""" + BoardAudience.STAFF_CHECK, nativeQuery = true)
    Optional<ReviewCheck> findForStaff(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** The ids among {@code ids} that {@link #findForStaff} finds. */
    @Query(value = """
        SELECT r.id FROM review_check r WHERE r.workspace_id=:workspaceId AND r.id=ANY(CAST(:ids AS uuid[])) AND\s""" + BoardAudience.STAFF_CHECK, nativeQuery = true)
    List<UUID> findIdsForStaff(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    List<ReviewCheck> findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(long workspaceId, UUID reviewId);

    /** Whom the review's Not met checks are about. A check can name nobody. */
    @Query(value = """
        SELECT r.about_account_id FROM review_check r
        WHERE r.workspace_id = :workspaceId AND r.review_id = :reviewId AND r.outcome = 'NOT_MET'
          AND r.about_account_id IS NOT NULL
        """, nativeQuery = true)
    List<Long> findPeopleOfNotMet(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /** The item's checks that {@link #findForStaff} finds, newest first. */
    @Query(value = """
        SELECT r.* FROM review_check r WHERE r.workspace_id=:workspaceId AND r.item_id=:itemId AND\s""" + BoardAudience.STAFF_CHECK + """
         ORDER BY r.recorded_at DESC, r.id DESC
        """, nativeQuery = true)
    List<ReviewCheck> findOfItemForStaff(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /**
     * What holds now for one item, practice and subject: the newest check of each workflow. A check that is marked
     * incorrect or of migrated history says nothing about now.
     */
    @Query(
            value = """
        SELECT r.* FROM review_check r
        WHERE r.workspace_id=:workspaceId AND r.item_id=:itemId AND r.practice_id=:practiceId
          AND r.about_account_id IS NOT DISTINCT FROM :aboutAccountId
          AND r.about_role IS NOT DISTINCT FROM CAST(:aboutRole AS varchar)
          AND r.evidence_version <>\s""" + EvidenceVersion.MIGRATED + " AND NOT " + MARKED_INCORRECT + " AND NOT " + REPLACED
                    + " ORDER BY r.recorded_at DESC, r.id",
            nativeQuery = true)
    List<ReviewCheck> findHolding(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("practiceId") long practiceId,
            @Param("aboutAccountId") @Nullable Long aboutAccountId,
            @Param("aboutRole") @Nullable String aboutRole);

    /** The ones among {@code ids} that carry an active Incorrect mark. */
    @Query(
            value =
                    "SELECT r.id FROM review_check r WHERE r.workspace_id = :workspaceId AND r.id = ANY(CAST(:ids AS uuid[])) AND "
                            + MARKED_INCORRECT,
            nativeQuery = true)
    List<UUID> findMarkedIncorrectIds(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /** The checks of the item that no newer check replaced. */
    @Query(
            value = "SELECT r.* FROM review_check r WHERE r.workspace_id=:workspaceId AND r.item_id=:itemId AND NOT "
                    + REPLACED,
            nativeQuery = true)
    List<ReviewCheck> findNewestOfItem(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** The newest checks about the work itself of {@code itemIds}: none of a board review. */
    @Query(value = """
        SELECT r.* FROM review_check r
        WHERE r.workspace_id=:workspaceId AND r.item_id IN (:itemIds) AND NOT\s""" + REPLACED + """
          AND r.about_account_id IS NULL AND\s""" + BoardAudience.CHECK, nativeQuery = true)
    List<ReviewCheck> findNewestAboutWork(
            @Param("workspaceId") long workspaceId, @Param("itemIds") Collection<Long> itemIds);

    List<ReviewCheck> findByWorkspaceIdAndIdIn(long workspaceId, Collection<UUID> ids);

    /** The checks of {@code ids} that today's readers show: none of a board review. */
    @Query(value = """
        SELECT r.* FROM review_check r WHERE r.workspace_id=:workspaceId AND r.id IN (:ids) AND\s""" + BoardAudience.CHECK, nativeQuery = true)
    List<ReviewCheck> findShownIn(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    /** The checks that a feedback rests on. */
    @Query(value = """
        SELECT r.* FROM review_check r WHERE r.workspace_id = :workspaceId AND r.id IN (
          SELECT b.check_id FROM text_source b WHERE b.workspace_id = :workspaceId AND b.feedback_id = :feedbackId)
        """, nativeQuery = true)
    List<ReviewCheck> findBasisOfFeedback(@Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId);

    /**
     * The later checks that can close feedback on these practices: not replaced by a newer one, not migrated
     * history, and from a review that the work itself occasioned. {@code OpportunityBundler.opportunities} drops every other check, and checking one
     * reads the work behind it, so the query leaves them out.
     */
    @Transactional
    @Query(
            value = """
        SELECT r.* FROM review_check r JOIN review v ON v.workspace_id = r.workspace_id AND v.id = r.review_id
        WHERE r.workspace_id = :workspaceId AND r.about_account_id = ANY(:developerIds)
           AND r.practice_id = ANY(:practiceIds) AND r.recorded_at > :from AND r.recorded_at < :to
           AND NOT\s""" + REPLACED + """
           AND v.origin NOT IN ('REQUEST','BACKFILL') AND\s""" + BoardAudience.REVIEW_V + """
           AND r.evidence_version <>""" + " " + EvidenceVersion.MIGRATED
                    + " ORDER BY r.recorded_at, r.id",
            nativeQuery = true)
    List<ReviewCheck> findLaterOpportunities(
            @Param("workspaceId") long workspaceId,
            @Param("developerIds") Long[] developerIds,
            @Param("practiceIds") Long[] practiceIds,
            @Param("from") Instant from,
            @Param("to") Instant to);

    /** The checks of a board review whose feedback the mentor writes. */
    @Query(value = """
        SELECT r.* FROM review_check r
          JOIN review v ON v.id = r.review_id AND v.workspace_id = r.workspace_id
        WHERE r.workspace_id = :workspaceId AND r.item_id = :itemId AND r.review_id = :reviewId
          AND r.about_account_id IS NULL AND v.audience = 'BOARD' AND v.feedback_producer = 'BOARD' AND v.kind = 'ITEM'
        ORDER BY r.recorded_at, r.id
        """, nativeQuery = true)
    List<ReviewCheck> findOfBoardReview(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("reviewId") UUID reviewId);

    /**
     * The latest review of the board whose feedback the mentor writes and that recorded its first check before
     * {@code reviewId} did. A review without such feedback in between is skipped.
     */
    @Query(value = """
        SELECT v.id FROM review c
          JOIN review v ON v.workspace_id = c.workspace_id AND v.item_id = c.item_id AND v.id <> c.id
        WHERE c.workspace_id = :workspaceId AND c.item_id = :itemId AND c.id = :reviewId AND c.sealed_at IS NOT NULL
          AND v.audience = 'BOARD' AND v.feedback_producer = 'BOARD' AND v.kind = 'ITEM'
          AND v.sealed_at < c.sealed_at
        ORDER BY v.sealed_at DESC, v.id DESC
        LIMIT 1
        """, nativeQuery = true)
    Optional<UUID> findPreviousBoardReview(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("reviewId") UUID reviewId);

    String MARKED_INCORRECT = "EXISTS (SELECT 1 FROM check_mark m WHERE m.workspace_id = r.workspace_id"
            + " AND m.check_id = r.id AND m.kind = 'INCORRECT' AND m.removed_at IS NULL)";

    /** The rank of the worst problem that check {@code r} saw, from 0 for critical; null when it saw none. */
    String SEVERITY_RANK = "(SELECT min(CASE worst.severity WHEN 'CRITICAL' THEN 0 WHEN 'MAJOR' THEN 1"
            + " WHEN 'MINOR' THEN 2 WHEN 'TRIVIAL' THEN 3 END) FROM finding worst"
            + " WHERE worst.workspace_id = r.workspace_id AND worst.check_id = r.id AND worst.problem_id IS NOT NULL)";

    /** The severity of check {@code r}: that of the worst problem that it saw. Nothing stores it. */
    String SEVERITY = "(CASE " + SEVERITY_RANK
            + " WHEN 0 THEN 'CRITICAL' WHEN 1 THEN 'MAJOR' WHEN 2 THEN 'MINOR' WHEN 3 THEN 'TRIVIAL' END)";

    /** The checks {@code n} that replace check {@code r}: the rule of {@link #REPLACED}, for each of its reads. */
    String REPLACERS = " FROM review_check n"
            + " JOIN review nv ON nv.id = n.review_id AND nv.workspace_id = n.workspace_id"
            + " JOIN review ov ON ov.id = r.review_id AND ov.workspace_id = r.workspace_id"
            + " WHERE n.workspace_id = r.workspace_id AND n.item_id = r.item_id AND n.practice_id = r.practice_id"
            + " AND n.about_account_id IS NOT DISTINCT FROM r.about_account_id"
            + " AND n.about_role IS NOT DISTINCT FROM r.about_role"
            + " AND (n.workflow_key IS NOT DISTINCT FROM r.workflow_key OR n.workflow_key IS NULL"
            + " OR r.workflow_key IS NULL)"
            + " AND n.id <> r.id"
            + " AND NOT EXISTS (SELECT 1 FROM check_mark nm WHERE nm.workspace_id = n.workspace_id"
            + " AND nm.check_id = n.id AND nm.kind = 'INCORRECT' AND nm.removed_at IS NULL)"
            + " AND (nv.ordered_at, n.recorded_at, nv.id::text, n.id::text)"
            + " > (ov.ordered_at, r.recorded_at, ov.id::text, r.id::text)";

    /**
     * ReviewCheck {@code r} no longer says what holds, because a newer check of its item, practice and subject does: one of
     * the same workflow, or any when one of the two names no workflow, as each check of a release before the runs.
     * The order is that of {@code ReviewOrder}, and then of the ids: one review can hold two checks about one person
     * after an account claim. A check that is marked incorrect replaces nothing, so removing a mark
     * changes every read at once. When the newer check is deleted, {@link #keepReplaced} stores that it replaced this
     * one, so an old statement does not come back.
     */
    String REPLACED = "(r.replaced_at IS NOT NULL OR EXISTS (SELECT 1" + REPLACERS + "))";

    /** As {@link #REPLACED}, by a check that was recorded by {@code :at}: what was true at that time. */
    String REPLACED_BY_THEN =
            "(COALESCE(r.replaced_at <= :at, false) OR EXISTS (SELECT 1" + REPLACERS + " AND n.recorded_at <= :at))";

    /**
     * When check {@code r} stopped to say what holds: when the first check that replaces it was recorded, or when
     * {@code r} itself was, if that was later. Null while nothing replaces it.
     */
    String REPLACED_AT = "LEAST(r.replaced_at, (SELECT min(GREATEST(r.recorded_at, n.recorded_at))" + REPLACERS + "))";

    /** Writes when the review recorded its first check, once. */
    @Modifying
    @Query(value = """
        UPDATE review SET sealed_at = :at
        WHERE workspace_id = :workspaceId AND id = :reviewId AND sealed_at IS NULL
        """, nativeQuery = true)
    int recordFirstSeal(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId, @Param("at") Instant at);

    /** A check never changes, so Hibernate refuses a lock mode for it. The statement takes the lock. */
    @Query(
            value = "SELECT r.* FROM review_check r WHERE r.id=:id AND r.workspace_id=:workspaceId FOR NO KEY UPDATE",
            nativeQuery = true)
    Optional<ReviewCheck> lockByIdAndWorkspaceId(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** The items and practices of the checks {@code ids}, where the checks that they replaced are. */
    String WORK_OF_IDS = "(SELECT g.item_id, g.practice_id FROM review_check g WHERE g.workspace_id=:workspaceId"
            + " AND g.id=ANY(CAST(:ids AS uuid[])))";

    /**
     * Locks the checks in id order, the order every deletion of checks takes them in, with the other checks of
     * their items and practices: {@link #keepReplaced} can write those.
     */
    @Query(
            value =
                    "SELECT r.id FROM review_check r WHERE r.workspace_id=:workspaceId AND (r.item_id, r.practice_id) IN "
                            + WORK_OF_IDS + " ORDER BY r.id FOR UPDATE",
            nativeQuery = true)
    List<UUID> lockInIdOrder(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /**
     * Stores on each check that one of {@code ids} replaced when it was replaced. Every deletion of checks calls it
     * first, after {@link #lockInIdOrder}: without it, a check would hold again once its newer check is gone.
     */
    @Modifying
    @Query(
            value = "UPDATE review_check r SET replaced_at=" + REPLACED_AT + " WHERE r.workspace_id=:workspaceId"
                    + " AND r.replaced_at IS NULL AND r.id<>ALL(CAST(:ids AS uuid[]))"
                    + " AND (r.item_id, r.practice_id) IN " + WORK_OF_IDS + " AND EXISTS (SELECT 1" + REPLACERS
                    + " AND n.id=ANY(CAST(:ids AS uuid[])))",
            nativeQuery = true)
    int keepReplaced(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /**
     * Share-locks the checks in id order, until the transaction ends. A mark takes {@code FOR NO KEY UPDATE}, which
     * waits for this lock and not for {@code FOR KEY SHARE}.
     */
    @Query(
            value =
                    "SELECT r.id FROM review_check r WHERE r.workspace_id=:workspaceId AND r.id=ANY(CAST(:ids AS uuid[]))"
                            + " ORDER BY r.id FOR SHARE",
            nativeQuery = true)
    List<UUID> shareInIdOrder(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /** A migrated check {@code r} that holds no text any more: neither its own words nor the text of a quote. */
    String EMPTIED = "r.evidence_version = " + EvidenceVersion.MIGRATED
            + " AND coalesce(r.summary, '" + EvidenceVersion.CLEARED_SUMMARY + "') = '"
            + EvidenceVersion.CLEARED_SUMMARY + "'"
            + " AND r.explanation IS NULL AND r.example_note IS NULL AND r.facts IS NULL AND r.warrants IS NULL"
            + " AND NOT EXISTS (SELECT 1 FROM evidence e WHERE e.workspace_id = r.workspace_id AND e.check_id = r.id"
            + " AND e.quote IS NOT NULL)"
            + " AND NOT EXISTS (SELECT 1 FROM finding s WHERE s.workspace_id = r.workspace_id AND s.check_id = r.id"
            + " AND s.statement IS NOT NULL)";

    /** What decides whether each check stands, read after the caller locked it, past the loaded entities. */
    @Query(value = """
        SELECT r.id AS "id",
          (""" + REPLACED + """
          ) AS "replaced",
          (""" + MARKED_INCORRECT + """
          ) AS "markedIncorrect",
          (""" + EMPTIED + """
          ) AS "emptied"
        FROM review_check r WHERE r.workspace_id = :workspaceId AND r.id = ANY(CAST(:ids AS uuid[]))
        """, nativeQuery = true)
    List<HeldState> heldStates(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    interface HeldState {
        UUID getId();

        boolean getReplaced();

        boolean getMarkedIncorrect();

        boolean getEmptied();
    }

    /** Share-locks the checks, and those that sighted the problems, in id order, until the transaction ends. */
    @Query(
            value =
                    "SELECT r.id FROM review_check r WHERE r.workspace_id=:workspaceId AND (r.id=ANY(CAST(:ids AS uuid[]))"
                            + " OR r.id IN (SELECT s.check_id FROM " + ProblemHistory.ROWS
                            + " s WHERE s.workspace_id=:workspaceId"
                            + " AND s.problem_id=ANY(CAST(:problemIds AS uuid[]))))"
                            + " ORDER BY r.id FOR SHARE",
            nativeQuery = true)
    List<UUID> shareWithProblemsInIdOrder(
            @Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids, @Param("problemIds") UUID[] problemIds);

    /** The checks among {@code ids} that no feedback cites, read after the caller locked them. */
    @Query(
            value =
                    "SELECT r.id FROM review_check r WHERE r.workspace_id=:workspaceId AND r.id=ANY(CAST(:ids AS uuid[]))"
                            + " AND NOT EXISTS(SELECT 1 FROM text_source b WHERE b.workspace_id=r.workspace_id"
                            + " AND b.check_id=r.id) ORDER BY r.id",
            nativeQuery = true)
    List<UUID> withoutFeedbackBasis(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    @Modifying
    @Query(value = """
        DELETE FROM review_check r WHERE r.workspace_id=:workspaceId AND r.id=ANY(CAST(:ids AS uuid[])) AND NOT EXISTS(
        SELECT 1 FROM text_source b WHERE b.workspace_id=r.workspace_id AND b.check_id=r.id)
        """, nativeQuery = true)
    int deleteWithoutFeedbackBasis(long workspaceId, UUID[] ids);
}
