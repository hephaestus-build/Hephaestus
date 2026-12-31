package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;

/** The queries of {@link GitLabChangeEvidence}. The names of the item kinds are parameters. */
interface GitLabChangeEvidenceRepository extends Repository<MergeRequest, Long> {
    /** This connection of the workspace reads the item {@code i} now. */
    String READ_NOW = """
            i.workspace_id=:workspaceId AND i.removed_at IS NULL AND EXISTS (SELECT FROM item_reader reads
                WHERE reads.item_id=i.id AND reads.connection_id=:connectionId AND reads.ended_at IS NULL)
            """;

    /** The note {@code n} is on the changes of the merge request {@code w} that this connection reads now. */
    String NOTES = """
            FROM item i JOIN gitlab.merge_request w ON w.id=i.source_id
            JOIN gitlab.note n ON n.merge_request_id=w.id AND (n.new_path IS NOT NULL OR n.old_path IS NOT NULL)
            LEFT JOIN gitlab.discussion d ON d.id=n.discussion_id AND d.merge_request_id=w.id
            WHERE i.kind=:change AND w.id=:changeId AND
            """ + READ_NOW;

    /** The names of the item kinds. */
    record Kinds(String review, String change, String issue, String repository) {}

    interface WorkRow {
        long getId();

        long getProviderId();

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
            SELECT w.id,w.provider_id,p.id AS project_id,p.path_with_namespace,p.web_url AS project_url,w.web_url,w.iid,
                w.title,w.draft,w.target_branch,w.source_branch,w.head_sha,w.read_whole_at,w.pipeline_status,w.pipeline_sha,
                w.merge_status,w.discussions_read_whole,w.discussions_unstored_notes,w.discussions_observed_at
            FROM item i
            JOIN item owner ON owner.workspace_id=i.workspace_id AND owner.removed_at IS NULL
                AND owner.id=CASE WHEN i.kind=:#{#kinds.review()} THEN i.parent_id ELSE i.id END
                AND owner.kind=CASE WHEN i.kind=:#{#kinds.review()} THEN :#{#kinds.change()} ELSE i.kind END
            JOIN (SELECT :#{#kinds.issue()} AS kind,id,provider_id,project_id,web_url,iid,title,false AS draft,
                    NULL AS target_branch,NULL AS source_branch,NULL AS head_sha,read_whole_at,NULL AS pipeline_status,
                    NULL AS pipeline_sha,NULL AS merge_status,discussions_read_whole,discussions_unstored_notes,
                    discussions_observed_at
                FROM gitlab.issue WHERE deleted_at IS NULL AND NOT authored_text_erased AND NOT confidential
                UNION ALL SELECT :#{#kinds.change()},id,provider_id,project_id,web_url,iid,title,draft,target_branch,
                    source_branch,head_sha,read_whole_at,head_pipeline_status,head_pipeline_sha,
                    detailed_merge_status,discussions_read_whole,discussions_unstored_notes,discussions_observed_at
                FROM gitlab.merge_request WHERE deleted_at IS NULL AND NOT authored_text_erased) w
                ON w.id=owner.source_id AND w.kind=owner.kind
            JOIN item parent ON parent.workspace_id=owner.workspace_id AND parent.id=owner.parent_id
                AND parent.source_id=w.project_id AND parent.kind=:#{#kinds.repository()} AND parent.removed_at IS NULL
            JOIN gitlab.project p ON p.id=w.project_id AND p.provider_id=w.provider_id
            WHERE i.id=:itemId AND i.source_tool=:tool
                AND length(w.title)<=512 AND length(p.path_with_namespace)<=512
                AND (i.kind<>:#{#kinds.review()}
                    OR EXISTS (SELECT 1 FROM gitlab.approval a WHERE a.id=i.source_id AND a.merge_request_id=w.id)
                    OR EXISTS (SELECT 1 FROM gitlab.discussion d WHERE d.id=i.source_id AND d.merge_request_id=w.id))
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
