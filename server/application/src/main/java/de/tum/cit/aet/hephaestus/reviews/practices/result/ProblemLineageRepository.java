package de.tum.cit.aet.hephaestus.reviews.practices.result;

import de.tum.cit.aet.hephaestus.reviews.practices.model.ProblemLineage;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProblemLineageRepository extends JpaRepository<ProblemLineage, UUID> {
    /** The lineage that a result recorded against its previous comparable result. */
    List<ProblemLineage> findByWorkspaceIdAndResultId(long workspaceId, UUID resultId);

    /** Where one problem stands now, as {@link #findStanding} reads it. */
    interface ProblemStanding {
        UUID getProblemId();

        /** The comparison of the newest lineage row whose problem has the cited problem's identity. */
        String getComparison();

        /** The result that wrote that row. */
        UUID getResultId();

        /**
         * Whether a result of the same practice, item and developer that is newer than the cited problem's own result
         * was measured another way than that result: with another practice version or model method, or it ended as it
         * was written. Lineage compares only within one measurement, so the chain from the cited problem breaks there,
         * and no row proves anything about now.
         */
        boolean getUnchained();
    }

    /**
     * Where each of {@code problemIds} stands now. The newest lineage row whose problem has the cited problem's
     * identity, in the same practice, item and developer, says where it stands. A row's problem is its newer problem,
     * or the previous one when it is no longer present. Only rows of results that a comparison may use count: an item
     * review that is no trial, a result that was not outranked, and one that no person marked incorrect. Only results
     * of reviews with the cited problem's review's team, or with no team when it has none, count: a team's results
     * never decide a thread outside the team, and others' results never decide a team's (ADR 0167 decision 3). A
     * problem without an identity, one that no row names, or one whose own result a person marked incorrect has no
     * standing.
     */
    @Query(value = """
        WITH named AS (
          SELECT p.id AS problem_id, p.result_id, p.identity, r.practice_id, r.item_id, r.person_account_id,
            r.practice_version_id AS cited_version, r.recorded_at AS cited_recorded, v.ordered_at AS cited_ordered,
            m.method->>'modelDigest' AS cited_digest, m.method->>'epoch' AS cited_epoch,
            v.audience_team_id AS cited_team
          FROM problem p
          JOIN result r ON r.id = p.result_id AND r.workspace_id = p.workspace_id
          JOIN review v ON v.id = r.review_id AND v.workspace_id = r.workspace_id
          JOIN review_practice m ON m.review_id = r.review_id AND m.practice_id = r.practice_id
            AND m.workspace_id = r.workspace_id
          WHERE p.workspace_id = :workspaceId AND p.id IN (:problemIds) AND p.identity IS NOT NULL
            AND NOT EXISTS (SELECT 1 FROM result_mark k WHERE k.result_id = r.id AND k.workspace_id = r.workspace_id
              AND k.kind = 'INCORRECT' AND k.removed_at IS NULL)
            AND (EXISTS (SELECT 1 FROM problem_lineage l WHERE l.workspace_id = p.workspace_id
                AND l.result_id = p.result_id AND l.problem_id = p.id)
              OR EXISTS (SELECT 1 FROM problem_lineage l WHERE l.workspace_id = p.workspace_id
                AND l.prior_result_id = p.result_id AND l.prior_problem_id = p.id))),
        usable AS (
          SELECT r.id, r.practice_id, r.item_id, r.person_account_id, r.practice_version_id, r.recorded_at, v.ordered_at,
            COALESCE(r.ended_at <= r.recorded_at, false) AS ended_at_once,
            m.method->>'modelDigest' AS digest, m.method->>'epoch' AS epoch,
            v.audience_team_id AS team
          FROM result r
          JOIN review v ON v.id = r.review_id AND v.workspace_id = r.workspace_id
          JOIN review_practice m ON m.review_id = r.review_id AND m.practice_id = r.practice_id
            AND m.workspace_id = r.workspace_id
          WHERE r.workspace_id = :workspaceId AND v.kind = 'ITEM' AND v.origin <> 'TRIAL'
            AND r.end_reason IS DISTINCT FROM 'OUTRANKED'
            AND r.item_id IN (SELECT item_id FROM named)
            AND NOT EXISTS (SELECT 1 FROM result_mark k WHERE k.result_id = r.id AND k.workspace_id = r.workspace_id
              AND k.kind = 'INCORRECT' AND k.removed_at IS NULL)),
        newest AS (
          SELECT DISTINCT ON (n.problem_id) n.problem_id, n.practice_id, n.item_id, n.person_account_id, n.cited_version,
            n.cited_digest, n.cited_epoch, n.cited_ordered, n.cited_recorded, n.cited_team, l.comparison,
            u.id AS result_id
          FROM named n
          JOIN usable u ON u.practice_id = n.practice_id AND u.item_id = n.item_id
            AND u.person_account_id IS NOT DISTINCT FROM n.person_account_id
            AND u.team IS NOT DISTINCT FROM n.cited_team
          JOIN problem_lineage l ON l.workspace_id = :workspaceId AND l.result_id = u.id
          JOIN problem lp ON lp.workspace_id = l.workspace_id AND lp.id = COALESCE(l.problem_id, l.prior_problem_id)
            AND lp.identity = n.identity
          ORDER BY n.problem_id, u.ordered_at DESC, u.recorded_at DESC, l.id DESC)
        SELECT w.problem_id AS problemId, w.comparison AS comparison, w.result_id AS resultId,
          EXISTS (SELECT 1 FROM usable later WHERE later.practice_id = w.practice_id AND later.item_id = w.item_id
            AND later.person_account_id IS NOT DISTINCT FROM w.person_account_id
            AND later.team IS NOT DISTINCT FROM w.cited_team
            AND (later.ordered_at > w.cited_ordered
              OR (later.ordered_at = w.cited_ordered AND later.recorded_at > w.cited_recorded))
            AND (later.practice_version_id IS DISTINCT FROM w.cited_version
              OR later.digest IS DISTINCT FROM w.cited_digest OR later.epoch IS DISTINCT FROM w.cited_epoch
              OR later.ended_at_once)) AS unchained
        FROM newest w
        """, nativeQuery = true)
    List<ProblemStanding> findStanding(
            @Param("workspaceId") long workspaceId, @Param("problemIds") Collection<UUID> problemIds);

    /**
     * Whether {@code resultId} proved one of {@code problemIds} No longer present: it wrote an {@code ABSENT} row whose
     * problem has that problem's identity, in the same practice, item and developer, and its review has the cited
     * problem's review's team, or no team when that has none. Like {@link #findStanding}, it counts only a cited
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
