package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.PrivateReviews;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The results of the private reviews that one account asked for. */
interface PrivateReviewExportRepository extends Repository<Result, UUID> {

    @WorkspaceAgnostic("The self-service export reads the account's own private reviews in every workspace")
    @Query(
            value = "SELECT r.workspace_id, r.id, r.review_id, r.item_version, r.practice_version_id, r.outcome,"
                    + " r.summary, r.explanation, r.recorded_at FROM result r"
                    + " JOIN review v ON v.id = r.review_id AND v.workspace_id = r.workspace_id"
                    + " WHERE v.requested_by_id = :accountId AND " + PrivateReviews.REVIEW_V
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

    @WorkspaceAgnostic("The self-service export reads the account's own private reviews in every workspace")
    @Query(
            value = "SELECT x.result_id, x.summary FROM problem x"
                    + " JOIN result r ON r.id = x.result_id AND r.workspace_id = x.workspace_id"
                    + " JOIN review v ON v.id = r.review_id AND v.workspace_id = r.workspace_id"
                    + " WHERE v.requested_by_id = :accountId AND x.summary IS NOT NULL AND " + PrivateReviews.REVIEW_V
                    + " ORDER BY x.id",
            nativeQuery = true)
    List<ProblemRow> findProblems(@Param("accountId") long accountId);

    record ProblemRow(UUID resultId, String summary) {}
}
