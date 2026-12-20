package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.reviews.practices.review.model.TeamResult;
import java.util.Collection;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface TeamResultRepository extends JpaRepository<TeamResult, UUID> {
    /**
     * One statement that selects what only Practice Review's own tables decide: a result with no person, from the
     * team's review of a submitted version. The rest of the rule ({@code admit_team_result}) holds for such a review,
     * whose item is a team item of that team, so a refusal after this filter is a bug and fails the seal.
     */
    @Modifying
    @Query(value = """
        INSERT INTO team_result(result_id, team_id, workspace_id)
        SELECT r.id, :teamId, r.workspace_id
        FROM result r
        JOIN review rv ON rv.id = r.review_id AND rv.workspace_id = r.workspace_id
        WHERE r.workspace_id = :workspaceId AND r.id IN (:resultIds)
            AND r.person_account_id IS NULL
            AND rv.audience = 'TEAM' AND rv.audience_team_id = :teamId AND rv.version_kind = 'SUBMITTED_VERSION'
        ON CONFLICT DO NOTHING
        """, nativeQuery = true)
    int link(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("resultIds") Collection<UUID> resultIds);
}
