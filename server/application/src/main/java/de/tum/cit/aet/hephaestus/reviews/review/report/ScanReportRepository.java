package de.tum.cit.aet.hephaestus.reviews.review.report;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface ScanReportRepository extends Repository<Review, UUID> {
    /** A closed report keeps its file count after the individual rows expire. */
    @Query(value = """
        SELECT v.id, v.created_at AS createdAt, v.status,
          COALESCE(CAST(v.report->'recordedCounts'->>'files' AS integer),
            CASE WHEN NOT COALESCE(CAST(v.report->>'expired' AS boolean), false) THEN
              (SELECT COUNT(DISTINCT m.item_id) FROM review_item m
               WHERE m.workspace_id=:ws AND m.review_id=v.id AND m.item_id<>v.item_id)
            END) AS files
        FROM review v
        WHERE v.workspace_id=:ws AND v.item_id=:repository AND v.kind='SCAN' AND v.audience='OPERATIONAL'
          AND v.completed_at IS NOT NULL
        ORDER BY v.created_at DESC, v.id DESC LIMIT 1
        """, nativeQuery = true)
    Optional<LastScan> lastScan(long ws, long repository);

    interface LastScan {
        UUID getId();

        Instant getCreatedAt();

        String getStatus();

        @Nullable
        Long getFiles();
    }

    @Query(value = """
        SELECT mark.kind,COUNT(DISTINCT mark.result_id) AS count FROM result_mark mark JOIN
        result r ON r.id=mark.result_id AND r.workspace_id=mark.workspace_id JOIN review_item member ON member.workspace_id=r.workspace_id AND r.review_id=member.review_id AND r.practice_id=member.practice_id AND r.item_id=member.item_id
        WHERE member.workspace_id=:ws AND member.review_id=:scan AND mark.removed_at IS NULL GROUP BY mark.kind
        """, nativeQuery = true)
    List<KindCount> markedCounts(long ws, UUID scan);

    @Query(value = "SELECT COUNT(*) FROM problem WHERE workspace_id=:ws AND result_id IN (:ids)", nativeQuery = true)
    long problemCount(long ws, Collection<UUID> ids);

    @Query(value = """
        SELECT COUNT(DISTINCT m.item_id) FILTER(WHERE m.item_id<>v.item_id) AS files,COUNT(*) AS pairs,
         COUNT(*) FILTER(WHERE m.state='JUDGED') AS reviewed,

         COUNT(*) FILTER(WHERE r.outcome='MET') AS met,
         COUNT(*) FILTER(WHERE r.outcome='NOT_MET') AS notMet,
         COUNT(*) FILTER(WHERE r.outcome='DOES_NOT_APPLY') AS doesNotApply,
         COUNT(*) FILTER(WHERE r.outcome='COULD_NOT_DETERMINE') AS couldNotDetermine,
         COUNT(*) FILTER(WHERE m.state='WITHHELD') AS withheld,
         COUNT(*) FILTER(WHERE m.state='LISTED') AS pending
        FROM review_item m JOIN review v ON v.id=m.review_id AND v.workspace_id=m.workspace_id
        LEFT JOIN result r ON r.review_id=m.review_id AND r.practice_id=m.practice_id AND r.item_id=m.item_id AND r.workspace_id=m.workspace_id
        WHERE m.workspace_id=:ws AND m.review_id=:scan
          AND (CAST(:practice AS bigint) IS NULL OR m.practice_id=:practice)
        """, nativeQuery = true)
    MemberCounts counts(long ws, UUID scan, @Nullable Long practice);

    @Query(value = """
        SELECT COUNT(*) FROM review_item m JOIN result r ON r.workspace_id=m.workspace_id AND r.review_id=m.review_id AND r.practice_id=m.practice_id AND r.item_id=m.item_id JOIN problem p ON p.result_id=r.id
        AND p.workspace_id=m.workspace_id WHERE m.workspace_id=:ws AND m.review_id=:scan
          AND (CAST(:practice AS bigint) IS NULL OR m.practice_id=:practice)
        """, nativeQuery = true)
    long childCount(long ws, UUID scan, @Nullable Long practice);

    @Query(value = """
        SELECT COALESCE(reason,:fallback) AS reason,COUNT(*) AS count FROM review_item
        WHERE workspace_id=:ws AND review_id=:scan AND state=:state GROUP BY 1 ORDER BY 1
        """, nativeQuery = true)
    List<ReasonCount> reasons(long ws, UUID scan, String state, String fallback);

    @Modifying
    @Query(value = "DELETE FROM review_item WHERE workspace_id=:ws AND review_id=:scan", nativeQuery = true)
    int deleteReviewMembers(long ws, UUID scan);

    String ERASED_MEMBERS = """
        FROM review_item m WHERE m.workspace_id=:ws AND EXISTS (
          SELECT 1 FROM result r WHERE r.workspace_id=m.workspace_id AND r.review_id=m.review_id
            AND r.practice_id=m.practice_id AND r.item_id=m.item_id
          GROUP BY r.review_id HAVING bool_and(r.id=ANY(CAST(:ids AS uuid[]))))
        """;

    @Query(
            value = "SELECT m.review_id AS reviewId,COUNT(*) AS count " + ERASED_MEMBERS
                    + " GROUP BY m.review_id ORDER BY m.review_id",
            nativeQuery = true)
    List<ReviewCount> affectedReviewCounts(long ws, UUID[] ids);

    @Modifying
    @Query(value = """
        UPDATE review_item m SET detail=jsonb_set(m.detail,'{problemComparison}',COALESCE((SELECT
        jsonb_agg(CASE WHEN (c->>'previousProblemId')::uuid IN (SELECT id FROM problem WHERE
        workspace_id=:ws AND result_id=ANY(CAST(:ids AS uuid[]))) THEN c-'previousProblemId' ELSE c END) FROM
        jsonb_array_elements(COALESCE(m.detail->'problemComparison','[]'::jsonb)) c WHERE
        (c->>'problemId')::uuid NOT IN (SELECT id FROM problem WHERE workspace_id=:ws AND
        result_id=ANY(CAST(:ids AS uuid[])))),'[]'::jsonb)) WHERE m.workspace_id=:ws
        AND jsonb_exists(m.detail,'problemComparison')
        """, nativeQuery = true)
    int eraseProblemComparisons(long ws, UUID[] ids);

    @Modifying
    @Query(value = "DELETE " + ERASED_MEMBERS, nativeQuery = true)
    int deleteResultMembers(long ws, UUID[] ids);

    interface KindCount {
        String getKind();

        long getCount();
    }

    interface ReviewCount {
        UUID getReviewId();

        long getCount();
    }

    interface ReasonCount {
        String getReason();

        long getCount();
    }

    interface MemberCounts {
        long getFiles();

        long getPairs();

        long getReviewed();

        long getMet();

        long getNotMet();

        long getDoesNotApply();

        long getCouldNotDetermine();

        long getWithheld();

        long getPending();
    }
}
