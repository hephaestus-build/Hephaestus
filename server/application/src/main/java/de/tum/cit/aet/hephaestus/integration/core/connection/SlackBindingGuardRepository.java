package de.tum.cit.aet.hephaestus.integration.core.connection;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
interface SlackBindingGuardRepository extends JpaRepository<SlackBindingGuard, Long> {

    /** The guard of an active connection with a team, share-locked without waiting: a held row fails the statement. */
    interface ActiveBinding {
        String getTeamId();

        long getGeneration();
    }

    @Query(value = """
            SELECT team_id AS "teamId", generation AS "generation" FROM slack_binding_guard
            WHERE workspace_id = :workspaceId AND connection_id = :connectionId AND active AND team_id IS NOT NULL
            FOR SHARE NOWAIT
            """, nativeQuery = true)
    Optional<ActiveBinding> lockActive(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);
}
