package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardReviews;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** The checks of the board reviews that one account asked for. */
@Transactional(readOnly = true)
interface BoardReviewExportRepository extends Repository<ReviewCheck, UUID> {

    @WorkspaceAgnostic("The self-service export reads the board reviews that the account asked for in every workspace")
    @Query(
            value = "SELECT r.workspace_id, r.id, r.review_id, r.revision, r.practice_version_id, r.outcome,"
                    + " r.summary, r.explanation, r.recorded_at FROM review_check r"
                    + " JOIN review v ON v.id = r.review_id AND v.workspace_id = r.workspace_id"
                    + " WHERE v.requested_by_id = :accountId AND " + BoardReviews.REVIEW_V
                    + " ORDER BY r.recorded_at, r.id",
            nativeQuery = true)
    List<CheckRow> findChecks(@Param("accountId") long accountId);

    record CheckRow(
            long workspaceId,
            UUID checkId,
            UUID reviewId,
            @Nullable String versionId,
            @Nullable Long practiceVersionId,
            String outcome,
            @Nullable String summary,
            @Nullable String explanation,
            Instant recordedAt) {}

    @WorkspaceAgnostic("The self-service export reads the board reviews that the account asked for in every workspace")
    @Query(
            value = "SELECT x.check_id, x.statement FROM finding x"
                    + " JOIN review_check r ON r.id = x.check_id AND r.workspace_id = x.workspace_id"
                    + " JOIN review v ON v.id = r.review_id AND v.workspace_id = r.workspace_id"
                    + " WHERE v.requested_by_id = :accountId AND x.problem_id IS NOT NULL AND x.statement IS NOT NULL AND "
                    + BoardReviews.REVIEW_V
                    + " ORDER BY x.check_id, x.position",
            nativeQuery = true)
    List<ProblemRow> findProblems(@Param("accountId") long accountId);

    record ProblemRow(UUID checkId, String statement) {}
}
