package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ConnectionAuditRepository extends JpaRepository<ConnectionAudit, Long> {
    List<ConnectionAudit> findByWorkspaceIdAndConnectionIdOrderByOccurredAtDesc(long workspaceId, long connectionId);

    /** When the connection last became active; empty when no row records it. */
    @Query("""
            SELECT MAX(a.occurredAt) FROM ConnectionAudit a
            WHERE a.workspaceId = :workspaceId AND a.connection.id = :connectionId AND a.toState = 'ACTIVE'
              AND (a.fromState IS NULL OR a.fromState <> a.toState)
            """)
    Optional<Instant> latestActivation(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    /** When an admin last connected the tool by a new authorization, which stores a new credential. */
    @Query("""
            SELECT MAX(a.occurredAt) FROM ConnectionAudit a
            WHERE a.workspaceId = :workspaceId AND a.connection.id = :connectionId
              AND a.eventType = 'OAUTH_COMPLETE' AND a.toState = 'ACTIVE'
            """)
    Optional<Instant> latestAuthorization(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    /** A later activation cancels a pending purge, even if the new connection has since been disconnected. */
    @Query("""
            SELECT COUNT(a) > 0 FROM ConnectionAudit a
            WHERE a.workspaceId = :workspaceId AND a.connection.id = :connectionId
              AND a.eventType = :eventType AND a.correlationId = :correlationId AND a.toState = 'UNINSTALLED'
              AND NOT EXISTS (
                  SELECT 1 FROM ConnectionAudit newer
                  WHERE newer.workspaceId = :workspaceId AND newer.id > a.id
                    AND newer.toState = 'ACTIVE' AND newer.connection.kind IN :kinds)
            """)
    boolean canResumeSourceRemoval(
            @Param("connectionId") long connectionId,
            @Param("workspaceId") long workspaceId,
            @Param("eventType") String eventType,
            @Param("correlationId") String correlationId,
            @Param("kinds") List<IntegrationKind> kinds);

    /** The caller holds the connection lifecycle lock, so a replay is skipped before erasure or state writes. */
    @Query("SELECT COUNT(a) > 0 FROM ConnectionAudit a WHERE a.connection.id = :connectionId "
            + "AND a.workspaceId = :workspaceId AND a.eventType = :eventType "
            + "AND a.correlationId IS NOT DISTINCT FROM :correlationId")
    boolean containsEvent(
            @Param("connectionId") long connectionId,
            @Param("workspaceId") long workspaceId,
            @Param("eventType") String eventType,
            @Param("correlationId") @Nullable String correlationId);

    /**
     * For the removal of a workspace. No later event needs {@link #containsEvent}: the connections are uninstalled, and
     * no provider event brings a removed workspace back.
     */
    @Modifying
    @Query("DELETE FROM ConnectionAudit a WHERE a.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);

    /**
     * Removes who acted and why from the rows recorded more than {@code days} ago, in every workspace, as account
     * erasure does. The event, its states, its correlation and its time stay for {@link #containsEvent}.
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
