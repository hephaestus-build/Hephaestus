package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.GitLabGeneralWords;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.spi.ToolChangeEvidence;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What the evidence of a review shows of a GitLab issue or merge request. GitLab names no single check runs for the
 * head, so {@link Work#checks} is always empty.
 */
@Component
@RequiredArgsConstructor
class GitLabChangeEvidence implements ToolChangeEvidence {
    private static final String WORK = """
            SELECT w.id,w.provider_id,p.id AS project_id,p.path_with_namespace,p.web_url AS project_url,w.web_url,w.iid,w.title,
                w.draft,w.target_branch,w.source_branch,w.head_sha,w.read_whole_at,w.pipeline_status,w.pipeline_sha,
                w.merge_status,w.discussions_read_whole,w.discussions_unstored_notes,w.discussions_observed_at
            FROM item i
            JOIN item owner ON owner.workspace_id=i.workspace_id
                AND owner.removed_at IS NULL AND owner.id=CASE WHEN i.kind=:review THEN i.parent_id ELSE i.id END
                AND owner.kind=CASE WHEN i.kind=:review THEN :change ELSE i.kind END
            JOIN (SELECT :issue AS kind,id,provider_id,project_id,web_url,iid,title,false AS draft,NULL AS target_branch,
                    NULL AS source_branch,NULL AS head_sha,read_whole_at,NULL AS pipeline_status,NULL AS pipeline_sha,
                    NULL AS merge_status,discussions_read_whole,discussions_unstored_notes,discussions_observed_at
                FROM gitlab.issue WHERE deleted_at IS NULL AND NOT authored_text_erased AND NOT confidential
                UNION ALL SELECT :change,id,provider_id,project_id,web_url,iid,title,draft,target_branch,
                    source_branch,head_sha,read_whole_at,head_pipeline_status,head_pipeline_sha,
                    detailed_merge_status,discussions_read_whole,discussions_unstored_notes,discussions_observed_at
                FROM gitlab.merge_request WHERE deleted_at IS NULL AND NOT authored_text_erased) w
                ON w.id=owner.source_id AND w.kind=owner.kind
            JOIN item parent ON parent.workspace_id=owner.workspace_id
                AND parent.id=owner.parent_id AND parent.source_id=w.project_id AND parent.kind=:repository
                AND parent.removed_at IS NULL
            JOIN gitlab.project p ON p.id=w.project_id AND p.provider_id=w.provider_id
            WHERE i.workspace_id=:workspaceId AND i.id=:itemId AND EXISTS (SELECT FROM item_reader held WHERE held.item_id=i.id
              AND held.connection_id=:connectionId AND held.ended_at IS NULL) AND i.source_tool=:tool
                AND i.removed_at IS NULL AND length(w.title)<=512 AND length(p.path_with_namespace)<=512
                AND (i.kind<>:review
                    OR EXISTS (SELECT 1 FROM gitlab.approval a WHERE a.id=i.source_id AND a.merge_request_id=w.id)
                    OR EXISTS (SELECT 1 FROM gitlab.discussion d WHERE d.id=i.source_id AND d.merge_request_id=w.id))
            """;

    /** The note is on the changes of a merge request that this connection of the workspace holds. */
    private static final String NOTES = """
            FROM item i JOIN gitlab.merge_request w ON w.id=i.source_id
            JOIN gitlab.note n ON n.merge_request_id=w.id AND (n.new_path IS NOT NULL OR n.old_path IS NOT NULL)
            LEFT JOIN gitlab.discussion d ON d.id=n.discussion_id AND d.merge_request_id=w.id
            WHERE i.workspace_id=:workspaceId AND EXISTS (SELECT FROM item_reader held WHERE held.item_id=i.id
              AND held.connection_id=:connectionId AND held.ended_at IS NULL) AND i.kind=:change AND i.removed_at IS NULL
                AND w.id=:changeId
            """;

    private final JdbcClient jdbc;

    @Override
    public Optional<Work> work(long workspaceId, long connectionId, long itemId, String tool, boolean header) {
        if (!IntegrationKind.GITLAB.name().equals(tool)) return Optional.empty();
        return jdbc.sql(WORK)
                .param("workspaceId", workspaceId)
                .param("connectionId", connectionId)
                .param("itemId", itemId)
                .param("tool", tool)
                .param("review", ScmItemEvents.PULL_REQUEST_REVIEW.value())
                .param("change", ScmItemEvents.PULL_REQUEST.value())
                .param("issue", ScmItemEvents.ISSUE.value())
                .param("repository", ScmItemEvents.REPOSITORY.value())
                .query((rs, row) -> work(rs))
                .optional();
    }

    private static Work work(ResultSet rs) throws SQLException {
        String pipelineSha = rs.getString("pipeline_sha");
        var state = GitLabGeneralWords.checks(pipelineSha, rs.getString("pipeline_status"));
        return new Work(
                rs.getLong("id"),
                rs.getLong("provider_id"),
                rs.getLong("project_id"),
                Objects.requireNonNull(rs.getString("path_with_namespace")),
                rs.getString("project_url"),
                rs.getString("web_url"),
                rs.getInt("iid"),
                Objects.requireNonNull(rs.getString("title")),
                rs.getBoolean("draft"),
                rs.getString("target_branch"),
                rs.getString("source_branch"),
                rs.getString("head_sha"),
                instant(rs, "read_whole_at"),
                null,
                state == null ? null : state.name(),
                pipelineSha,
                GitLabGeneralWords.mergeState(rs.getString("merge_status")),
                rs.getObject("discussions_read_whole", Boolean.class),
                rs.getString("discussions_unstored_notes"),
                instant(rs, "discussions_observed_at"));
    }

    @Override
    public boolean boundedComments(long workspaceId, long connectionId, long changeId) {
        return jdbc.sql("SELECT count(*) BETWEEN 1 AND 48 AND sum(bytes)<=131072 AND bool_and(allowed IS TRUE) FROM ("
                        + "SELECT octet_length(n.body) AS bytes,n.author_id IS NOT NULL AND n.body IS NOT NULL"
                        + " AND NOT n.authored_text_erased AND length(coalesce(n.new_path,n.old_path))<=1024"
                        + " AND d.id IS NOT NULL AS allowed "
                        + NOTES + " LIMIT 49) windowed")
                .param("workspaceId", workspaceId)
                .param("connectionId", connectionId)
                .param("change", ScmItemEvents.PULL_REQUEST.value())
                .param("changeId", changeId)
                .query(Boolean.class)
                .single();
    }

    @Override
    public List<ThreadState> thread(long workspaceId, long connectionId, long changeId, long threadId) {
        return jdbc.sql("""
                        SELECT n.id,d.resolved,d.resolution_changed_at,n.commit_sha,n.web_url,
                            CAST(coalesce(n.line_range #>> '{start,new_line}',n.line_range #>> '{start,old_line}') AS integer) AS start_line
                        """ + NOTES + " AND w.deleted_at IS NULL AND d.id=:threadId AND NOT n.authored_text_erased")
                .param("workspaceId", workspaceId)
                .param("connectionId", connectionId)
                .param("change", ScmItemEvents.PULL_REQUEST.value())
                .param("changeId", changeId)
                .param("threadId", threadId)
                .query((rs, row) -> new ThreadState(
                        rs.getLong("id"),
                        rs.getBoolean("resolved") ? "RESOLVED" : "UNRESOLVED",
                        instant(rs, "resolution_changed_at"),
                        rs.getObject("start_line", Integer.class),
                        rs.getString("commit_sha"),
                        rs.getString("web_url")))
                .list();
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp stored = rs.getTimestamp(column);
        return stored == null ? null : stored.toInstant();
    }
}
