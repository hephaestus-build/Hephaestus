package de.tum.cit.aet.hephaestus.context.sync.activity;

import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(readOnly = true)
public interface ConnectionActivityRepository extends JpaRepository<ConnectionActivity, Long> {
    Optional<ConnectionActivity> findByWorkspaceIdAndConnectionId(long workspaceId, long connectionId);

    /**
     * Upsert the webhook-liveness watermark for one connection. Native (not JPQL — Postgres
     * {@code ON CONFLICT} has no JPQL equivalent) so the throttled recorder can write without a
     * SELECT-then-decide round trip. {@code workspace_id} is set only on insert (a connection never
     * moves workspace), {@code last_event_at} is overwritten every call.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        INSERT INTO connection_activity (connection_id, workspace_id, last_event_at)
        VALUES (:connectionId, :workspaceId, :lastEventAt)
        ON CONFLICT (connection_id)
        DO UPDATE SET last_event_at = EXCLUDED.last_event_at
        """, nativeQuery = true)
    void upsertActivity(
            @Param("connectionId") long connectionId,
            @Param("workspaceId") long workspaceId,
            @Param("lastEventAt") Instant lastEventAt);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM ConnectionActivity a WHERE a.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);
}
