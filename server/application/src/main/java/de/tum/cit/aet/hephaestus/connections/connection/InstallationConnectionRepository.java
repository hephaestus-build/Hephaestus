package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.connection.InstallationConnections.InstallationSnapshot;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The reads of a connection that only an App installation needs. Only a GitHub connection has a value in the column of
 * the installation ({@code ck_connection_provider_ids}), so no query names the kind.
 */
@org.springframework.stereotype.Repository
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

    /** At most one connection holds an installation ({@code uq_connection_one_github_installation}). It comes first. */
    @Query("""
        SELECT c.workspaceId FROM Connection c
        WHERE c.config.installationId=:installationId
        ORDER BY CASE
                   WHEN c.state=de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.DISCONNECTED THEN 1
                   ELSE 0
                 END,
                 c.id DESC
        LIMIT 1
        """)
    Optional<Long> findWorkspaceId(@Param("installationId") long installationId);

    /** The query repeats the state of the partial index on the installation. No credentials are read. */
    @WorkspaceAgnostic(
            "Installation reconciliation captures its current workspace and revalidates that exact connection before writes")
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.connections.connection.InstallationConnections$InstallationSnapshot(
            c.id, c.workspaceId, c.lifecycleGeneration, c.version)
        FROM Connection c
        WHERE c.config.installationId=:installationId
          AND c.state=de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.ACTIVE
        """)
    Optional<InstallationSnapshot> findActiveInstallationSnapshot(@Param("installationId") long installationId);
}
