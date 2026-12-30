package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReviewItemRepository extends JpaRepository<ReviewItem, ReviewItem.Id> {
    /**
     * Whether an item {@code m} of the review {@code r} still waits for a run. A run dates the item when it closes the
     * last person of its practice, so an item with one saved result can still wait. The item of an earlier release has
     * the job that worked on it, and that job closed it with its state.
     */
    String OPEN = "(m.attempted_at IS NULL AND (m.state='LISTED'"
            + " OR m.job_id IS NULL AND m.state<>'WITHHELD' AND r.completed_at IS NULL))";

    /** Whether a run took up the item. The end of a review also dates the items of a review that never started. */
    String TAKEN_UP = "(m.job_id IS NOT NULL OR m.attempted_at IS NOT NULL AND r.checks->>'startedAt' IS NOT NULL)";

    /**
     * Whether a practice ended after a run took it up, over that practice's items in one review. The progress of a
     * review and the state of each practice read this one rule.
     */
    String ENDED = "(COUNT(*) FILTER(WHERE " + OPEN + ")=0 AND COUNT(*) FILTER(WHERE " + TAKEN_UP + ")>0)";

    /** The items of one review by state and recorded reason, which only a withheld item has. */
    @Query(value = """
        SELECT state,reason,COUNT(*) AS items FROM review_item WHERE workspace_id=:ws AND review_id=:id
        GROUP BY state,reason
        """, nativeQuery = true)
    List<ItemEndState> endStates(long ws, UUID id);

    @Modifying
    @Query(value = """
        INSERT INTO review_person(workspace_id,review_id,account_id,role)
        SELECT :workspaceId,:reviewId,a.account,a.role
        FROM unnest(CAST(:roles AS varchar[]),CAST(:accounts AS bigint[])) a(role,account)
        ON CONFLICT DO NOTHING
        """, nativeQuery = true)
    void freezePeople(long workspaceId, UUID reviewId, String[] roles, Long[] accounts);

    String PEOPLE = """
        FROM review_practice p JOIN LATERAL public.review_people(p.workspace_id,p.review_id) a ON a.role=p.about
        """;

    interface Holder {
        UUID getReviewId();

        long getPracticeId();

        long getAccountId();
    }

    @Query(
            value = "SELECT p.review_id AS reviewId,p.practice_id AS practiceId,a.account_id AS accountId " + PEOPLE
                    + " WHERE p.workspace_id=:workspaceId AND p.review_id IN (:ids) ORDER BY a.account_id",
            nativeQuery = true)
    List<Holder> holders(long workspaceId, Collection<UUID> ids);

    @Query(value = "SELECT DISTINCT a.account_id " + PEOPLE + """
        JOIN review_item m ON m.workspace_id=p.workspace_id AND m.review_id=p.review_id AND m.practice_id=p.practice_id
        WHERE p.workspace_id=:workspaceId AND p.review_id=:reviewId
          AND (m.job_id IS NOT NULL OR m.state<>'WITHHELD' OR m.attempted_at IS NOT NULL)
        """, nativeQuery = true)
    List<Long> people(long workspaceId, UUID reviewId);

    /** A recorded observation also names its person when the original assignment did not. */
    String OWN_PRACTICES = """
        FROM (
          SELECT review_id,item_id,practice_id FROM result WHERE workspace_id=:workspaceId AND about_account_id=:account
          UNION ALL
          SELECT m.review_id,m.item_id,m.practice_id
        """ + PEOPLE + """
          JOIN review_item m ON m.workspace_id=p.workspace_id AND m.review_id=p.review_id AND m.practice_id=p.practice_id
          WHERE p.workspace_id=:workspaceId AND a.account_id=:account
        ) links JOIN review q ON q.id=links.review_id AND q.workspace_id=:workspaceId AND q.item_id=links.item_id
        WHERE q.kind='ITEM' AND\s""" + BoardAudience.REVIEW_Q;

    @Query(
            value = "SELECT DISTINCT links.practice_id " + OWN_PRACTICES + " AND q.id=:reviewId AND q.item_id=:itemId",
            nativeQuery = true)
    List<Long> practicesNaming(long workspaceId, UUID reviewId, long itemId, long account);

    @Query(value = "SELECT DISTINCT links.practice_id " + OWN_PRACTICES, nativeQuery = true)
    List<Long> practicesNamingPerson(long workspaceId, long account);

    /** A request for someone else's work gives a receipt, but does not make the work the requester's. */
    @Query(
            value = "SELECT DISTINCT q.id AS reviewId,q.item_id AS itemId,q.status,q.created_at AS createdAt "
                    + OWN_PRACTICES + """
                     AND links.practice_id=ANY(CAST(:enabled AS bigint[]))
                     AND (q.created_at,q.id)<(:before,:beforeId)
                     ORDER BY q.created_at DESC,q.id DESC LIMIT :limit
                    """,
            nativeQuery = true)
    List<OwnItem> ownItems(long workspaceId, long account, Long[] enabled, Instant before, UUID beforeId, int limit);

    interface OwnItem {
        UUID getReviewId();

        long getItemId();

        String getStatus();

        Instant getCreatedAt();
    }

    interface ItemEndState {
        String getState();

        @Nullable
        String getReason();

        long getItems();
    }

    /** The item counts of each review on the page, per practice, in one read. */
    @Query(value = """
        SELECT m.review_id AS reviewId,m.practice_id AS practiceId,COUNT(*) AS listed,
          COUNT(*) FILTER(WHERE m.state='JUDGED') AS reviewed,
          COUNT(*) FILTER(WHERE m.state='WITHHELD') AS withheld,
          COUNT(*) FILTER(WHERE\s""" + OPEN + ") AS pending," + ENDED + """
          AS ended FROM review_item m JOIN review r ON r.workspace_id=m.workspace_id AND r.id=m.review_id
        WHERE m.workspace_id=:ws AND m.review_id IN (:ids) GROUP BY m.review_id,m.practice_id
        """, nativeQuery = true)
    List<ReviewPracticeCounts> practiceCounts(long ws, Collection<UUID> ids);

    /**
     * Each item review's practices that its attempts work on, how many of them an attempt ended, and how its items
     * stand. {@link #ENDED} says when an attempt ended a practice.
     * A practice decided at creation, such as one withheld for readiness, is not counted. A review that ended before its
     * start counts nothing.
     */
    @Query(value = """
        SELECT q.id AS reviewId,
          COUNT(*) FILTER(WHERE p.unsettled>0 OR p.ended) AS practices,
          COUNT(*) FILTER(WHERE p.ended) AS ended,
          COALESCE(SUM(p.unsettled),0) AS unsettled,
          COALESCE(SUM(p.checked),0) AS checked,
          COALESCE(SUM(p.withheld),0) AS withheld
        FROM review q LEFT JOIN (
          SELECT m.review_id,COUNT(*) FILTER(WHERE\s""" + OPEN + """
            ) AS unsettled,
            COUNT(*) FILTER(WHERE m.state IN ('JUDGED','TRIED')) AS checked,
            COUNT(*) FILTER(WHERE m.state='WITHHELD') AS withheld,
        """ + ENDED + """
            AS ended
          FROM review_item m JOIN review r ON r.workspace_id=m.workspace_id AND r.id=m.review_id
          WHERE m.workspace_id=:ws AND m.review_id IN (:ids)
          GROUP BY m.review_id,m.practice_id) p ON p.review_id=q.id
        WHERE q.workspace_id=:ws AND q.id IN (:ids)
        GROUP BY q.id
        """, nativeQuery = true)
    List<ReviewProgressCounts> progress(long ws, Collection<UUID> ids);

    interface ReviewProgressCounts {
        UUID getReviewId();

        long getPractices();

        long getEnded();

        long getUnsettled();

        long getChecked();

        long getWithheld();
    }

    /**
     * Each practice of the given reviews whose run produced candidates and kept none, because admission refused them,
     * with the reason of one refusal. Closure ends such a practice done and stores no reason
     * ({@link ReviewClosure}); a reader shows this reason in its place. It is read from the membership, so an erasure
     * that removes the membership removes the reason with it.
     */
    @Query(value = """
        SELECT review_id AS reviewId,practice_id AS practiceId,
          MIN(reason) FILTER(WHERE state='WITHHELD' AND reason IN (:refusals)) AS reason
        FROM review_item WHERE workspace_id=:ws AND review_id IN (:ids)
          AND (CAST(:item AS bigint) IS NULL OR item_id=:item)
        GROUP BY review_id,practice_id
        HAVING COUNT(*) FILTER(WHERE state IN ('JUDGED','TRIED'))=0
          AND COUNT(*) FILTER(WHERE state='WITHHELD' AND reason IN (:refusals))>0
        """, nativeQuery = true)
    List<PracticeRefusal> candidateRefusals(
            long ws, Collection<UUID> ids, @Nullable Long item, Collection<String> refusals);

    default Map<UUID, Map<Long, String>> candidateRefusals(long ws, Collection<UUID> ids, @Nullable Long item) {
        if (ids.isEmpty()) return Map.of();
        var byReview = new HashMap<UUID, Map<Long, String>>();
        candidateRefusals(ws, ids, item, CandidateRefusal.wireValues())
                .forEach(row -> byReview.computeIfAbsent(row.getReviewId(), ignored -> new HashMap<>())
                        .put(row.getPracticeId(), row.getReason()));
        return byReview;
    }

    interface PracticeRefusal {
        UUID getReviewId();

        long getPracticeId();

        String getReason();
    }

    interface ReviewPracticeCounts extends PracticeCounts {
        UUID getReviewId();
    }

    interface PracticeCounts {
        long getPracticeId();

        long getListed();

        long getReviewed();

        long getWithheld();

        long getPending();

        /** Whether an attempt ended the practice ({@link ReviewItemRepository#ENDED}). */
        boolean getEnded();
    }

    @Query(value = """
        SELECT count(DISTINCT person)>1 FROM (
          SELECT account_id AS person FROM public.review_people(:workspaceId,:reviewId)
          UNION ALL SELECT about_account_id FROM result WHERE workspace_id=:workspaceId AND review_id=:reviewId
        ) people
        """, nativeQuery = true)
    boolean multiplePeople(long workspaceId, UUID reviewId);

    @Query(value = """
        SELECT COUNT(*) AS listed,COUNT(*) FILTER(WHERE state='JUDGED') AS judged,
        COUNT(*) FILTER(WHERE state='WITHHELD') AS withheld
        FROM review_item WHERE workspace_id=:workspaceId AND review_id=:reviewId
        """, nativeQuery = true)
    StateCounts stateCounts(long workspaceId, UUID reviewId);

    interface StateCounts {
        long getListed();

        long getJudged();

        long getWithheld();
    }

    @Query(value = """
        SELECT m.practice_id FROM review_item m JOIN review q ON q.id=m.review_id AND
        q.workspace_id=m.workspace_id JOIN review_practice p ON p.review_id=m.review_id AND
        p.workspace_id=m.workspace_id AND p.practice_id=m.practice_id
        LEFT JOIN LATERAL (
          SELECT BOOL_OR(r.revision=m.item_version AND r.practice_version_id=p.practice_version_id
            AND NOT\s""" + ResultRepository.REPLACED + """
            ) AS has_current,
            MAX(r.recorded_at) AS last_verdict
          FROM result r WHERE r.workspace_id=m.workspace_id AND r.item_id=m.item_id
            AND r.practice_id=m.practice_id
            AND (r.about_account_id IS NULL OR EXISTS (SELECT 1 FROM public.review_people(m.workspace_id,m.review_id) a
                WHERE a.role=p.about AND a.account_id=r.about_account_id))
        ) history ON true WHERE m.workspace_id=:workspaceId
        AND m.review_id=:reviewId AND m.item_id=:itemId AND m.state='LISTED' AND p.status IN ('QUEUED','READY')
        AND q.status IN ('QUEUED','RUNNING') AND NOT
        q.cancel_requested
        ORDER BY COALESCE(history.has_current,false),history.last_verdict ASC NULLS FIRST,m.practice_id
        """, nativeQuery = true)
    List<Long> executablePracticeIds(long workspaceId, UUID reviewId, long itemId);

    /**
     * The practices that a queued or running review of the item still has to check, with that review. A
     * saved result stands at once, so a later occasion need not wait for its review to end.
     */
    @Query(value = """
        SELECT m.practice_id AS practiceId, r.id AS reviewId, r.status AS status, r.origin AS origin,
        CAST(r.checks->>'startedAt' AS timestamptz) AS startedAt FROM review_item m
        JOIN review r ON r.id=m.review_id AND r.workspace_id=m.workspace_id WHERE m.workspace_id=:workspaceId
        AND m.item_id=:itemId AND m.state='LISTED' AND r.kind='ITEM'
        AND r.status IN ('QUEUED','RUNNING')
        """, nativeQuery = true)
    List<ListedPractice> listedPractices(long workspaceId, long itemId);

    interface ListedPractice {
        long getPracticeId();

        UUID getReviewId();

        String getStatus();

        String getOrigin();

        /** When the review started running; null while it is queued. */
        @Nullable
        Instant getStartedAt();
    }

    /** A practice that a review of an item left unmeasured, and when that review was asked for. */
    interface OwedPractice {
        long getPracticeId();

        Instant getAskedAt();
    }

    /**
     * Practices whose newest review of the item withheld them for one of {@code reasons}. An ordinary cancellation leaves
     * the previous decision in force. Erasure and an administrator's stop end the obligation, even when the item
     * records only CANCELLED. A practice that an older review handed
     * over as {@code REPLACED} stays owed when {@code reasons} carry {@code REPLACED} and the review that took it over
     * withheld it for a failure, or in an earlier version because the review settings changed: that review never measured it, and those
     * reasons are not carried on their own. A failure is any reason outside {@code deliberate}.
     */
    @Query(value = """
        SELECT ranked.practice_id AS practiceId, ranked.created_at AS askedAt FROM (
          SELECT m.practice_id, m.state, m.reason, r.created_at,
                 row_number() OVER newest AS newest_rank,
                 lead(m.state) OVER newest AS before_state, lead(m.reason) OVER newest AS before_reason
          FROM review_item m JOIN review r ON r.id=m.review_id AND r.workspace_id=m.workspace_id
          WHERE m.workspace_id=:workspaceId AND m.item_id=:itemId AND r.kind='ITEM'
            AND (m.reason IS DISTINCT FROM 'CANCELLED' OR r.stop_reason IN ('PERSON_DATA_ERASED','CANCELLED_BY_ADMIN'))
          WINDOW newest AS (PARTITION BY m.practice_id ORDER BY r.created_at DESC, r.id DESC)
        ) ranked WHERE ranked.newest_rank=1 AND ranked.state='WITHHELD'
          AND ranked.reason IS DISTINCT FROM 'CANCELLED'
          AND (ranked.reason IN (:reasons)
            OR ((ranked.reason='STALE_ROLLOUT_REVISION' OR ranked.reason NOT IN (:deliberate))
              AND ranked.before_state='WITHHELD' AND ranked.before_reason='REPLACED'
              AND ranked.before_reason IN (:reasons)))
        """, nativeQuery = true)
    List<OwedPractice> lastWithheld(
            long workspaceId, long itemId, Collection<String> reasons, Collection<String> deliberate);

    /** {@link #lastWithheld(long, long, Collection, Collection)} with {@link ReviewWithholdings#NOT_OWED_AFTER_HANDOVER}. */
    default List<OwedPractice> lastWithheld(long workspaceId, long itemId, Collection<String> reasons) {
        return lastWithheld(workspaceId, itemId, reasons, ReviewWithholdings.NOT_OWED_AFTER_HANDOVER);
    }

    /**
     * Practices whose newest review of the item, ordinary cancellations and trials aside, is at {@code version} and withheld them for one
     * of {@code reasons}: what that version still owes. A practice handed over as {@code REPLACED} to a review at
     * {@code version} that withheld it for a failure, or in an earlier version because the review settings changed, is owed as well, as in
     * {@link #lastWithheld(long, long, Collection, Collection)}.
     */
    @Query(value = """
        SELECT ranked.practice_id AS practiceId, ranked.created_at AS askedAt FROM (
          SELECT m.practice_id, m.state, m.reason, r.item_version, r.created_at,
                 row_number() OVER newest AS newest_rank,
                 lead(m.state) OVER newest AS before_state, lead(m.reason) OVER newest AS before_reason
          FROM review_item m JOIN review r ON r.id=m.review_id AND r.workspace_id=m.workspace_id
          WHERE m.workspace_id=:workspaceId AND m.item_id=:itemId AND r.kind='ITEM'
            AND (m.reason IS DISTINCT FROM 'CANCELLED' OR r.stop_reason IN ('PERSON_DATA_ERASED','CANCELLED_BY_ADMIN'))
          WINDOW newest AS (PARTITION BY m.practice_id ORDER BY r.created_at DESC, r.id DESC)
        ) ranked WHERE ranked.newest_rank=1 AND ranked.state='WITHHELD' AND ranked.item_version=:version
          AND ranked.reason IS DISTINCT FROM 'CANCELLED'
          AND (ranked.reason IN (:reasons)
            OR ((ranked.reason='STALE_ROLLOUT_REVISION' OR ranked.reason NOT IN (:deliberate))
              AND ranked.before_state='WITHHELD' AND ranked.before_reason='REPLACED'
              AND ranked.before_reason IN (:reasons)))
        """, nativeQuery = true)
    List<OwedPractice> owedAtVersion(
            long workspaceId, long itemId, String version, Collection<String> reasons, Collection<String> deliberate);

    /** {@link #owedAtVersion(long, long, String, Collection, Collection)} with {@link ReviewWithholdings#NOT_OWED_AFTER_HANDOVER}. */
    default List<OwedPractice> owedAtVersion(
            long workspaceId, long itemId, String version, Collection<String> reasons) {
        return owedAtVersion(workspaceId, itemId, version, reasons, ReviewWithholdings.NOT_OWED_AFTER_HANDOVER);
    }

    boolean existsByWorkspaceIdAndReviewIdAndStateIn(
            long workspaceId, UUID reviewId, Collection<ReviewItemState> states);

    Optional<ReviewItem> findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
            long workspaceId, UUID reviewId, long practiceId, long itemId);

    List<ReviewItem> findByWorkspaceIdAndReviewIdAndItemIdAndPracticeIdIn(
            long workspaceId, UUID reviewId, long itemId, Collection<Long> practiceIds);

    List<ReviewItem> findByWorkspaceIdAndReviewIdAndPracticeIdAndJobIdOrderByItemIdAsc(
            long workspaceId, UUID reviewId, long practiceId, UUID jobId);

    /** The assignments of a review bound to one job, for a retained job that recorded none of its own. */
    List<ReviewItem> findByWorkspaceIdAndReviewIdAndJobIdOrderByPracticeIdAscItemIdAsc(
            long workspaceId, UUID reviewId, UUID jobId);

    /** Every assignment of the given reviews, for one read that resolves many results' producers at once. */
    List<ReviewItem> findByWorkspaceIdAndReviewIdIn(long workspaceId, Collection<UUID> reviewIds);

    /**
     * Every assignment of exactly the given (review, item) pairs, paired by position, in one read. Matching the pair, not
     * each id alone, leaves out a review's other items and an item's other reviews.
     */
    @Query(value = """
        SELECT m.* FROM review_item m WHERE m.workspace_id=:workspaceId AND (m.review_id,m.item_id) IN
        (SELECT k.review_id,k.item_id FROM unnest(CAST(:reviewIds AS uuid[]),CAST(:itemIds AS bigint[]))
          AS k(review_id,item_id))
        """, nativeQuery = true)
    List<ReviewItem> findByWorkspaceIdAndReviewedItems(long workspaceId, UUID[] reviewIds, Long[] itemIds);

    /** The assignments bound to the given jobs, from any of their reviews, in one read. */
    List<ReviewItem> findByWorkspaceIdAndJobIdIn(long workspaceId, Collection<UUID> jobIds);

    @Query(value = """
        SELECT m.job_id AS jobId,r.id AS resultId FROM review_item m LEFT JOIN result r
          ON r.workspace_id=m.workspace_id AND r.review_id=m.review_id AND r.practice_id=m.practice_id AND r.item_id=m.item_id
        WHERE m.workspace_id=:workspaceId AND m.review_id=:reviewId
        ORDER BY m.practice_id,m.item_id,r.id
        """, nativeQuery = true)
    List<HeldCopy> ownCopies(long workspaceId, UUID reviewId);

    @Query(value = """
        SELECT m.job_id AS jobId,r.id AS resultId FROM review_item m JOIN result r
          ON r.workspace_id=m.workspace_id AND r.review_id=m.review_id AND r.practice_id=m.practice_id AND r.item_id=m.item_id
        WHERE m.workspace_id=:workspaceId AND r.id IN (:resultIds)
        ORDER BY m.review_id,m.practice_id,m.item_id,r.id
        """, nativeQuery = true)
    List<HeldCopy> citedCopies(long workspaceId, Collection<UUID> resultIds);

    interface HeldCopy {
        @Nullable
        UUID getJobId();

        @Nullable
        UUID getResultId();
    }

    List<ReviewItem> findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(long workspaceId, UUID reviewId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM ReviewItem i WHERE i.workspaceId = :workspaceId AND i.reviewId = :reviewId AND i.practiceId"
            + " = :practiceId AND i.itemId = :itemId")
    Optional<ReviewItem> lockAssignment(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("practiceId") long practiceId,
            @Param("itemId") long itemId);

    boolean existsByWorkspaceIdAndReviewIdAndJobIdAndState(
            long workspaceId, UUID reviewId, UUID jobId, ReviewItemState state);
}
