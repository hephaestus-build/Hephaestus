package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface EndedVersionRepository extends Repository<Result, UUID> {

    /**
     * The reviews after {@code after}, in ID order, that read a submitted version, or have a team audience and say that
     * they read the revision of an item, which for a team item is a writer defect.
     */
    @WorkspaceAgnostic("The deletion job spans workspaces; each later query names the review's workspace")
    @Query(value = """
        SELECT v.workspace_id AS "workspaceId", v.id AS "reviewId", v.item_id AS "itemId",
            v.item_version AS "itemVersion", v.version_kind AS "versionKind"
        FROM review v
        WHERE v.id > :after AND (v.version_kind='SUBMITTED_VERSION'
              OR (v.audience='TEAM' AND v.version_kind='ITEM_REVISION'))
        ORDER BY v.id LIMIT :limit
        """, nativeQuery = true)
    List<ReviewedVersion> page(UUID after, int limit);

    interface ReviewedVersion {
        long getWorkspaceId();

        UUID getReviewId();

        long getItemId();

        @Nullable
        String getItemVersion();

        String getVersionKind();
    }

    /** The reviews among {@code reviews} that hold a result, or a trial's report. */
    @Query(
            value = "SELECT v.id FROM review v WHERE v.workspace_id=:ws AND v.id=ANY(CAST(:reviews AS uuid[])) AND ("
                    + "(v.origin='TRIAL' AND v.report IS NOT NULL)"
                    + " OR EXISTS(SELECT 1 FROM result r WHERE r.review_id=v.id AND r.workspace_id=v.workspace_id)"
                    + ")",
            nativeQuery = true)
    List<UUID> holdingContent(long ws, UUID[] reviews);

    /** Clears the report of each trial, which can quote the work it read (ADR 0118). */
    @Modifying(flushAutomatically = true)
    @Query(
            value = "UPDATE review SET report=NULL WHERE workspace_id=:ws AND id=ANY(CAST(:reviews AS uuid[]))"
                    + " AND origin='TRIAL' AND report IS NOT NULL",
            nativeQuery = true)
    int clearTrialReports(long ws, UUID[] reviews);

    @Query(value = "SELECT id FROM review WHERE workspace_id=:ws AND id=:review FOR UPDATE", nativeQuery = true)
    List<UUID> lockReviewAndReusers(long ws, UUID review);

    @Query(value = "SELECT id FROM result WHERE workspace_id=:ws AND review_id=:review ORDER BY id", nativeQuery = true)
    List<UUID> resultIds(long ws, UUID review);

    /** The reviews that judged a result of the review. */
    @Query(value = """
        SELECT DISTINCT m.review_id FROM review_item m
        JOIN result r ON r.review_id=m.review_id AND r.practice_id=m.practice_id AND r.item_id=m.item_id AND r.workspace_id=m.workspace_id
        WHERE m.workspace_id=:ws AND r.review_id=:review
        """, nativeQuery = true)
    List<UUID> reviewsUsingResults(long ws, UUID review);
}
