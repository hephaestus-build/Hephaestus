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
        SELECT r.id, r.provider_id, r.native_id AS project_id, w.native_id, w.number, a.native_id AS author_id, r.name_with_owner AS repository
        FROM item i
        JOIN issue w ON w.id=i.source_id AND w.deleted_at IS NULL AND NOT w.retired AND NOT w.hidden_as_confidential
          AND w.issue_type=CASE i.kind WHEN 'scm.pull_request' THEN 'PULL_REQUEST' WHEN 'scm.issue' THEN 'ISSUE' END
        JOIN repository r ON r.id=w.repository_id AND r.provider_id=w.provider_id
        JOIN item parent ON parent.id=i.parent_id AND parent.workspace_id=i.workspace_id
          AND parent.source_tool=i.source_tool
          AND parent.kind='scm.repository' AND parent.source_id=r.id AND parent.removed_at IS NULL
        JOIN "user" a ON a.id=w.author_id AND a.provider_id=r.provider_id AND a.native_id>0
        WHERE i.workspace_id=:workspaceId AND i.id=:itemId AND EXISTS (SELECT FROM item_reader r WHERE r.item_id=i.id AND r.connection_id=:connectionId AND r.ended_at IS NULL)
          AND i.source_id=:sourceId AND i.kind=:kind AND i.source_tool='GITLAB' AND i.removed_at IS NULL
        """)
    Optional<Origin> origin(long workspaceId, long itemId, long connectionId, long sourceId, String kind);
}
