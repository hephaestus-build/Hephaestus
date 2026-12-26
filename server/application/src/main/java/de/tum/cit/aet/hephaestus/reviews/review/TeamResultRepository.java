package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.model.TeamResult;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface TeamResultRepository extends JpaRepository<TeamResult, UUID> {
    String ELIGIBLE = """
        FROM result r
        JOIN review rv ON rv.id = r.review_id AND rv.workspace_id = r.workspace_id
        WHERE r.workspace_id = :workspaceId AND r.id IN (:resultIds)
            AND r.person_account_id IS NULL
            AND rv.audience = 'TEAM' AND rv.audience_team_id = :teamId AND rv.version_kind = 'SUBMITTED_VERSION'
        """;

    interface Candidate {
        UUID getResultId();

        long getItemId();

        String getVersion();
    }

    @Query(
            value = "SELECT r.id AS \"resultId\", r.item_id AS \"itemId\", r.item_version AS version " + ELIGIBLE,
            nativeQuery = true)
    List<Candidate> candidates(long workspaceId, UUID teamId, Collection<UUID> resultIds);

    @Modifying
    @Query(value = """
        INSERT INTO team_result(result_id, team_id, workspace_id)
        SELECT r.id, :teamId, r.workspace_id
        """ + ELIGIBLE + """
        ON CONFLICT DO NOTHING
        """, nativeQuery = true)
    int link(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("resultIds") Collection<UUID> resultIds);
}
