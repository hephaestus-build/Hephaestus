package de.tum.cit.aet.hephaestus.work.activity;

import de.tum.cit.aet.hephaestus.work.scm.common.ScmReadTarget;
import de.tum.cit.aet.hephaestus.work.workspace.MonitoredRepositoryScope;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Live events and repair capture one monitor, then prove it again in the statement that changes the ledger. */
interface ActivityOwnership {
    // A provider can serve several imports of the same repository in one workspace.
    String ACTIVITY_OWNER = """
        SELECT min(rtm.connection_id) AS connection_id, min(r.provider_id) AS provider_id,
               min(rtm.id) AS monitor_id, min(r.native_id) AS native_id,
               min(src.repository_access_generation) AS access_generation
        FROM repository r JOIN repository_to_monitor rtm ON
        """ + MonitoredRepositoryScope.RETAINED_RTM_R + """
        JOIN workspace_source_provider src ON src.workspace_id=rtm.workspace_id
          AND src.connection_id=rtm.connection_id AND src.provider_id=r.provider_id
        WHERE rtm.workspace_id=:workspaceId AND r.id=:repositoryId
        """;

    // A stopped monitor, a replacement or a new grant cannot take over a pending write.
    String CURRENT_OWNER = ACTIVITY_OWNER + """
          AND rtm.id=:#{#owner?.monitorId()} AND rtm.connection_id=:#{#owner?.connectionId()}
          AND r.provider_id=:#{#owner?.providerId()} AND r.native_id=:#{#owner?.nativeId()}
          AND src.repository_access_generation=:#{#owner?.accessGeneration()}
        HAVING count(*) = 1 OR CAST(:repositoryId AS bigint) IS NULL
        """;

    record Owner(long connectionId, long providerId, long monitorId, long nativeId, long accessGeneration) {}

    @Query(value = ACTIVITY_OWNER + """
        AND (CAST(:connectionId AS bigint) IS NULL OR rtm.connection_id=:connectionId)
        HAVING count(*) = 1
        """, nativeQuery = true)
    Optional<Owner> owner(
            @Param("workspaceId") long workspaceId,
            @Param("repositoryId") long repositoryId,
            @Param("connectionId") @Nullable Long connectionId);

    default Optional<Owner> owner(long workspaceId, long repositoryId) {
        return owner(workspaceId, repositoryId, ScmReadTarget.connectionId(workspaceId));
    }
}
