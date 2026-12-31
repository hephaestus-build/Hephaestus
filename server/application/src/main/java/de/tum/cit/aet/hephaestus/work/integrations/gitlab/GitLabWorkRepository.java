package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.work.item.Item;
import java.util.Optional;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;

interface GitLabWorkRepository extends Repository<Item, Long> {
    record Origin(
            long repositoryId,
            long providerId,
            long projectId,
            long nativeId,
            int iid,
            long authorId,
            String repository) {}

    @NativeQuery("""
        SELECT p.id, p.provider_id, p.native_id AS project_id, w.native_id, w.iid, a.native_id AS author_id,
               p.path_with_namespace AS repository
        FROM item i
        JOIN (SELECT id,'scm.issue' AS kind,provider_id,project_id,native_id,iid,author_id FROM gitlab.issue
              WHERE deleted_at IS NULL AND NOT confidential
            UNION ALL SELECT id,'scm.pull_request',provider_id,project_id,native_id,iid,author_id FROM gitlab.merge_request
              WHERE deleted_at IS NULL) w ON w.id=i.source_id AND w.kind=i.kind
        JOIN gitlab.project p ON p.id=w.project_id AND p.provider_id=w.provider_id
        JOIN item parent ON parent.id=i.parent_id AND parent.workspace_id=i.workspace_id
          AND parent.source_tool=i.source_tool
          AND parent.kind='scm.repository' AND parent.source_id=p.id AND parent.removed_at IS NULL
        JOIN "user" a ON a.id=w.author_id AND a.provider_id=p.provider_id AND a.native_id>0
        WHERE i.workspace_id=:workspaceId AND i.id=:itemId AND EXISTS (SELECT FROM item_reader held WHERE held.item_id=i.id AND held.connection_id=:connectionId AND held.ended_at IS NULL)
          AND i.source_id=:sourceId AND i.kind=:kind AND i.source_tool='GITLAB' AND i.removed_at IS NULL
        """)
    Optional<Origin> origin(long workspaceId, long itemId, long connectionId, long sourceId, String kind);
}
