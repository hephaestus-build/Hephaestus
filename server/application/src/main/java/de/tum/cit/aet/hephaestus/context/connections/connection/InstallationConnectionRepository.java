package de.tum.cit.aet.hephaestus.context.connections.connection;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * The reads of a connection that only an App installation needs. Only a GitHub connection has a value in the column of
 * the installation ({@code ck_connection_provider_ids}), so no query names the kind.
 */
@org.springframework.stereotype.Repository
@Transactional(readOnly = true)
interface InstallationConnectionRepository extends Repository<Connection, Long> {
    @Query(
            "SELECT c.repositorySelectionGeneration FROM Connection c WHERE c.workspaceId=:workspaceId AND c.id=:connectionId")
    Optional<Long> selectionGeneration(long workspaceId, long connectionId);

    /** Permission events invalidate catalog answers even when no monitor changes. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT c FROM Connection c
        WHERE c.workspaceId=:workspaceId AND c.id=:connectionId AND c.config.installationId=:installationId
          AND c.state=de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState.ACTIVE
        """)
    Optional<Connection> findActiveInstallationForUpdate(
            @Param("workspaceId") Long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("installationId") long installationId);
}
