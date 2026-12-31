package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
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

/** What the evidence of a review shows of a GitHub issue or pull request. */
@Component
@RequiredArgsConstructor
class GitHubChangeEvidence implements ToolChangeEvidence {
    /** This connection of the workspace reads the item {@code i} now. */
    private static final String READ_NOW = """
            i.workspace_id=:workspaceId AND i.removed_at IS NULL AND EXISTS (SELECT FROM item_reader reads
                WHERE reads.item_id=i.id AND reads.connection_id=:connectionId AND reads.ended_at IS NULL)
            """;

    private static final String WORK = """
            SELECT w.id,w.provider_id,r.id AS repository_id,r.name_with_owner,r.html_url AS repository_url,w.html_url,
                w.number,w.title,w.draft,w.base_ref_name,w.head_ref_name,w.head_sha,w.read_whole_at,
                CASE WHEN :header AND octet_length(CAST(w.checks_runs AS text))<=131072
                    THEN CAST(w.checks_runs AS text) END AS checks_runs,
                w.checks_state,w.checks_sha,w.merge_state_status,w.discussion_read_whole,w.discussions_observed_at
            FROM item i
            JOIN item owner ON owner.workspace_id=i.workspace_id AND owner.removed_at IS NULL
                AND owner.id=CASE WHEN i.kind=:review THEN i.parent_id ELSE i.id END
                AND owner.kind=CASE WHEN i.kind=:review THEN :change ELSE i.kind END
            JOIN (SELECT :issue AS kind,id,provider_id,repository_id,html_url,number,title,false AS draft,
                    NULL AS base_ref_name,NULL AS head_ref_name,NULL AS head_sha,CAST(NULL AS timestamptz) AS read_whole_at,
                    CAST(NULL AS jsonb) AS checks_runs,NULL AS checks_state,NULL AS checks_sha,
                    NULL AS merge_state_status,discussion_read_whole,discussions_observed_at
                FROM github.issue WHERE deleted_at IS NULL AND NOT authored_text_erased
                UNION ALL SELECT :change,id,provider_id,repository_id,html_url,number,title,coalesce(draft,false),
                    base_ref_name,head_ref_name,head_sha,read_whole_at,checks_runs,checks_state,checks_sha,
                    merge_state_status,discussion_read_whole,discussions_observed_at
                FROM github.pull_request WHERE deleted_at IS NULL AND NOT authored_text_erased) w
                ON w.id=owner.source_id AND w.kind=owner.kind
            JOIN item parent ON parent.workspace_id=owner.workspace_id AND parent.id=owner.parent_id
                AND parent.source_id=w.repository_id AND parent.kind=:repository AND parent.removed_at IS NULL
            JOIN github.repository r ON r.id=w.repository_id AND r.provider_id=w.provider_id
            WHERE i.id=:itemId AND i.source_tool=:tool AND length(w.title)<=512 AND length(r.name_with_owner)<=512
                AND (i.kind<>:review OR EXISTS (SELECT 1 FROM github.review v
                    WHERE v.id=i.source_id AND v.provider_id=w.provider_id AND v.pull_request_id=w.id))
                AND
            """ + READ_NOW;

    private static final String ON_CHANGE = " i.kind=:change AND w.id=:changeId AND " + READ_NOW;

    /** Only its author can read a comment of a review that is not submitted. */
    private static final String SUBMITTED = """
             EXISTS (SELECT 1 FROM github.review v WHERE v.id=c.review_id AND v.provider_id=c.provider_id
                AND v.pull_request_id=c.pull_request_id AND v.state NOT IN ('PENDING','UNKNOWN'))
            """;

    private static final String BOUNDED = """
            SELECT count(*) BETWEEN 1 AND 48 AND sum(bytes)<=131072 AND bool_and(allowed IS TRUE) FROM (
                SELECT octet_length(c.body)+coalesce(octet_length(c.diff_hunk),0) AS bytes,
                    c.provider_id=w.provider_id AND c.author_id IS NOT NULL AND c.body IS NOT NULL
                    AND NOT c.authored_text_erased AND length(c.path)<=1024 AND t.id IS NOT NULL
                    AND t.provider_id=w.provider_id AND t.pull_request_id=w.id
                    AND (c.in_reply_to_id IS NULL OR (answered.pull_request_id=w.id AND answered.thread_id=t.id
                        AND answered.provider_id=w.provider_id))
                    AND
            """ + SUBMITTED + """
                    AS allowed
                FROM item i JOIN github.pull_request w ON w.id=i.source_id
                JOIN github.review_comment c ON c.pull_request_id=w.id
                LEFT JOIN github.review_thread t ON t.id=c.thread_id
                LEFT JOIN github.review_comment answered ON answered.id=c.in_reply_to_id
                WHERE
            """ + ON_CHANGE + " LIMIT 49) windowed";

    private static final String THREAD = """
            SELECT c.id,t.state,t.resolution_changed_at,c.start_line,c.original_commit_id,c.html_url
            FROM item i JOIN github.pull_request w ON w.id=i.source_id AND w.deleted_at IS NULL
            JOIN github.review_thread t ON t.pull_request_id=w.id AND t.provider_id=w.provider_id
            JOIN github.review_comment c ON c.thread_id=t.id AND c.pull_request_id=w.id AND c.provider_id=w.provider_id
            WHERE t.id=:threadId AND NOT c.authored_text_erased AND
            """ + SUBMITTED + " AND " + ON_CHANGE;

    private final JdbcClient jdbc;

    @Override
    public Optional<Work> work(long workspaceId, long connectionId, long itemId, String tool, boolean header) {
        if (!IntegrationKind.GITHUB.name().equals(tool)) return Optional.empty();
        return jdbc.sql(WORK)
                .param("workspaceId", workspaceId)
                .param("connectionId", connectionId)
                .param("itemId", itemId)
                .param("tool", tool)
                .param("header", header)
                .param("review", ScmItemEvents.PULL_REQUEST_REVIEW.value())
                .param("change", ScmItemEvents.PULL_REQUEST.value())
                .param("issue", ScmItemEvents.ISSUE.value())
                .param("repository", ScmItemEvents.REPOSITORY.value())
                .query((rs, row) -> new Work(
                        rs.getLong("id"),
                        rs.getLong("provider_id"),
                        rs.getLong("repository_id"),
                        Objects.requireNonNull(rs.getString("name_with_owner")),
                        rs.getString("repository_url"),
                        rs.getString("html_url"),
                        rs.getInt("number"),
                        Objects.requireNonNull(rs.getString("title")),
                        rs.getBoolean("draft"),
                        rs.getString("base_ref_name"),
                        rs.getString("head_ref_name"),
                        rs.getString("head_sha"),
                        instant(rs, "read_whole_at"),
                        rs.getString("checks_runs"),
                        rs.getString("checks_state"),
                        rs.getString("checks_sha"),
                        rs.getString("merge_state_status"),
                        rs.getObject("discussion_read_whole", Boolean.class),
                        null,
                        instant(rs, "discussions_observed_at")))
                .optional();
    }

    @Override
    public boolean boundedComments(long workspaceId, long connectionId, long changeId) {
        return onChange(BOUNDED, workspaceId, connectionId, changeId)
                .query(Boolean.class)
                .single();
    }

    @Override
    public List<ThreadState> thread(long workspaceId, long connectionId, long changeId, long threadId) {
        return onChange(THREAD, workspaceId, connectionId, changeId)
                .param("threadId", threadId)
                .query((rs, row) -> new ThreadState(
                        rs.getLong("id"),
                        Objects.requireNonNull(rs.getString("state")),
                        instant(rs, "resolution_changed_at"),
                        rs.getObject("start_line", Integer.class),
                        rs.getString("original_commit_id"),
                        rs.getString("html_url")))
                .list();
    }

    private JdbcClient.StatementSpec onChange(String sql, long workspaceId, long connectionId, long changeId) {
        return jdbc.sql(sql)
                .param("workspaceId", workspaceId)
                .param("connectionId", connectionId)
                .param("change", ScmItemEvents.PULL_REQUEST.value())
                .param("changeId", changeId);
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp stored = rs.getTimestamp(column);
        return stored == null ? null : stored.toInstant();
    }
}
