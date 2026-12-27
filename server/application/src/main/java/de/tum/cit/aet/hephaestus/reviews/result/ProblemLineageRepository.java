package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.ProblemLineage;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProblemLineageRepository extends JpaRepository<ProblemLineage, UUID> {
    /** The lineage that a result recorded against its previous comparable result. */
    List<ProblemLineage> findByWorkspaceIdAndResultId(long workspaceId, UUID resultId);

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

    /**
     * Whether {@code resultId} proved one of {@code problemIds} No longer present: it wrote an {@code ABSENT} row whose
     * problem has that problem's identity, in the same practice, item and developer, and its review has the cited
     * problem's review's team, or no team when that has none. Like {@link ProblemStandings#findStanding}, it counts only a cited
     * problem that a lineage row names.
     */
    @Query(value = """
        SELECT EXISTS (
          SELECT 1 FROM problem_lineage l
          JOIN result proving ON proving.id = l.result_id AND proving.workspace_id = l.workspace_id
          JOIN problem gone ON gone.workspace_id = l.workspace_id AND gone.id = l.prior_problem_id
          JOIN problem p ON p.workspace_id = gone.workspace_id AND p.id IN (:problemIds)
            AND p.identity = gone.identity
            AND (EXISTS (SELECT 1 FROM problem_lineage named WHERE named.workspace_id = p.workspace_id
                AND named.result_id = p.result_id AND named.problem_id = p.id)
              OR EXISTS (SELECT 1 FROM problem_lineage named WHERE named.workspace_id = p.workspace_id
                AND named.prior_result_id = p.result_id AND named.prior_problem_id = p.id))
          JOIN result cited ON cited.id = p.result_id AND cited.workspace_id = p.workspace_id
          JOIN review proving_review ON proving_review.id = proving.review_id
            AND proving_review.workspace_id = proving.workspace_id
          JOIN review cited_review ON cited_review.id = cited.review_id
            AND cited_review.workspace_id = cited.workspace_id
          WHERE l.workspace_id = :workspaceId AND l.result_id = :resultId AND l.comparison = 'ABSENT'
            AND proving.practice_id = cited.practice_id AND proving.item_id = cited.item_id
            AND proving.person_account_id IS NOT DISTINCT FROM cited.person_account_id
            AND proving_review.audience_team_id IS NOT DISTINCT FROM cited_review.audience_team_id)
        """, nativeQuery = true)
    boolean namesAny(
            @Param("workspaceId") long workspaceId,
            @Param("resultId") UUID resultId,
            @Param("problemIds") Collection<UUID> problemIds);
}
