package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.work.item.Item;
import java.util.Optional;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface GitLabWorkRepository extends Repository<Item, Long> {
    record Origin(
            long workId,
            long repositoryId,
            long providerId,
            long projectId,
            long nativeId,
            int iid,
            long authorId,
            String repository) {}

    @NativeQuery("""
        SELECT w.id,p.id, p.provider_id, p.native_id AS project_id, w.native_id, w.iid, a.native_id AS author_id,
               p.path_with_namespace AS repository
        FROM item i
        JOIN (SELECT id,'gitlab.work_item' AS kind,provider_id,project_id,native_id,iid,author_id FROM gitlab.issue
              WHERE deleted_at IS NULL AND NOT confidential
            UNION ALL SELECT id,'gitlab.merge_request',provider_id,project_id,native_id,iid,author_id FROM gitlab.merge_request
              WHERE deleted_at IS NULL) w ON w.provider_id=i.server_id AND CAST(w.native_id AS text)=i.native_id AND w.kind=i.kind
        JOIN gitlab.project p ON p.id=w.project_id AND p.provider_id=w.provider_id
        JOIN item_connection held ON held.workspace_id=i.workspace_id AND held.item_id=i.id AND held.connection_id=:connectionId
        JOIN item parent ON parent.id=held.parent_item_id AND parent.workspace_id=i.workspace_id
          AND parent.source_tool=i.source_tool
          AND parent.kind='gitlab.project' AND parent.native_id=CAST(p.native_id AS text) AND parent.server_id=p.provider_id AND parent.removed_at IS NULL
        JOIN "user" a ON a.id=w.author_id AND a.provider_id=p.provider_id AND a.native_id>0
        WHERE i.workspace_id=:workspaceId AND i.id=:itemId
          AND i.kind=:kind AND i.source_tool='GITLAB' AND i.removed_at IS NULL
        """)
    Optional<Origin> origin(long workspaceId, long itemId, long connectionId, String kind);
}
