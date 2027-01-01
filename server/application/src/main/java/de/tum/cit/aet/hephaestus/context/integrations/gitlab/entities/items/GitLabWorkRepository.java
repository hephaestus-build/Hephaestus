package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.item.Item;
import java.util.Optional;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface GitLabWorkRepository extends Repository<Item, Long> {
    record Origin(
            long workId,
            long repositoryId,
            long serverId,
            long projectId,
            long nativeId,
            int iid,
            long authorId,
            String repository) {}

    @NativeQuery("""
        SELECT w.id,p.id, p.server_id, p.native_id AS project_id, w.native_id, w.iid, a.native_number AS author_id,
               p.path_with_namespace AS repository
        FROM item i
        JOIN (SELECT id,'gitlab.work_item' AS kind,server_id,project_id,native_id,iid,author_id,
                deleted_at IS NOT NULL OR confidential AS hidden FROM gitlab.issue
            UNION ALL SELECT id,'gitlab.merge_request',server_id,project_id,native_id,iid,author_id,
                deleted_at IS NOT NULL FROM gitlab.merge_request) w
            ON w.server_id=i.server_id AND w.native_id=i.native_number AND w.kind=i.kind AND NOT w.hidden
        JOIN gitlab.project p ON p.id=w.project_id AND p.server_id=w.server_id
        JOIN item_connection held ON held.workspace_id=i.workspace_id AND held.item_id=i.id AND held.connection_id=:connectionId
        JOIN item parent ON parent.id=held.parent_item_id AND parent.workspace_id=i.workspace_id
          AND parent.source_tool=i.source_tool
          AND parent.kind='gitlab.project' AND parent.native_number=p.native_id AND parent.server_id=p.server_id AND parent.removed_at IS NULL
        JOIN provider_user a ON a.id=w.author_id AND a.server_id=p.server_id AND a.native_number>0
        WHERE i.workspace_id=:workspaceId AND i.id=:itemId
          AND i.kind=:kind AND i.source_tool='GITLAB' AND i.removed_at IS NULL
        """)
    Optional<Origin> origin(long workspaceId, long itemId, long connectionId, String kind);
}
