package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The reads of a connection that only GitLab needs. */
@org.springframework.stereotype.Repository
interface GitLabConnectionRepository extends Repository<Connection, Long> {
    record DisconnectedRow(String instanceKey, ConnectionConfig config) {}

    /** The disconnected GitLab connections of a workspace, newest first. Does not load a credential. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabConnectionRepository$DisconnectedRow(
                c.instanceKey, c.config)
            FROM Connection c
            WHERE c.workspaceId = :workspaceId
              AND c.kind = de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind.GITLAB
              AND c.instanceKey IS NOT NULL
              AND c.state = de.tum.cit.aet.hephaestus.connections.api.IntegrationState.UNINSTALLED
            ORDER BY c.createdAt DESC
            """)
    List<DisconnectedRow> findDisconnected(long workspaceId);

    /** Whether any connection of the workspace, also an uninstalled one, belongs to a GitLab group. */
    @Query(
            value = "SELECT EXISTS (SELECT 1 FROM connection WHERE workspace_id = :workspaceId AND kind = 'GITLAB'"
                    + " AND gitlab_group_id IS NOT NULL)",
            nativeQuery = true)
    boolean hasGroupConnection(@Param("workspaceId") long workspaceId);
}
