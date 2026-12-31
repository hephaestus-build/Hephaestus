package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.work.item.Item;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface WorkspaceMirrorSources extends Repository<Item, Long> {
    /** The stored repositories whose item is live in the workspace. A null connection selects all of them. */
    @Query(value = """
            SELECT DISTINCT i.source_id FROM item i
            WHERE i.workspace_id = :workspaceId
              AND (CAST(:connectionId AS bigint) IS NULL OR EXISTS (
                SELECT FROM item_connection c WHERE c.item_id = i.id AND c.connection_id = :connectionId AND c.ended_at IS NULL))
              AND i.kind = 'scm.repository' AND i.parent_id IS NULL AND i.source_id IS NOT NULL AND i.removed_at IS NULL
            """, nativeQuery = true)
    List<Long> repositoryIds(long workspaceId, @Nullable Long connectionId);
}
