package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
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
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReviewItemRepository extends JpaRepository<ReviewItem, ReviewItem.Id> {
    /**
     * Whether an attempt ended a practice, over that practice's items in one review. An attempt binds a practice's
     * items to its job, and the practice ends when none of them is still listed. The progress of a review and the state
     * of each practice read this one rule.
     */
    String ENDED = "(COUNT(*) FILTER(WHERE state='LISTED')=0 AND COUNT(job_id)>0)";

    /** The items of one review by state and recorded reason, which only a withheld item has. */
    @Query(value = """
        SELECT state,reason,COUNT(*) AS items FROM review_item WHERE workspace_id=:ws AND review_id=:id
        GROUP BY state,reason
        """, nativeQuery = true)
    List<ItemEndState> endStates(long ws, UUID id);

    /** The review's practices that have pairs and reused every one of them. */
    @Query(value = """
        SELECT practice_id FROM review_item WHERE workspace_id=:workspaceId AND review_id=:reviewId
        GROUP BY practice_id HAVING BOOL_AND(state='REUSED')
        """, nativeQuery = true)
    Set<Long> practicesReusedInFull(long workspaceId, UUID reviewId);

    /** The people the review checks, independent of who requested it. */
    @Query(value = """
        SELECT DISTINCT review_id AS reviewId, CAST(detail->>'developerId' AS bigint) AS person
        FROM review_item WHERE workspace_id=:workspaceId AND review_id IN (:ids)
          AND detail->>'developerId' IS NOT NULL AND state<>'WITHHELD'
        ORDER BY review_id,person
        """, nativeQuery = true)
    List<Subject> subjects(long workspaceId, Collection<UUID> ids);

    interface Subject {
        UUID getReviewId();

        long getPerson();
    }

    /** The people whose practices the review took up. A practice that planning withheld has no job and names nobody here. */
    @Query(value = """
        SELECT DISTINCT CAST(detail->>'developerId' AS bigint) FROM review_item
        WHERE workspace_id=:workspaceId AND review_id=:reviewId AND detail->>'developerId' IS NOT NULL
          AND (job_id IS NOT NULL OR state<>'WITHHELD')
        """, nativeQuery = true)
    List<Long> people(long workspaceId, UUID reviewId);

    /** A recorded observation also names its person when the original assignment did not. */
    String OWN_PRACTICES = """
        FROM (
          SELECT review_id,item_id,practice_id FROM result WHERE workspace_id=:workspaceId AND person_account_id=:account
          UNION ALL
          SELECT review_id,item_id,practice_id FROM review_item WHERE workspace_id=:workspaceId
            AND detail->>'developerId' IS NOT NULL AND (detail->>'developerId')=CAST(:account AS text)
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

    /** One review can name several people or take up several practices for the same person. */
    @Query(value = """
        SELECT DISTINCT q.id AS reviewId, q.created_at AS createdAt, q.item_id AS itemId, q.status, links.account_id AS accountId
        FROM review q CROSS JOIN LATERAL (
          SELECT person_account_id AS account_id FROM result
          WHERE workspace_id=q.workspace_id AND review_id=q.id AND item_id=q.item_id
          UNION ALL
          SELECT CAST(detail->>'developerId' AS bigint) FROM review_item
          WHERE workspace_id=q.workspace_id AND review_id=q.id AND item_id=q.item_id
            AND (job_id IS NOT NULL OR state<>'WITHHELD')
        ) links
        WHERE q.workspace_id=:workspaceId AND q.created_at>=:from AND q.created_at<:to
          AND q.kind='ITEM' AND links.account_id IS NOT NULL AND\s""" + BoardAudience.REVIEW_Q + " ORDER BY q.created_at DESC, q.id DESC", nativeQuery = true)
    List<ReviewSubject> reviewSubjects(long workspaceId, Instant from, Instant to);

    interface ReviewSubject extends OwnItem {
        long getAccountId();
    }

    /** Group before applying the cursor. An older attempt must not make the same item reappear. */
    @Query(value = """
        WITH named AS (
          SELECT DISTINCT q.id, q.item_id, q.status, q.created_at
        """ + OWN_PRACTICES + """
          AND links.practice_id=ANY(CAST(:enabled AS bigint[]))
          AND (CAST(:itemId AS bigint) IS NULL OR q.item_id=:itemId)
        ), numbered AS (
          SELECT *, count(*) OVER (PARTITION BY item_id) AS attempts,
                 row_number() OVER (PARTITION BY item_id ORDER BY created_at DESC,id DESC) AS position_in_item
          FROM named
        )
        SELECT id AS reviewId, item_id AS itemId, status, created_at AS createdAt, attempts
        FROM numbered WHERE (position_in_item=1 OR item_id=:itemId) AND (created_at,id)<(:before,:beforeId)
        ORDER BY created_at DESC,id DESC LIMIT :limit
        """, nativeQuery = true)
    List<WorkGroup> workGroups(
            long workspaceId,
            long account,
            Long[] enabled,
            @Nullable Long itemId,
            Instant before,
            UUID beforeId,
            int limit);

    interface WorkGroup extends OwnItem {
        int getAttempts();
    }

    /** Reused results keep their original review id. Attribute the link to the attempt on this page. */
    @Query(value = """
        SELECT DISTINCT q.id AS reviewId, r.id, r.practice_version_id AS versionId, r.outcome
        FROM review q JOIN result r ON r.workspace_id=q.workspace_id AND r.item_id=q.item_id
        WHERE q.workspace_id=:workspaceId AND q.id IN (:reviewIds) AND q.completed_at IS NOT NULL
          AND r.person_account_id=:account AND r.practice_id=ANY(CAST(:enabled AS bigint[]))
          AND (r.review_id=q.id OR EXISTS (
             SELECT 1 FROM review_item m WHERE m.workspace_id=q.workspace_id AND m.review_id=q.id
               AND m.item_id=q.item_id AND m.state='REUSED' AND m.result_id=r.id))
          AND\s""" + BoardAudience.RESULT + " ORDER BY q.id,r.id", nativeQuery = true)
    List<Finding> findings(long workspaceId, long account, Long[] enabled, List<UUID> reviewIds);

    interface Finding {
        UUID getReviewId();

        UUID getId();

        @Nullable
        Long getVersionId();

        String getOutcome();
    }

    interface ItemEndState {
        String getState();

        @Nullable
        String getReason();

        long getItems();
    }

    /** The item counts of each review on the page, per practice, in one read. */
    @Query(value = """
        SELECT review_id AS reviewId,practice_id AS practiceId,COUNT(*) AS listed,
          COUNT(*) FILTER(WHERE state IN ('JUDGED','REUSED')) AS reviewed,
          COUNT(*) FILTER(WHERE state='REUSED') AS reused,COUNT(*) FILTER(WHERE state='WITHHELD') AS withheld,
          COUNT(*) FILTER(WHERE state IN ('LISTED','STAGED')) AS pending,
        """ + ENDED + """
          AS ended FROM review_item
        WHERE workspace_id=:ws AND review_id IN (:ids) GROUP BY review_id,practice_id
        """, nativeQuery = true)
    List<ReviewPracticeCounts> practiceCounts(long ws, Collection<UUID> ids);

    /**
     * Each item review's practices that its attempts work on, how many of them an attempt ended, and how its items
     * stand. {@link #ENDED} says when an attempt ended a practice.
     * A practice decided at creation, such as one withheld for readiness, has no job and is not counted, so a review
     * that has not started ends nothing. A scan lists its items in pages, so its practices are not all known yet, and
     * it has no row here.
     */
    @Query(value = """
        SELECT q.id AS reviewId,
          COUNT(*) FILTER(WHERE p.listed>0 OR p.bound>0) AS practices,
          COUNT(*) FILTER(WHERE p.ended) AS ended,
          COALESCE(SUM(p.unsettled),0) AS unsettled,
          COALESCE(SUM(p.checked),0) AS checked,
          COALESCE(SUM(p.withheld),0) AS withheld
        FROM review q LEFT JOIN (
          SELECT m.review_id,COUNT(*) FILTER(WHERE m.state='LISTED') AS listed,
            COUNT(*) FILTER(WHERE m.job_id IS NOT NULL) AS bound,
            COUNT(*) FILTER(WHERE m.state IN ('LISTED','STAGED')) AS unsettled,
            COUNT(*) FILTER(WHERE m.state IN ('JUDGED','REUSED','TRIED')) AS checked,
            COUNT(*) FILTER(WHERE m.state='WITHHELD') AS withheld,
        """ + ENDED + """
            AS ended
          FROM review_item m WHERE m.workspace_id=:ws AND m.review_id IN (:ids)
          GROUP BY m.review_id,m.practice_id) p ON p.review_id=q.id
        WHERE q.workspace_id=:ws AND q.id IN (:ids) AND q.kind IN ('ITEM','TRIAL')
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
     * that removes the membership removes the reason with it. With an item, only that item's memberships count: a
     * practice of a scan has one for each file, and one file's refusal says nothing about another.
     */
    @Query(value = """
        SELECT review_id AS reviewId,practice_id AS practiceId,
          MIN(reason) FILTER(WHERE state='WITHHELD' AND reason IN (:refusals)) AS reason
        FROM review_item WHERE workspace_id=:ws AND review_id IN (:ids)
          AND (CAST(:item AS bigint) IS NULL OR item_id=:item)
        GROUP BY review_id,practice_id
        HAVING COUNT(*) FILTER(WHERE state IN ('JUDGED','REUSED','TRIED'))=0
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

    /**
     * Every planned pair of one review except a trial's, in one statement. {@code onReviewedItem} tells a pair on the
     * reviewed item itself from a pair on one of its members, such as a file of a repository.
     */
    @Query(value = """
        SELECT m.item_id AS itemId,m.practice_id AS practiceId,m.state,m.reason,m.result_id AS resultId,
          m.item_id=v.item_id AS onReviewedItem
        FROM review_item m JOIN review v ON v.id=m.review_id AND v.workspace_id=m.workspace_id
        WHERE m.workspace_id=:ws AND m.review_id=:id AND m.state<>'TRIED'
        """, nativeQuery = true)
    List<CoveragePair> coveragePairs(long ws, UUID id);

    interface CoveragePair {
        long getItemId();

        long getPracticeId();

        String getState();

        @Nullable
        String getReason();

        @Nullable
        UUID getResultId();

        boolean getOnReviewedItem();
    }

    interface PracticeCounts {
        long getPracticeId();

        long getListed();

        long getReviewed();

        long getReused();

        long getWithheld();

        long getPending();

        /** Whether an attempt ended the practice ({@link ReviewItemRepository#ENDED}). */
        boolean getEnded();
    }

    boolean existsByWorkspaceIdAndReviewIdAndStateInAndResultIdIsNotNull(
            long workspaceId, UUID reviewId, Collection<ReviewItemState> states);

    long countByWorkspaceIdAndReviewIdAndPracticeId(long workspaceId, UUID reviewId, long practiceId);

    /** The review's listed assignments without a running job, those without a current result first. */
    @Query(value = """
        SELECT m.practice_id AS practiceId,m.item_id AS itemId FROM review_item m
        LEFT JOIN result r ON r.workspace_id=m.workspace_id AND r.item_id=m.item_id
          AND r.practice_id=m.practice_id AND r.person_account_id IS NULL AND r.ended_at IS NULL
        WHERE m.workspace_id=:workspaceId AND m.review_id=:reviewId
        AND m.state='LISTED' AND (m.job_id IS NULL OR m.job_id<>ALL(CAST(:active AS uuid[])))
        ORDER BY r.recorded_at ASC NULLS FIRST,m.item_path,m.item_id,m.practice_id
        """, nativeQuery = true)
    List<PendingAssignment> pending(long workspaceId, UUID reviewId, UUID[] active, Pageable page);

    @Query(value = """
        SELECT m.* FROM review_item m WHERE m.workspace_id=:workspaceId AND m.review_id=:reviewId
        AND m.state='LISTED' AND m.job_id IS NULL
        AND NOT COALESCE((m.detail->>'reuseAttempted')::boolean,false)
        ORDER BY m.item_id,m.practice_id
        """, nativeQuery = true)
    List<ReviewItem> pendingReuse(long workspaceId, UUID reviewId, Pageable page);

    @Query(value = """
        SELECT COUNT(*) AS listed,COUNT(*) FILTER(WHERE state='JUDGED') AS judged,
        COUNT(*) FILTER(WHERE state='REUSED') AS reused,COUNT(*) FILTER(WHERE state='WITHHELD') AS withheld
        FROM review_item WHERE workspace_id=:workspaceId AND review_id=:reviewId
        """, nativeQuery = true)
    StateCounts stateCounts(long workspaceId, UUID reviewId);

    interface PendingAssignment {
        long getPracticeId();

        long getItemId();
    }

    interface StateCounts {
        long getListed();

        long getJudged();

        long getReused();

        long getWithheld();
    }

    @Query(value = """
        SELECT m.practice_id FROM review_item m JOIN review r ON r.id=m.review_id AND
        r.workspace_id=m.workspace_id JOIN review_practice p ON p.review_id=m.review_id AND
        p.workspace_id=m.workspace_id AND p.practice_id=m.practice_id
        LEFT JOIN LATERAL (
          SELECT BOOL_OR(v.ended_at IS NULL AND v.item_version=m.item_version
            AND v.practice_version_id=p.practice_version_id) AS has_current,
            MAX(v.recorded_at) AS last_verdict
          FROM result v WHERE v.workspace_id=m.workspace_id AND v.item_id=m.item_id
            AND v.practice_id=m.practice_id
            AND v.person_account_id IS NOT DISTINCT FROM (m.detail->>'developerId')::bigint
        ) history ON true WHERE m.workspace_id=:workspaceId
        AND m.review_id=:reviewId AND m.item_id=:itemId AND m.state='LISTED' AND p.status IN ('QUEUED','READY')
        AND r.status IN ('QUEUED','RUNNING') AND NOT
        r.cancel_requested
        ORDER BY COALESCE(history.has_current,false),history.last_verdict ASC NULLS FIRST,m.practice_id
        """, nativeQuery = true)
    List<Long> executablePracticeIds(long workspaceId, UUID reviewId, long itemId);

    /**
     * The practices that a queued or running review of the item lists and has not admitted yet, with that review. A
     * staged result stays the earlier review's until it seals.
     */
    @Query(value = """
        SELECT m.practice_id AS practiceId, r.id AS reviewId, r.status AS status, r.origin AS origin,
        CAST(r.checks->>'startedAt' AS timestamptz) AS startedAt FROM review_item m
        JOIN review r ON r.id=m.review_id AND r.workspace_id=m.workspace_id WHERE m.workspace_id=:workspaceId
        AND m.item_id=:itemId AND m.state IN ('LISTED','STAGED') AND r.kind='ITEM'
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
     * Practices whose newest review of the item withheld them for one of {@code reasons}. A cancellation, for whatever
     * reason, decides nothing about a practice, so the review before it does. A practice that an older review handed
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
            AND m.reason IS DISTINCT FROM 'CANCELLED'
          WINDOW newest AS (PARTITION BY m.practice_id ORDER BY r.created_at DESC, r.id DESC)
        ) ranked WHERE ranked.newest_rank=1 AND ranked.state='WITHHELD'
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
     * Practices whose newest review of the item, cancellations and trials aside, is at {@code version} and withheld them for one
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
            AND m.reason IS DISTINCT FROM 'CANCELLED'
          WINDOW newest AS (PARTITION BY m.practice_id ORDER BY r.created_at DESC, r.id DESC)
        ) ranked WHERE ranked.newest_rank=1 AND ranked.state='WITHHELD' AND ranked.item_version=:version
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

    List<ReviewItem> findByWorkspaceIdAndReviewIdAndItemIdIn(long workspaceId, UUID reviewId, Collection<Long> itemIds);

    Optional<ReviewItem> findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
            long workspaceId, UUID reviewId, long practiceId, long itemId);

    List<ReviewItem> findByWorkspaceIdAndReviewIdAndItemIdAndPracticeIdIn(
            long workspaceId, UUID reviewId, long itemId, Collection<Long> practiceIds);

    List<ReviewItem> findByWorkspaceIdAndReviewIdAndPracticeIdAndJobIdOrderByItemIdAsc(
            long workspaceId, UUID reviewId, long practiceId, UUID jobId);

    /** The assignments of a review bound to one job, for a retained job that recorded none of its own. */
    List<ReviewItem> findByWorkspaceIdAndReviewIdAndJobIdOrderByPracticeIdAscItemIdAsc(
            long workspaceId, UUID reviewId, UUID jobId);

    @WorkspaceAgnostic("Model pools span workspaces; the counts are keyed by the scheduler's globally unique job IDs")
    @Query("""
        SELECT m.jobId AS jobId, count(DISTINCT m.practiceId) AS count
        FROM ReviewItem m WHERE m.jobId IN :jobIds AND m.state <> 'LISTED'
        GROUP BY m.jobId
        """)
    List<EndedPracticeCount> countEndedPracticesByJob(List<UUID> jobIds);

    interface EndedPracticeCount {
        UUID getJobId();

        long getCount();
    }

    List<ReviewItem> findByWorkspaceIdAndResultIdOrderByReviewIdAscPracticeIdAscItemIdAsc(
            long workspaceId, UUID resultId);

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

    /** Every assignment that retains one of the given results, from any review, in one read. */
    List<ReviewItem> findByWorkspaceIdAndResultIdInOrderByReviewIdAscPracticeIdAscItemIdAsc(
            long workspaceId, Collection<UUID> resultIds);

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
