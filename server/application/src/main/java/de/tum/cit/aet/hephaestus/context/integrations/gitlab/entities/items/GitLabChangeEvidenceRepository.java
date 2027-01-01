package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** The queries of {@link GitLabChangeEvidence}. The names of the item kinds are parameters. */
@Transactional(readOnly = true)
interface GitLabChangeEvidenceRepository extends Repository<MergeRequest, Long> {
    /** This connection of the workspace reads the item {@code i} now. */
    String READ_NOW = """
            i.workspace_id=:workspaceId AND i.removed_at IS NULL AND EXISTS (
                SELECT FROM item_connection reads
                JOIN active_connection active ON active.workspace_id=reads.workspace_id
                    AND active.connection_id=reads.connection_id AND active.server_id=reads.server_id AND active.kind='GITLAB'
                WHERE reads.workspace_id=i.workspace_id AND reads.item_id=i.id AND reads.server_id=i.server_id
                    AND reads.connection_id=:connectionId)
            """;

    /** The note {@code n} is on the changes of the merge request {@code w} that this connection reads now. */
    String NOTES = """
            FROM item i JOIN gitlab.merge_request w ON w.server_id=i.server_id AND w.native_id=i.native_number
            JOIN gitlab.note n ON n.merge_request_id=w.id AND (n.new_path IS NOT NULL OR n.old_path IS NOT NULL)
            LEFT JOIN gitlab.discussion d ON d.id=n.discussion_id AND d.merge_request_id=w.id
            WHERE i.kind=:change AND w.id=:changeId AND
            """ + READ_NOW;

    /** The names of the item kinds. */
    record Kinds(String change, String issue, String repository) {}

    @NativeQuery("""
            SELECT DISTINCT v.owner_id FROM (
                SELECT DISTINCT owner_id,workspace_id,connection_id,item_id,address->'address'->>'version' AS sha
                FROM artifact_reference WHERE workspace_id=:workspaceId AND owner_kind='WORK'
                  AND address->'address'->>'part'='change'
            ) v
            JOIN item i ON i.workspace_id=v.workspace_id AND i.id=v.item_id AND i.kind=:change
            JOIN gitlab.merge_request w ON w.server_id=i.server_id AND w.native_id=i.native_number
            WHERE w.head_sha<>v.sha AND w.discussions_read_whole
              AND EXISTS (SELECT FROM artifact_reference head
                  WHERE head.workspace_id=v.workspace_id AND head.item_id=v.item_id AND head.connection_id=v.connection_id
                    AND head.owner_kind='WORK' AND head.address->'address'->>'part'='change'
                    AND head.address->'address'->>'member' IS NULL AND head.address->'address'->>'version'=w.head_sha)
              AND NOT EXISTS (SELECT FROM gitlab.note n WHERE n.merge_request_id=w.id
                     AND (n.discussion_id IS NOT NULL OR n.new_path IS NOT NULL OR n.old_path IS NOT NULL)
                     AND (n.commit_sha=v.sha OR n.commit_sha IS NULL AND (n.new_path IS NOT NULL OR n.old_path IS NOT NULL)))
            ORDER BY v.owner_id LIMIT :limit
            """)
    List<UUID> superseded(long workspaceId, String change, int limit);

    interface WorkRow {
        long getId();

        long getServerId();

        long getProjectId();

        String getPathWithNamespace();

        @Nullable
        String getProjectUrl();

        @Nullable
        String getWebUrl();

        int getIid();

        String getTitle();

        boolean getDraft();

        @Nullable
        String getTargetBranch();

        @Nullable
        String getSourceBranch();

        @Nullable
        String getHeadSha();

        @Nullable
        Instant getReadWholeAt();

        @Nullable
        String getPipelineStatus();

        @Nullable
        String getPipelineSha();

        @Nullable
        String getMergeStatus();

        @Nullable
        Boolean getDiscussionsReadWhole();

        @Nullable
        String getDiscussionsUnstoredNotes();

        @Nullable
        Instant getDiscussionsObservedAt();
    }

    @NativeQuery("""
            SELECT w.id,w.server_id,p.id AS project_id,p.path_with_namespace,p.web_url AS project_url,w.web_url,w.iid,
                w.title,w.draft,w.target_branch,w.source_branch,w.head_sha,w.read_whole_at,w.pipeline_status,w.pipeline_sha,
                w.merge_status,w.discussions_read_whole,w.discussions_unstored_notes,w.discussions_observed_at
            FROM item i
            JOIN item_connection selected ON selected.workspace_id=i.workspace_id AND selected.item_id=i.id
                AND selected.connection_id=:connectionId
            JOIN (SELECT :#{#kinds.issue()} AS kind,id,server_id,native_id,project_id,web_url,iid,title,false AS draft,
                    NULL AS target_branch,NULL AS source_branch,NULL AS head_sha,read_whole_at,NULL AS pipeline_status,
                    NULL AS pipeline_sha,NULL AS merge_status,discussions_read_whole,discussions_unstored_notes,
                    discussions_observed_at,deleted_at IS NOT NULL OR authored_text_erased OR confidential AS hidden
                FROM gitlab.issue
                UNION ALL SELECT :#{#kinds.change()},id,server_id,native_id,project_id,web_url,iid,title,draft,target_branch,
                    source_branch,head_sha,read_whole_at,head_pipeline_status,head_pipeline_sha,
                    detailed_merge_status,discussions_read_whole,discussions_unstored_notes,discussions_observed_at,
                    deleted_at IS NOT NULL OR authored_text_erased
                FROM gitlab.merge_request) w
                ON w.server_id=i.server_id AND w.native_id=i.native_number AND w.kind=i.kind AND NOT w.hidden
            JOIN item parent ON parent.workspace_id=i.workspace_id AND parent.id=selected.parent_item_id
                AND parent.kind=:#{#kinds.repository()} AND parent.removed_at IS NULL
            JOIN gitlab.project p ON p.id=w.project_id AND p.server_id=w.server_id
            WHERE i.id=:itemId AND i.source_tool=:tool AND parent.server_id=p.server_id AND parent.native_number=p.native_id
                AND length(w.title)<=512 AND length(p.path_with_namespace)<=512
                AND
            """ + READ_NOW)
    Optional<WorkRow> findWork(long workspaceId, long connectionId, long itemId, String tool, Kinds kinds);

    @NativeQuery("""
            SELECT count(*) BETWEEN 1 AND 48 AND sum(bytes)<=131072 AND bool_and(allowed IS TRUE) FROM (
                SELECT octet_length(n.body) AS bytes,n.author_id IS NOT NULL AND n.body IS NOT NULL
                    AND NOT n.authored_text_erased AND length(coalesce(n.new_path,n.old_path))<=1024
                    AND d.id IS NOT NULL AS allowed
            """ + NOTES + " LIMIT 49) windowed")
    boolean hasBoundedNotes(long workspaceId, long connectionId, String change, long changeId);

    interface ThreadRow {
        long getId();

        @Nullable
        Boolean getResolved();

        @Nullable
        Instant getResolutionChangedAt();

        @Nullable
        Integer getStartLine();

        @Nullable
        String getCommitSha();

        @Nullable
        String getWebUrl();
    }

    @NativeQuery("""
            SELECT n.id,d.resolved,d.resolution_changed_at,n.commit_sha,n.web_url,
                CAST(coalesce(n.line_range #>> '{start,new_line}',n.line_range #>> '{start,old_line}') AS integer)
                    AS start_line
            """ + NOTES + " AND w.deleted_at IS NULL AND d.id=:threadId AND NOT n.authored_text_erased")
    List<ThreadRow> findThread(long workspaceId, long connectionId, String change, long changeId, long threadId);
}
