package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewItemState;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface ReviewItemRepository extends JpaRepository<ReviewItem, ReviewItem.Id> {
    /**
     * Whether an item {@code m} of the review {@code r} still waits for a run. A run dates the item when it closes the
     * last person of its practice, so an item with one saved check can still wait. The item of an earlier release has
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

    @Transactional(propagation = Propagation.MANDATORY)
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

    /** The people whom the review can name. A Workflow that was withheld at the start added nobody. */
    @Query(value = "SELECT DISTINCT account_id FROM public.review_people(:workspaceId,:reviewId)", nativeQuery = true)
    List<Long> people(long workspaceId, UUID reviewId);

    /**
     * The reviews that the person is in. A request for someone else's work gives a receipt, but does not make the work
     * the requester's. Only a transaction of the workspace reads the people of its reviews.
     */
    @Query(value = """
        SELECT q.id AS reviewId,q.item_id AS itemId,q.status,q.created_at AS createdAt FROM review q
        WHERE q.workspace_id=:workspaceId AND q.kind='ITEM' AND\s""" + BoardAudience.REVIEW_Q + """
          AND q.id IN (SELECT p.review_id FROM public.review_person p
            WHERE p.workspace_id=:workspaceId AND p.account_id=:account)
          AND (q.created_at,q.id)<(:before,:beforeId)
        ORDER BY q.created_at DESC,q.id DESC LIMIT :limit
        """, nativeQuery = true)
    List<OwnItem> ownItems(long workspaceId, long account, Instant before, UUID beforeId, int limit);

    interface OwnItem {
        UUID getReviewId();

        long getItemId();

        String getStatus();

        Instant getCreatedAt();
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
        SELECT m.practice_id FROM review_item m JOIN review q ON q.id=m.review_id AND
        q.workspace_id=m.workspace_id JOIN review_practice p ON p.review_id=m.review_id AND
        p.workspace_id=m.workspace_id AND p.practice_id=m.practice_id
        LEFT JOIN LATERAL (
          SELECT BOOL_OR(r.revision=m.item_version AND r.practice_version_id=p.practice_version_id
            AND NOT\s""" + CheckRepository.REPLACED + """
            ) AS has_current,
            MAX(r.recorded_at) AS last_verdict
          FROM review_check r WHERE r.workspace_id=m.workspace_id AND r.item_id=m.item_id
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

    boolean existsByWorkspaceIdAndReviewIdAndStateIn(
            long workspaceId, UUID reviewId, Collection<ReviewItemState> states);

    Optional<ReviewItem> findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
            long workspaceId, UUID reviewId, long practiceId, long itemId);

    List<ReviewItem> findByWorkspaceIdAndReviewIdAndItemIdAndPracticeIdIn(
            long workspaceId, UUID reviewId, long itemId, Collection<Long> practiceIds);

    /** Every assignment of the given reviews, for one read that resolves many checks' producers at once. */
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

    List<ReviewItem> findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(long workspaceId, UUID reviewId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM ReviewItem i WHERE i.workspaceId = :workspaceId AND i.reviewId = :reviewId AND i.practiceId"
            + " = :practiceId AND i.itemId = :itemId")
    Optional<ReviewItem> lockAssignment(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("practiceId") long practiceId,
            @Param("itemId") long itemId);
}
