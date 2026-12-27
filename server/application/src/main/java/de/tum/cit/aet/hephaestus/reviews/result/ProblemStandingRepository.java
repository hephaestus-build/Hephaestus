package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.ProblemLineage;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemLineageRepository.ProblemStanding;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The reads behind {@link ProblemStandings#findStanding}. */
public interface ProblemStandingRepository extends Repository<ProblemLineage, UUID> {
    /**
     * The practices of the results that hold {@code problemIds}, so that {@link ProblemStandings#findStanding} can
     * ask for the meaning keys of their versions.
     */
    @Query(value = """
        SELECT DISTINCT r.practice_id FROM problem p
        JOIN result r ON r.id = p.result_id AND r.workspace_id = p.workspace_id
        WHERE p.workspace_id = :workspaceId AND p.id IN (:problemIds)
        """, nativeQuery = true)
    List<Long> findPracticeIdsOfProblems(
            @Param("workspaceId") long workspaceId, @Param("problemIds") Collection<UUID> problemIds);

    /**
     * {@link ProblemStandings#findStanding}, given the meaning key of each version of the cited problems'
     * practices: {@code meaningKeys[i]} is the key of {@code versionIds[i]}. A version without a key is its own key.
     */
    @Query(value = """
        WITH version_keys AS (
          SELECT k.version_id, k.meaning_key
          FROM unnest(CAST(:versionIds AS bigint[]), CAST(:meaningKeys AS bigint[])) AS k(version_id, meaning_key)),
        named AS (
          SELECT p.id AS problem_id, p.result_id, p.identity, r.practice_id, r.item_id, r.person_account_id,
            COALESCE(ck.meaning_key, r.practice_version_id) AS cited_meaning, r.recorded_at AS cited_recorded, v.ordered_at AS cited_ordered,
            m.method->>'modelDigest' AS cited_digest, m.method->>'epoch' AS cited_epoch,
            v.audience_team_id AS cited_team
          FROM problem p
          JOIN result r ON r.id = p.result_id AND r.workspace_id = p.workspace_id
          LEFT JOIN version_keys ck ON ck.version_id = r.practice_version_id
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
          SELECT r.id, r.practice_id, r.item_id, r.person_account_id,
            COALESCE(uk.meaning_key, r.practice_version_id) AS meaning_key, r.recorded_at, v.ordered_at,
            COALESCE(r.ended_at <= r.recorded_at, false) AS ended_at_once,
            m.method->>'modelDigest' AS digest, m.method->>'epoch' AS epoch,
            v.audience_team_id AS team
          FROM result r
          LEFT JOIN version_keys uk ON uk.version_id = r.practice_version_id
          JOIN review v ON v.id = r.review_id AND v.workspace_id = r.workspace_id
          JOIN review_practice m ON m.review_id = r.review_id AND m.practice_id = r.practice_id
            AND m.workspace_id = r.workspace_id
          WHERE r.workspace_id = :workspaceId AND v.kind = 'ITEM'
            AND r.end_reason IS DISTINCT FROM 'OUTRANKED'
            AND r.item_id IN (SELECT item_id FROM named)
            AND NOT EXISTS (SELECT 1 FROM result_mark k WHERE k.result_id = r.id AND k.workspace_id = r.workspace_id
              AND k.kind = 'INCORRECT' AND k.removed_at IS NULL)),
        newest AS (
          SELECT DISTINCT ON (n.problem_id) n.problem_id, n.practice_id, n.item_id, n.person_account_id, n.cited_meaning,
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
            AND (later.meaning_key IS DISTINCT FROM w.cited_meaning OR later.ended_at_once
              OR ((later.digest IS DISTINCT FROM w.cited_digest OR later.epoch IS DISTINCT FROM w.cited_epoch)
                AND NOT EXISTS (SELECT 1 FROM problem_lineage link
                  JOIN result compared ON compared.id = link.prior_result_id
                    AND compared.workspace_id = link.workspace_id
                  JOIN review source ON source.id = compared.review_id AND source.workspace_id = compared.workspace_id
                  WHERE link.workspace_id = :workspaceId AND link.result_id = later.id
                    AND (source.ordered_at, compared.recorded_at) >= (w.cited_ordered, w.cited_recorded))))) AS unchained
        FROM newest w
        """, nativeQuery = true)
    List<ProblemStanding> findStandingByMeaningKeys(
            @Param("workspaceId") long workspaceId,
            @Param("problemIds") Collection<UUID> problemIds,
            @Param("versionIds") Long[] versionIds,
            @Param("meaningKeys") Long[] meaningKeys);
}
