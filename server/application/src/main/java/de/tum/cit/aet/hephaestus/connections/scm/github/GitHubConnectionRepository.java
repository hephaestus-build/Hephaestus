package de.tum.cit.aet.hephaestus.connections.scm.github;

import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.scm.github.InstallationConnections.InstallationSnapshot;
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
        WHERE c.workspaceId=:workspaceId AND c.instanceKey=:instanceKey
          AND c.kind=de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind.GITHUB
          AND c.state=de.tum.cit.aet.hephaestus.connections.api.IntegrationState.ACTIVE
        """)
    Optional<Connection> findActiveInstallationForUpdateAndIncrementVersion(
            @Param("workspaceId") Long workspaceId, @Param("instanceKey") String instanceKey);

    String ACTIVE_INSTALLATION_SNAPSHOT_SQL = """
        SELECT c.id, c.workspace_id, c.lifecycle_generation, c.version
        FROM connection c JOIN workspace w ON w.id=c.workspace_id
        WHERE c.kind='GITHUB' AND c.state='ACTIVE' AND c.instance_key=:instanceKey
          AND c.config->>'type'='GITHUB_APP' AND w.status='ACTIVE'
        """;

    /** The JSON discriminator repeats the partial installation-ownership index predicate. No credentials are read. */
    @WorkspaceAgnostic(
            "Installation reconciliation captures its current workspace and revalidates that exact connection before writes")
    @NativeQuery(ACTIVE_INSTALLATION_SNAPSHOT_SQL)
    Optional<InstallationSnapshot> findActiveInstallationSnapshot(@Param("instanceKey") String instanceKey);
}
