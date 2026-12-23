package de.tum.cit.aet.hephaestus.connections.provider.github.connection;

import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.InstallationConnections.InstallationSnapshot;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The reads of a connection that only a GitHub App installation needs. */
@org.springframework.stereotype.Repository
interface GitHubConnectionRepository extends Repository<Connection, Long> {
    /** Permission events invalidate catalog answers even when no monitor changes. JPA updates the managed version too. */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("""
        SELECT c FROM Connection c
        WHERE c.workspaceId=:workspaceId AND c.config.installationId=:installationId
          AND c.kind=de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind.GITHUB
          AND c.state=de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.ACTIVE
        """)
    Optional<Connection> findActiveInstallationForUpdateAndIncrementVersion(
            @Param("workspaceId") Long workspaceId, @Param("installationId") long installationId);

    /** At most one connection holds an installation ({@code uq_connection_one_github_installation}). It comes first. */
    @Query("""
        SELECT c.workspaceId FROM Connection c
        WHERE c.kind=de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind.GITHUB
          AND c.config.installationId=:installationId
        ORDER BY CASE
                   WHEN c.state=de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.DISCONNECTED THEN 1
                   ELSE 0
                 END,
                 c.id DESC
        LIMIT 1
        """)
    Optional<Long> findWorkspaceId(@Param("installationId") long installationId);

    String ACTIVE_INSTALLATION_SNAPSHOT_SQL = """
        SELECT c.id, c.workspace_id, c.lifecycle_generation, c.version
        FROM connection c
        WHERE c.kind='GITHUB' AND c.state='ACTIVE' AND c.github_installation_id=:installationId
          AND c.config->>'mode'='GITHUB_APP'
        """;

    /** The JSON discriminator repeats the partial installation-ownership index predicate. No credentials are read. */
    @WorkspaceAgnostic(
            "Installation reconciliation captures its current workspace and revalidates that exact connection before writes")
    @NativeQuery(ACTIVE_INSTALLATION_SNAPSHOT_SQL)
    Optional<InstallationSnapshot> findActiveInstallationSnapshot(@Param("installationId") long installationId);
}
