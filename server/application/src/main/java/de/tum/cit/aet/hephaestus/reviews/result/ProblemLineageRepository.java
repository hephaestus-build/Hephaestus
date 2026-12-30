package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.ProblemLineage;
import de.tum.cit.aet.hephaestus.reviews.review.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemBaselineState;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ProblemLineageRepository extends JpaRepository<ProblemLineage, UUID> {
    /** The lineage that a result recorded against its previous comparable result. */
    List<ProblemLineage> findByWorkspaceIdAndResultId(long workspaceId, UUID resultId);

    interface FollowUp {
        UUID getPriorProblemId();

        UUID getResultId();

        @Nullable
        UUID getProblemId();

        ProblemBaselineState getComparison();

        @Nullable
        String getBaseVersion();
    }

    /** Both problem ids have composite foreign keys to their own result and workspace. NEW has no earlier problem. */
    @Query(
            value = """
                SELECT l.prior_problem_id AS priorProblemId, l.result_id AS resultId, l.problem_id AS problemId,
                       l.comparison, v.base_version AS baseVersion
                FROM problem_lineage l
                JOIN result r ON (r.workspace_id,r.id)=(l.workspace_id,l.result_id)
                JOIN review v ON (v.workspace_id,v.id,v.item_id,v.item_kind,v.item_version)
                  =(r.workspace_id,r.review_id,r.item_id,r.item_kind,r.item_version)
                WHERE l.workspace_id=:workspaceId AND l.prior_result_id=:prior AND l.prior_problem_id IS NOT NULL
                  AND r.item_id=:item AND r.item_kind=:kind AND r.practice_id=:practice AND r.person_account_id=:reader
                  AND v.kind='ITEM' AND
                """ + BoardAudience.RESULT + " ORDER BY r.recorded_at, r.id, l.prior_problem_id",
            nativeQuery = true)
    List<FollowUp> followUps(long workspaceId, UUID prior, long item, String kind, long practice, long reader);

    /** Where one problem stands now, as {@link ProblemStandings#findStanding} reads it. */
    interface ProblemStanding {
        UUID getProblemId();

        /** The comparison of the newest lineage row whose problem has the cited problem's identity. */
        String getComparison();

        /** The result that wrote that row. */
        UUID getResultId();

        /**
         * Whether the chain from the cited problem to now is broken, so that no row proves anything about now. It
         * breaks at a result of the same practice, item and developer that is newer than the cited problem's own result
         * when that newer result has a version of another meaning key, ended as it was written, or was measured with
         * another model method and no row compares it with the cited problem's result or a newer usable one.
         */
        boolean getUnchained();
    }
}
