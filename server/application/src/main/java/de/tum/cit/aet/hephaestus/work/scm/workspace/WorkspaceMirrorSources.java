package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;

interface WorkspaceMirrorSources extends org.springframework.data.repository.Repository<Repository, Long> {

    @Query(
            value = "SELECT organization_id FROM workspace_organization WHERE workspace_id = :workspaceId",
            nativeQuery = true)
    List<Long> organizationIds(long workspaceId);

    /** The stored repositories whose item is live in the workspace. A null connection selects all of them. */
    @Query(value = """
            SELECT DISTINCT i.source_id FROM item i
            WHERE i.workspace_id = :workspaceId
              AND (CAST(:connectionId AS bigint) IS NULL OR i.connection_id = :connectionId)
              AND i.kind = 'scm.repository' AND i.parent_id IS NULL AND i.source_id IS NOT NULL AND i.removed_at IS NULL
            """, nativeQuery = true)
    List<Long> repositoryIds(long workspaceId, @Nullable Long connectionId);
}
