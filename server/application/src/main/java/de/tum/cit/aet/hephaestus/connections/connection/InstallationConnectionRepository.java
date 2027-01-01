package de.tum.cit.aet.hephaestus.connections.connection;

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
    /** Permission events invalidate catalog answers even when no monitor changes. JPA updates the managed version too. */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("""
        SELECT c FROM Connection c
        WHERE c.workspaceId=:workspaceId AND c.config.installationId=:installationId
          AND c.state=de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.ACTIVE
        """)
    Optional<Connection> findActiveInstallationForUpdateAndIncrementVersion(
            @Param("workspaceId") Long workspaceId, @Param("installationId") long installationId);
}
