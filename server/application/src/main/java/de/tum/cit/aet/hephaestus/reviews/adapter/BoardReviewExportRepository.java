package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.BoardReviews;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The results of the board reviews that one account asked for. */
interface BoardReviewExportRepository extends Repository<Result, UUID> {

    @WorkspaceAgnostic("The self-service export reads the board reviews that the account asked for in every workspace")
    @Query(
            value = "SELECT r.workspace_id, r.id, r.review_id, r.revision, r.practice_version_id, r.outcome,"
                    + " r.summary, r.explanation, r.recorded_at FROM result r"
                    + " JOIN review v ON v.id = r.review_id AND v.workspace_id = r.workspace_id"
                    + " WHERE v.requested_by_id = :accountId AND " + BoardReviews.REVIEW_V
                    + " ORDER BY r.recorded_at, r.id",
            nativeQuery = true)
    List<ObservationRow> findObservations(@Param("accountId") long accountId);

    record ObservationRow(
            long workspaceId,
            UUID resultId,
            UUID reviewId,
            @Nullable String versionId,
            @Nullable Long practiceVersionId,
            String outcome,
            @Nullable String summary,
            @Nullable String explanation,
            Instant recordedAt) {}

    @WorkspaceAgnostic("The self-service export reads the board reviews that the account asked for in every workspace")
    @Query(
            value = "SELECT x.result_id, x.statement FROM finding x"
                    + " JOIN result r ON r.id = x.result_id AND r.workspace_id = x.workspace_id"
                    + " JOIN review v ON v.id = r.review_id AND v.workspace_id = r.workspace_id"
                    + " WHERE v.requested_by_id = :accountId AND x.problem_id IS NOT NULL AND x.statement IS NOT NULL AND "
                    + BoardReviews.REVIEW_V
                    + " ORDER BY x.result_id, x.position",
            nativeQuery = true)
    List<ProblemRow> findProblems(@Param("accountId") long accountId);

    record ProblemRow(UUID resultId, String statement) {}
}
