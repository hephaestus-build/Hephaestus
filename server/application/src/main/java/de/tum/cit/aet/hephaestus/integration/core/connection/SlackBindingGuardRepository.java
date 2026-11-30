package de.tum.cit.aet.hephaestus.integration.core.connection;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
interface SlackBindingGuardRepository extends JpaRepository<SlackBindingGuard, Long> {

    /** A guard's team and generation. */
    interface ActiveGuard {
        String getTeamId();

        long getGeneration();
    }

    /**
     * The guard of an active connection with a team, share-locked without waiting: a row that a writer holds is
     * skipped, with no error, so the caller's transaction stays usable.
     */
    @Query(value = """
            SELECT team_id AS "teamId", generation AS "generation" FROM slack_binding_guard
            WHERE workspace_id = :workspaceId AND connection_id = :connectionId AND active AND team_id IS NOT NULL
            FOR SHARE SKIP LOCKED
            """, nativeQuery = true)
    Optional<ActiveGuard> lockActive(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    /** Whether the guard is active, without a lock: it tells a skipped row from a missing one. */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM slack_binding_guard
            WHERE workspace_id = :workspaceId AND connection_id = :connectionId AND active AND team_id IS NOT NULL)
            """, nativeQuery = true)
    boolean isActive(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);
}
