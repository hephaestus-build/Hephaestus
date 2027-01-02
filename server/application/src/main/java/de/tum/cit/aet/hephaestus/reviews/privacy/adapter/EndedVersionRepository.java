package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface EndedVersionRepository extends Repository<ReviewCheck, UUID> {

    /** The board reviews after {@code after}, in ID order. */
    @WorkspaceAgnostic("The deletion job spans workspaces; each later query names the review's workspace")
    @Query(value = """
        SELECT v.workspace_id AS "workspaceId", v.id AS "reviewId", v.item_id AS "itemId",
            v.item_version AS "itemVersion"
        FROM review v
        WHERE v.id > :after AND v.version_kind='SUBMITTED_VERSION'
        ORDER BY v.id LIMIT :limit
        """, nativeQuery = true)
    List<ReviewedVersion> page(UUID after, int limit);

    interface ReviewedVersion {
        long getWorkspaceId();

        UUID getReviewId();

        long getItemId();

        @Nullable
        String getItemVersion();
    }

    /** The reviews among {@code reviews} that hold a check, or a trial's report. */
    @Query(
            value = "SELECT v.id FROM review v WHERE v.workspace_id=:ws AND v.id=ANY(CAST(:reviews AS uuid[])) AND ("
                    + "(v.origin='TRIAL' AND v.report IS NOT NULL)"
                    + " OR EXISTS(SELECT 1 FROM review_check r WHERE r.review_id=v.id AND r.workspace_id=v.workspace_id)"
                    + ")",
            nativeQuery = true)
    List<UUID> holdingContent(long ws, UUID[] reviews);

    /** Clears the report of each trial, which can quote the work it read (ADR 0118). */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true)
    @Query(
            value = "UPDATE review SET report=NULL WHERE workspace_id=:ws AND id=ANY(CAST(:reviews AS uuid[]))"
                    + " AND origin='TRIAL' AND report IS NOT NULL",
            nativeQuery = true)
    int clearTrialReports(long ws, UUID[] reviews);

    @Query(value = "SELECT id FROM review WHERE workspace_id=:ws AND id=:review FOR UPDATE", nativeQuery = true)
    List<UUID> lockReview(long ws, UUID review);

    @Query(
            value = "SELECT id FROM review_check WHERE workspace_id=:ws AND review_id=:review ORDER BY id",
            nativeQuery = true)
    List<UUID> checkIds(long ws, UUID review);
}
