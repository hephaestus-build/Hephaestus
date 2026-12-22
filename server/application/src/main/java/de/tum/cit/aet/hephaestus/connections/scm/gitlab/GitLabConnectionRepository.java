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
    @Query("SELECT c.config FROM Connection c WHERE c.workspaceId = :workspaceId AND c.instanceKey = :instanceKey"
            + " AND c.state = de.tum.cit.aet.hephaestus.connections.api.IntegrationState.UNINSTALLED")
    List<ConnectionConfig> findDisconnectedConfigs(long workspaceId, String instanceKey);

    /** Whether any connection of the workspace, also an uninstalled one, belongs to a GitLab group. */
    @Query(
            value = "SELECT EXISTS (SELECT 1 FROM connection WHERE workspace_id = :workspaceId AND kind = 'GITLAB'"
                    + " AND config->>'gitlabGroupId' IS NOT NULL)",
            nativeQuery = true)
    boolean hasGroupConnection(@Param("workspaceId") long workspaceId);
}
