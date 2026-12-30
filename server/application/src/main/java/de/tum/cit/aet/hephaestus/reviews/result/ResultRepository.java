package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.EvidenceVersion;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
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

@RawObservationAccess
@NamedInterface(name = "result", propagate = false)
public interface ResultRepository extends JpaRepository<Result, UUID>, ResultQueries {
    @Query(
            value =
                    "SELECT * FROM result WHERE workspace_id=:workspaceId AND review_id=:review AND practice_id=:practice AND item_id=:item ORDER BY id",
            nativeQuery = true)
    List<Result> ofAssignment(long workspaceId, UUID review, long practice, long item);

    @Query(value = """
        SELECT r.* FROM result r JOIN review_item m ON (m.workspace_id,m.review_id,m.practice_id,m.item_id)
          =(r.workspace_id,r.review_id,r.practice_id,r.item_id)
        WHERE r.workspace_id=:workspaceId AND r.review_id=:review AND m.job_id=:job AND m.state='JUDGED'
          AND (m.detail->>'admissionAttempt')::integer <= :attempt ORDER BY r.practice_id,r.item_id,r.id
        """, nativeQuery = true)
    List<Result> ofJob(long workspaceId, UUID review, UUID job, int attempt);

    /**
     * Candidates for the exact item's own trace. A request can have no results, and a result about the reader
     * can come from a review somebody else requested. The trace checks the selected review again.
     */
    @Query(value = """
        SELECT q.id FROM review q
        WHERE q.workspace_id=:workspaceId AND q.item_id=:itemId
          AND ((q.kind='ITEM' AND q.origin='REQUEST' AND q.requested_by_id=:account AND\s""" + BoardAudience.REVIEW_Q + """
            )
            OR EXISTS (SELECT 1 FROM result r WHERE r.workspace_id=q.workspace_id AND r.review_id=q.id
              AND r.item_id=:itemId AND r.about_account_id=:account AND\s""" + BoardAudience.RESULT + """
            ))
        ORDER BY q.created_at DESC,q.id DESC LIMIT 1
        """, nativeQuery = true)
    Optional<UUID> latestOwnTraceId(long workspaceId, long itemId, long account);

    @Query(value = """
        SELECT r.* FROM result r
        WHERE r.workspace_id=:workspaceId AND r.item_id=:itemId AND r.about_account_id=:account
        AND r.practice_id=ANY(CAST(:enabled AS bigint[]))
        AND r.review_id=:reviewId
        AND\s""" + BoardAudience.RESULT + """
        ORDER BY r.recorded_at,r.id
        """, nativeQuery = true)
    List<Result> ownItemAnswers(long workspaceId, UUID reviewId, long itemId, long account, Long[] enabled);

    /** All of the reader's results of the latest completed item review per item, in one batch. */
    @Query(value = """
        SELECT ranked.id FROM (
          SELECT r.id, dense_rank() OVER (PARTITION BY r.item_id ORDER BY v.ordered_at DESC, v.id DESC) AS position
          FROM result r JOIN review v ON (v.workspace_id,v.id,v.item_id)=(r.workspace_id,r.review_id,r.item_id)
          WHERE r.workspace_id=:workspaceId AND r.item_id IN (:items) AND r.about_account_id=:reader
            AND v.kind='ITEM' AND v.status='COMPLETE' AND\s""" + BoardAudience.RESULT + ") ranked WHERE ranked.position=1", nativeQuery = true)
    List<UUID> latestOwnActivityResults(long workspaceId, long reader, Collection<Long> items);

    /** Select a whole operational review, including any result whose subject is absent or different. */
    @Query(value = """
        WITH latest AS (
          SELECT DISTINCT ON (v.item_id) v.id, v.item_id FROM review v
          WHERE v.workspace_id=:workspaceId AND v.item_id IN (:items)
            AND v.kind='ITEM' AND v.status='COMPLETE' AND v.audience='OPERATIONAL'
            AND EXISTS (SELECT 1 FROM result subject WHERE subject.workspace_id=:workspaceId
              AND subject.review_id=v.id AND subject.item_id=v.item_id AND subject.about_account_id<>:reader)
          ORDER BY v.item_id, v.ordered_at DESC, v.id DESC
        )
        SELECT r.* FROM result r JOIN latest v ON v.id=r.review_id AND v.item_id=r.item_id
        WHERE r.workspace_id=:workspaceId AND\s""" + BoardAudience.STAFF_RESULT, nativeQuery = true)
    List<Result> latestStaffActivityResults(long workspaceId, long reader, Collection<Long> items);

    /** Whether the developer has a result in (after, through] that today's readers show. */
    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM result r WHERE r.workspace_id=:workspaceId AND r.about_account_id=:developerId
          AND r.recorded_at>:after AND r.recorded_at<=:through AND\s""" + BoardAudience.RESULT + ")", nativeQuery = true)
    boolean existsShownOfDeveloperBetween(
            @Param("workspaceId") long workspaceId,
            @Param("developerId") long developerId,
            @Param("after") Instant after,
            @Param("through") Instant through);

    // Partly delivered feedback counts: the developer saw the copy that appeared, as their own pages show it.
    @Query(value = """
        SELECT DISTINCT ON (b.result_id) b.result_id AS resultId,f.body FROM text_source b JOIN feedback f
          ON f.id=b.feedback_id AND f.workspace_id=b.workspace_id
        WHERE b.workspace_id=:workspaceId AND b.result_id IN (:ids)
          AND (f.state='DELIVERED' OR (f.state IN ('FAILED','UNCONFIRMED') AND f.delivered_at IS NOT NULL))
          AND f.destination IN ('ON_WORK','CONVERSATION') AND f.body IS NOT NULL
          AND NOT COALESCE((SELECT d.action='WITHDRAW' FROM feedback_decision d WHERE d.workspace_id=f.workspace_id AND d.feedback_id=f.id AND d.action IN ('WITHDRAW','RESTORE') ORDER BY d.decided_at DESC,d.id::text DESC LIMIT 1),false)
        ORDER BY b.result_id,f.delivered_at DESC,f.id::text DESC
        """, nativeQuery = true)
    List<DeliveredGuidance> deliveredGuidance(long workspaceId, Collection<UUID> ids);

    interface DeliveredGuidance {
        UUID getResultId();

        String getBody();
    }

    /** The results about these items, without those of migrated history. */
    @Query(
            "SELECT r.id FROM Result r WHERE r.workspaceId = :workspaceId AND r.itemId IN :itemIds AND r.evidenceVersion <> "
                    + EvidenceVersion.MIGRATED)
    List<UUID> findIdsOfItems(@Param("workspaceId") long workspaceId, @Param("itemIds") Collection<Long> itemIds);

    /** The ones among {@code ids} that are still stored. */
    @Query("SELECT r.id FROM Result r WHERE r.workspaceId = :workspaceId AND r.id IN :ids")
    List<UUID> findStoredIds(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    /** The ones among {@code ids} that are stored with their words: a person's erasure clears migrated history. */
    @Query(
            value =
                    "SELECT id FROM result WHERE workspace_id = :workspaceId AND id = ANY(:ids) AND evidence_version <> "
                            + EvidenceVersion.MIGRATED,
            nativeQuery = true)
    Set<UUID> findIdsWithWords(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /**
     * Results recorded before {@code cutoff} that no feedback cites and no running review reads.
     */
    @Query(value = """
        SELECT r.id FROM result r WHERE r.workspace_id=:workspaceId AND r.recorded_at<=:cutoff
        AND NOT EXISTS(SELECT 1 FROM text_source b WHERE b.workspace_id=r.workspace_id AND b.result_id=r.id)
        AND NOT EXISTS(SELECT 1 FROM review_item i JOIN review v ON v.id=i.review_id AND v.workspace_id=i.workspace_id WHERE i.workspace_id=r.workspace_id AND i.review_id=r.review_id AND i.practice_id=r.practice_id AND i.item_id=r.item_id AND v.completed_at IS NULL)
        ORDER BY r.id::text LIMIT :limit
        """, nativeQuery = true)
    List<UUID> expiredUnreferencedIds(long workspaceId, Instant cutoff, int limit);

    /** What the facts of a result leave out and a standing needs. */
    interface StandingDetail {
        UUID getId();

        @Nullable
        String getWorkflowKey();

        boolean getMarkedIncorrect();

        @Nullable
        String getSeverity();
    }

    // Each read of results names its audience. The rows that reach this read passed the same fragment before.
    @Query(
            value = "SELECT r.id AS id, r.workflow_key AS \"workflowKey\", " + MARKED_INCORRECT
                    + " AS \"markedIncorrect\", " + SEVERITY + " AS severity FROM result r"
                    + " WHERE r.workspace_id = :workspaceId AND r.id = ANY(CAST(:ids AS uuid[])) AND "
                    + BoardAudience.RESULT,
            nativeQuery = true)
    List<StandingDetail> findStandingDetails(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /** The ones among {@code ids} that a newer result replaced. */
    @Query(
            value =
                    "SELECT r.id FROM result r WHERE r.workspace_id = :workspaceId AND r.id = ANY(CAST(:ids AS uuid[])) AND "
                            + REPLACED,
            nativeQuery = true)
    List<UUID> findReplacedIds(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /** The ones among {@code ids} that a result recorded by {@code at} replaced. */
    @Query(
            value =
                    "SELECT r.id FROM result r WHERE r.workspace_id = :workspaceId AND r.id = ANY(CAST(:ids AS uuid[])) AND "
                            + REPLACED_BY_THEN,
            nativeQuery = true)
    List<UUID> findReplacedIdsAt(
            @Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids, @Param("at") Instant at);

    /** The developer's newest result that today's routes show. */
    @Query(value = """
        SELECT r.* FROM result r WHERE r.workspace_id=:workspaceId AND r.about_account_id=:developerId AND\s""" + BoardAudience.RESULT + """
        ORDER BY r.recorded_at DESC, r.id DESC LIMIT 1
        """, nativeQuery = true)
    Optional<Result> findLatestShownOfDeveloper(
            @Param("workspaceId") long workspaceId, @Param("developerId") long developerId);

    Optional<Result> findByIdAndWorkspaceId(UUID id, long workspaceId);

    /** A result by id, as today's routes show it: a board review's result reads as unknown. */
    @Query(value = """
        SELECT r.* FROM result r WHERE r.id=:id AND r.workspace_id=:workspaceId AND\s""" + BoardAudience.RESULT, nativeQuery = true)
    Optional<Result> findShown(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** A finding visible in Practice reviews. Only operational results qualify. */
    @Query(value = """
        SELECT r.* FROM result r WHERE r.id=:id AND r.workspace_id=:workspaceId AND\s""" + BoardAudience.STAFF_RESULT, nativeQuery = true)
    Optional<Result> findForStaff(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** The ids among {@code ids} that {@link #findForStaff} finds. */
    @Query(value = """
        SELECT r.id FROM result r WHERE r.workspace_id=:workspaceId AND r.id=ANY(CAST(:ids AS uuid[])) AND\s""" + BoardAudience.STAFF_RESULT, nativeQuery = true)
    List<UUID> findIdsForStaff(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    List<Result> findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(long workspaceId, UUID reviewId);

    /** Whom the review's Not met results are about. A result can name nobody. */
    @Query(value = """
        SELECT r.about_account_id FROM result r
        WHERE r.workspace_id = :workspaceId AND r.review_id = :reviewId AND r.outcome = 'NOT_MET'
          AND r.about_account_id IS NOT NULL
        """, nativeQuery = true)
    List<Long> findPeopleOfNotMet(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /** The item's results that {@link #findForStaff} finds, newest first. */
    @Query(value = """
        SELECT r.* FROM result r WHERE r.workspace_id=:workspaceId AND r.item_id=:itemId AND\s""" + BoardAudience.STAFF_RESULT + """
         ORDER BY r.recorded_at DESC, r.id DESC
        """, nativeQuery = true)
    List<Result> findOfItemForStaff(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /**
     * What holds now for one item, practice and subject: the newest result of each workflow. A result that is marked
     * incorrect or of migrated history says nothing about now.
     */
    @Query(
            value = """
        SELECT r.* FROM result r
        WHERE r.workspace_id=:workspaceId AND r.item_id=:itemId AND r.practice_id=:practiceId
          AND r.about_account_id IS NOT DISTINCT FROM :aboutAccountId
          AND r.about_role IS NOT DISTINCT FROM CAST(:aboutRole AS varchar)
          AND r.evidence_version <>\s""" + EvidenceVersion.MIGRATED + " AND NOT " + MARKED_INCORRECT + " AND NOT " + REPLACED
                    + " ORDER BY r.recorded_at DESC, r.id",
            nativeQuery = true)
    List<Result> findHolding(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("practiceId") long practiceId,
            @Param("aboutAccountId") @Nullable Long aboutAccountId,
            @Param("aboutRole") @Nullable String aboutRole);

    /** The ones among {@code ids} that carry an active Incorrect mark. */
    @Query(
            value =
                    "SELECT r.id FROM result r WHERE r.workspace_id = :workspaceId AND r.id = ANY(CAST(:ids AS uuid[])) AND "
                            + MARKED_INCORRECT,
            nativeQuery = true)
    List<UUID> findMarkedIncorrectIds(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /** The results of the item that no newer result replaced. */
    @Query(
            value = "SELECT r.* FROM result r WHERE r.workspace_id=:workspaceId AND r.item_id=:itemId AND NOT "
                    + REPLACED,
            nativeQuery = true)
    List<Result> findNewestOfItem(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** The newest results about the work itself of {@code itemIds}: none of a board review. */
    @Query(value = """
        SELECT r.* FROM result r
        WHERE r.workspace_id=:workspaceId AND r.item_id IN (:itemIds) AND NOT\s""" + REPLACED + """
          AND r.about_account_id IS NULL AND\s""" + BoardAudience.RESULT, nativeQuery = true)
    List<Result> findNewestAboutWork(
            @Param("workspaceId") long workspaceId, @Param("itemIds") Collection<Long> itemIds);

    List<Result> findByWorkspaceIdAndIdIn(long workspaceId, Collection<UUID> ids);

    /** The results of {@code ids} that today's readers show: none of a board review. */
    @Query(value = """
        SELECT r.* FROM result r WHERE r.workspace_id=:workspaceId AND r.id IN (:ids) AND\s""" + BoardAudience.RESULT, nativeQuery = true)
    List<Result> findShownIn(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    /** The results that a feedback rests on. */
    @Query(value = """
        SELECT r.* FROM result r WHERE r.workspace_id = :workspaceId AND r.id IN (
          SELECT b.result_id FROM text_source b WHERE b.workspace_id = :workspaceId AND b.feedback_id = :feedbackId)
        """, nativeQuery = true)
    List<Result> findBasisOfFeedback(@Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId);

    /**
     * The later results that can close feedback on these practices: not replaced by a newer one, not migrated
     * history, and from a review that the work itself occasioned. {@code OpportunityBundler.opportunities} drops every other result, and checking one
     * reads the work behind it, so the query leaves them out.
     */
    @Transactional
    @Query(
            value = """
        SELECT r.* FROM result r JOIN review v ON v.workspace_id = r.workspace_id AND v.id = r.review_id
        WHERE r.workspace_id = :workspaceId AND r.about_account_id = ANY(:developerIds)
           AND r.practice_id = ANY(:practiceIds) AND r.recorded_at > :from AND r.recorded_at < :to
           AND NOT\s""" + REPLACED + """
           AND v.origin NOT IN ('REQUEST','BACKFILL') AND\s""" + BoardAudience.REVIEW_V + """
           AND r.evidence_version <>""" + " " + EvidenceVersion.MIGRATED
                    + " ORDER BY r.recorded_at, r.id",
            nativeQuery = true)
    List<Result> findLaterOpportunities(
            @Param("workspaceId") long workspaceId,
            @Param("developerIds") Long[] developerIds,
            @Param("practiceIds") Long[] practiceIds,
            @Param("from") Instant from,
            @Param("to") Instant to);

    /** The results of a board review whose feedback the mentor writes. */
    @Query(value = """
        SELECT r.* FROM result r
          JOIN review v ON v.id = r.review_id AND v.workspace_id = r.workspace_id
        WHERE r.workspace_id = :workspaceId AND r.item_id = :itemId AND r.review_id = :reviewId
          AND r.about_account_id IS NULL AND v.audience = 'BOARD' AND v.feedback_producer = 'BOARD' AND v.kind = 'ITEM'
        ORDER BY r.recorded_at, r.id
        """, nativeQuery = true)
    List<Result> findOfBoardReview(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("reviewId") UUID reviewId);

    String MARKED_INCORRECT = "EXISTS (SELECT 1 FROM result_mark m WHERE m.workspace_id = r.workspace_id"
            + " AND m.result_id = r.id AND m.kind = 'INCORRECT' AND m.removed_at IS NULL)";

    /** The rank of the worst problem that result {@code r} saw, from 0 for critical; null when it saw none. */
    String SEVERITY_RANK = "(SELECT min(CASE worst.severity WHEN 'CRITICAL' THEN 0 WHEN 'MAJOR' THEN 1"
            + " WHEN 'MINOR' THEN 2 WHEN 'TRIVIAL' THEN 3 END) FROM sighting worst"
            + " WHERE worst.workspace_id = r.workspace_id AND worst.result_id = r.id AND worst.seen)";

    /** The severity of result {@code r}: that of the worst problem that it saw. Nothing stores it. */
    String SEVERITY = "(CASE " + SEVERITY_RANK
            + " WHEN 0 THEN 'CRITICAL' WHEN 1 THEN 'MAJOR' WHEN 2 THEN 'MINOR' WHEN 3 THEN 'TRIVIAL' END)";

    /** The results {@code n} that replace result {@code r}: the rule of {@link #REPLACED}, for each of its reads. */
    String REPLACERS = " FROM result n"
            + " JOIN review nv ON nv.id = n.review_id AND nv.workspace_id = n.workspace_id"
            + " JOIN review ov ON ov.id = r.review_id AND ov.workspace_id = r.workspace_id"
            + " WHERE n.workspace_id = r.workspace_id AND n.item_id = r.item_id AND n.practice_id = r.practice_id"
            + " AND n.about_account_id IS NOT DISTINCT FROM r.about_account_id"
            + " AND n.about_role IS NOT DISTINCT FROM r.about_role"
            + " AND (n.workflow_key IS NOT DISTINCT FROM r.workflow_key OR n.workflow_key IS NULL"
            + " OR r.workflow_key IS NULL)"
            + " AND n.id <> r.id"
            + " AND NOT EXISTS (SELECT 1 FROM result_mark nm WHERE nm.workspace_id = n.workspace_id"
            + " AND nm.result_id = n.id AND nm.kind = 'INCORRECT' AND nm.removed_at IS NULL)"
            + " AND (nv.ordered_at, n.recorded_at, nv.id::text, n.id::text)"
            + " > (ov.ordered_at, r.recorded_at, ov.id::text, r.id::text)";

    /**
     * Result {@code r} no longer says what holds, because a newer result of its item, practice and subject does: one of
     * the same workflow, or any when one of the two names no workflow, as each result of a release before the runs.
     * The order is that of {@code ReviewOrder}, and then of the ids: one review can hold two results about one person
     * after an account claim. A result that is marked incorrect replaces nothing, so removing a mark
     * changes every read at once.
     */
    String REPLACED = "EXISTS (SELECT 1" + REPLACERS + ")";

    /** As {@link #REPLACED}, by a result that was recorded by {@code :at}: what was true at that time. */
    String REPLACED_BY_THEN = "EXISTS (SELECT 1" + REPLACERS + " AND n.recorded_at <= :at)";

    /**
     * When result {@code r} stopped to say what holds: when the first result that replaces it was recorded, or when
     * {@code r} itself was, if that was later. Null while nothing replaces it. Nothing stores it.
     */
    String REPLACED_AT = "(SELECT min(GREATEST(r.recorded_at, n.recorded_at))" + REPLACERS + ")";

    /** When review {@code v} recorded its first result. Nothing stores it. */
    String FIRST_RESULT_AT = "(SELECT min(first.recorded_at) FROM result first"
            + " WHERE first.workspace_id = v.workspace_id AND first.review_id = v.id)";

    /**
     * The latest review of the board whose feedback the mentor writes and that recorded its first result before
     * {@code reviewId} did. A review without such feedback in between is skipped.
     */
    @Query(value = """
        WITH sealed AS (
          SELECT v.id, v.audience, v.feedback_producer, v.kind,\s""" + FIRST_RESULT_AT + """
           AS sealed_at
          FROM review v WHERE v.workspace_id = :workspaceId AND v.item_id = :itemId)
        SELECT v.id AS id, v.sealed_at AS sealedAt FROM sealed c JOIN sealed v ON v.id <> c.id
        WHERE c.id = :reviewId AND c.sealed_at IS NOT NULL
          AND v.audience = 'BOARD' AND v.feedback_producer = 'BOARD' AND v.kind = 'ITEM'
          AND v.sealed_at < c.sealed_at
        ORDER BY v.sealed_at DESC, v.id DESC
        LIMIT 1
        """, nativeQuery = true)
    Optional<SealedReview> findPreviousBoardReview(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("reviewId") UUID reviewId);

    /**
     * When the board review recorded its first result; empty when it recorded none, or when the mentor writes no
     * feedback for it.
     */
    @Query(value = "SELECT " + FIRST_RESULT_AT + """
         FROM review v
        WHERE v.workspace_id = :workspaceId AND v.item_id = :itemId AND v.id = :reviewId
          AND v.audience = 'BOARD' AND v.feedback_producer = 'BOARD' AND v.kind = 'ITEM'
          AND EXISTS (SELECT 1 FROM result r WHERE r.workspace_id = v.workspace_id AND r.review_id = v.id)
        """, nativeQuery = true)
    Optional<Instant> findBoardReviewSeal(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("reviewId") UUID reviewId);

    interface SealedReview {
        UUID getId();

        Instant getSealedAt();
    }

    /** A result never changes, so Hibernate refuses a lock mode for it. The statement takes the lock. */
    @Query(value = "SELECT r.* FROM result r WHERE r.id=:id AND r.workspace_id=:workspaceId FOR UPDATE", nativeQuery = true)
    Optional<Result> lockByIdAndWorkspaceId(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** Locks the results in id order, the order every deletion of results takes them in. */
    @Query(
            value = "SELECT r.id FROM result r WHERE r.workspace_id=:workspaceId AND r.id=ANY(CAST(:ids AS uuid[]))"
                    + " ORDER BY r.id FOR UPDATE",
            nativeQuery = true)
    List<UUID> lockInIdOrder(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /**
     * Share-locks the results in id order, until the transaction ends. A mark takes {@code FOR NO KEY UPDATE}, which
     * waits for this lock and not for {@code FOR KEY SHARE}.
     */
    @Query(
            value = "SELECT r.id FROM result r WHERE r.workspace_id=:workspaceId AND r.id=ANY(CAST(:ids AS uuid[]))"
                    + " ORDER BY r.id FOR SHARE",
            nativeQuery = true)
    List<UUID> shareInIdOrder(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /** A migrated result {@code r} that holds no text any more: neither its own words nor the text of a quote. */
    String EMPTIED = "r.evidence_version = " + EvidenceVersion.MIGRATED
            + " AND coalesce(r.summary, '" + EvidenceVersion.CLEARED_SUMMARY + "') = '"
            + EvidenceVersion.CLEARED_SUMMARY + "'"
            + " AND r.explanation IS NULL AND r.example_note IS NULL AND r.facts IS NULL AND r.warrants IS NULL"
            + " AND NOT EXISTS (SELECT 1 FROM evidence e WHERE e.workspace_id = r.workspace_id AND e.result_id = r.id"
            + " AND e.quote IS NOT NULL)"
            + " AND NOT EXISTS (SELECT 1 FROM sighting s WHERE s.workspace_id = r.workspace_id AND s.result_id = r.id"
            + " AND s.statement IS NOT NULL)";

    /** What decides whether each result stands, read after the caller locked it, past the loaded entities. */
    @Query(value = """
        SELECT r.id AS "id",
          (""" + REPLACED + """
          ) AS "replaced",
          (""" + MARKED_INCORRECT + """
          ) AS "markedIncorrect",
          (""" + EMPTIED + """
          ) AS "emptied"
        FROM result r WHERE r.workspace_id = :workspaceId AND r.id = ANY(CAST(:ids AS uuid[]))
        """, nativeQuery = true)
    List<HeldState> heldStates(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    interface HeldState {
        UUID getId();

        boolean getReplaced();

        boolean getMarkedIncorrect();

        boolean getEmptied();
    }

    /** Share-locks the results, and those that sighted the problems, in id order, until the transaction ends. */
    @Query(
            value = "SELECT r.id FROM result r WHERE r.workspace_id=:workspaceId AND (r.id=ANY(CAST(:ids AS uuid[]))"
                    + " OR r.id IN (SELECT s.result_id FROM sighting s WHERE s.workspace_id=:workspaceId"
                    + " AND s.problem_id=ANY(CAST(:problemIds AS uuid[]))))"
                    + " ORDER BY r.id FOR SHARE",
            nativeQuery = true)
    List<UUID> shareWithProblemsInIdOrder(
            @Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids, @Param("problemIds") UUID[] problemIds);

    /** The results among {@code ids} that no feedback cites, read after the caller locked them. */
    @Query(
            value = "SELECT r.id FROM result r WHERE r.workspace_id=:workspaceId AND r.id=ANY(CAST(:ids AS uuid[]))"
                    + " AND NOT EXISTS(SELECT 1 FROM text_source b WHERE b.workspace_id=r.workspace_id"
                    + " AND b.result_id=r.id) ORDER BY r.id",
            nativeQuery = true)
    List<UUID> withoutFeedbackBasis(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    @Modifying
    @Query(value = """
        DELETE FROM result r WHERE r.workspace_id=:workspaceId AND r.id=ANY(CAST(:ids AS uuid[])) AND NOT EXISTS(
        SELECT 1 FROM text_source b WHERE b.workspace_id=r.workspace_id AND b.result_id=r.id)
        """, nativeQuery = true)
    int deleteWithoutFeedbackBasis(long workspaceId, UUID[] ids);

    /** Paths to look up before admission. A later quote at an unselected path cannot prove that a problem is gone. */
    @Query(value = """
        SELECT DISTINCT e.path
        FROM result r JOIN evidence e ON e.result_id=r.id AND e.workspace_id=r.workspace_id
        WHERE r.workspace_id=:workspaceId AND r.item_id=:itemId AND r.practice_id=:practiceId
          AND e.problem_id IS NOT NULL AND e.path IS NOT NULL
        """, nativeQuery = true)
    Set<String> earlierProblemPaths(long workspaceId, long itemId, long practiceId);
}
