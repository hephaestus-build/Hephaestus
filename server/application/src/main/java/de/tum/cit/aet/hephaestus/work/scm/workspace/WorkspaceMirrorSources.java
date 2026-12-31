package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;

/** A purge includes stopped projects with live items and monitors left by a disconnected source. */
interface WorkspaceMirrorSources extends org.springframework.data.repository.Repository<Repository, Long> {

    @Query(
            value = "SELECT organization_id FROM workspace_organization WHERE workspace_id = :workspaceId",
            nativeQuery = true)
    List<Long> organizationIds(long workspaceId);

    /** A null connection selects the whole workspace. Paths can change before either copy records the rename. */
    @Query(value = """
            SELECT r.id FROM repository_to_monitor m JOIN repository r
              ON r.provider_id = m.provider_id AND r.native_id = m.native_id
            WHERE m.workspace_id = :workspaceId
              AND (CAST(:connectionId AS bigint) IS NULL OR m.connection_id = :connectionId)
            UNION
            SELECT i.source_id FROM item i
            WHERE i.workspace_id = :workspaceId
              AND (CAST(:connectionId AS bigint) IS NULL OR EXISTS (
                SELECT FROM item_connection c WHERE c.item_id = i.id AND c.connection_id = :connectionId AND c.ended_at IS NULL))
              AND i.kind = 'scm.repository' AND i.parent_id IS NULL AND i.source_id IS NOT NULL AND i.removed_at IS NULL
            ORDER BY id
            """, nativeQuery = true)
    List<Long> repositoryIds(long workspaceId, @Nullable Long connectionId);
}
