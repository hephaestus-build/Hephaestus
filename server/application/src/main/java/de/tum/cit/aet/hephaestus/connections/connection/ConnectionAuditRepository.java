package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * Writes the history of connections. It offers no general read on purpose: the connection row decides, never its
 * history. {@link #latestActivation} is the one exception.
 */
@Repository
public interface ConnectionAuditRepository
        extends org.springframework.data.repository.Repository<ConnectionAudit, Long> {
    /** When the connection last became active; empty when no row records it. */
    @Query("""
            SELECT MAX(a.occurredAt) FROM ConnectionAudit a
            WHERE a.workspaceId = :workspaceId AND a.connection.id = :connectionId AND a.toState = 'ACTIVE'
              AND (a.fromState IS NULL OR a.fromState <> a.toState)
            """)
    Optional<Instant> latestActivation(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    ConnectionAudit save(ConnectionAudit audit);

    /** For the removal of a workspace. */
    @Modifying
    @Query("DELETE FROM ConnectionAudit a WHERE a.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);

    /**
     * Removes who acted and why from the rows recorded more than {@code days} ago, in every workspace, as account
     * erasure does. The event, its states, its correlation and its time stay.
     */
    @WorkspaceAgnostic("Retention ages out rows across every workspace; there is no single tenant to scope it to")
    @Modifying
    @Query(value = """
        UPDATE connection_audit SET actor_account_id=NULL,actor_ref=NULL,detail=NULL
        WHERE occurred_at < now() - make_interval(days => :days)
          AND (actor_account_id IS NOT NULL OR actor_ref IS NOT NULL OR detail IS NOT NULL)
        """, nativeQuery = true)
    int scrubOlderThan(@Param("days") int days);
}
