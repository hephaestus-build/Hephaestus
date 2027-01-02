package de.tum.cit.aet.hephaestus.context.connections.connection.audit;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes the history of connections. It offers no read on purpose: the connection row decides, never its history.
 */
@Repository
@Transactional(readOnly = true)
public interface ConnectionAuditRepository
        extends org.springframework.data.repository.Repository<ConnectionAudit, Long> {
    @Transactional
    ConnectionAudit save(ConnectionAudit audit);

    /** For the removal of a workspace. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM ConnectionAudit a WHERE a.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);

    /** The event, its states, its correlation and its time stay. */
    @Transactional
    @Modifying
    @Query(value = """
        UPDATE connection_audit SET actor_account_id=NULL,actor_ref=NULL,detail=NULL
        WHERE workspace_id = :workspaceId AND occurred_at < now() - make_interval(days => :days)
          AND (actor_account_id IS NOT NULL OR actor_ref IS NOT NULL OR detail IS NOT NULL)
        """, nativeQuery = true)
    int scrubOlderThan(@Param("workspaceId") long workspaceId, @Param("days") int days);
}
