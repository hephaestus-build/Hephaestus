package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import java.util.Optional;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The reads of a connection that only Slack needs. */
@org.springframework.stereotype.Repository
interface SlackConnectionRepository extends Repository<Connection, Long> {
    /** The Slack team and the authorization generation of a connection. */
    interface Binding {
        String getTeamId();

        long getGeneration();
    }

    /**
     * The binding of an active Slack connection, share-locked without waiting: a row that a writer holds is skipped,
     * with no error, so the caller's transaction stays usable.
     */
    @NativeQuery("""
            SELECT provider_team_id AS "teamId", authorization_generation AS "generation" FROM connection
            WHERE workspace_id = :workspaceId AND id = :connectionId AND kind = 'SLACK'
              AND state = 'ACTIVE' AND provider_team_id IS NOT NULL
            FOR SHARE SKIP LOCKED
            """)
    Optional<Binding> lockActive(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    /** Whether the binding is active, without a lock: it tells a skipped row from a missing one. */
    @NativeQuery("""
            SELECT EXISTS (SELECT 1 FROM connection
            WHERE workspace_id = :workspaceId AND id = :connectionId AND kind = 'SLACK'
              AND state = 'ACTIVE' AND provider_team_id IS NOT NULL)
            """)
    boolean isActive(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);
}
