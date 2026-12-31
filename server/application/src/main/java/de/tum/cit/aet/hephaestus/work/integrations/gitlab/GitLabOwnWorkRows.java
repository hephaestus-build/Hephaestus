package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Comment;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Person;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Reader;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Work;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.WrittenCommit;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.jdbc.support.SqlArrayValue;

/** The SQL and the rows that the reads of {@link GitLabOwnWork} share. */
final class GitLabOwnWorkRows {
    /**
     * The project {@code p} is one that the workspace follows on its connected server. The path is compared too, so a
     * project that moved is out until the connection knows its new path.
     */
    static final String FOLLOWED = """
             p.provider_id=:provider AND EXISTS (SELECT 1 FROM gitlab.connected_project followed
                JOIN workspace_source_provider source ON source.workspace_id=followed.workspace_id
                    AND source.connection_id=followed.connection_id AND source.provider_id=followed.provider_id
                WHERE followed.workspace_id=:workspace AND followed.provider_id=p.provider_id
                    AND followed.native_id=p.native_id AND followed.path_with_namespace=p.path_with_namespace)
            """;

    /** Work that a developer can be shown. GitLab lets the authors read their own work only where they have access. */
    static final String SHOWN = " w.deleted_at IS NULL AND w.project_id=ANY(:projects) AND " + FOLLOWED;

    static final String ISSUE_COLUMNS = """
             w.id,false AS change,w.iid,w.title,w.web_url,p.id AS project_id,p.path_with_namespace AS project,w.state,
            false AS draft,a.id AS author_id,a.login AS author,a.type AS author_type,w.created_at,w.updated_at,w.closed_at,
            NULL::timestamptz AS merged_at
            """;

    static final String CHANGE_COLUMNS = """
             w.id,true AS change,w.iid,w.title,w.web_url,p.id AS project_id,p.path_with_namespace AS project,w.state,
            w.draft,a.id AS author_id,a.login AS author,a.type AS author_type,w.created_at,w.updated_at,w.closed_at,w.merged_at
            """;

    /** A confidential issue is never shown, not even to its author. */
    static final String ISSUES = """
             FROM (SELECT * FROM gitlab.issue WHERE NOT confidential) w JOIN gitlab.project p ON p.id=w.project_id
            LEFT JOIN "user" a ON a.id=w.author_id
            """;

    static final String CHANGES = """
             FROM gitlab.merge_request w JOIN gitlab.project p ON p.id=w.project_id
            LEFT JOIN "user" a ON a.id=w.author_id
            """;

    /**
     * What a person did to review a merge request: approved it, requested changes, or started a discussion on the
     * changes of somebody else.
     */
    static final String REVIEWS = """
            (SELECT a.id,a.merge_request_id AS change_id,a.user_id AS reviewer_id,'APPROVED' AS verdict,
                a.withdrawn_at IS NOT NULL AS dismissed,a.approved_at AS reviewed_at,NULL AS url,NULL AS commit_sha
            FROM gitlab.approval a
            UNION ALL SELECT 0,r.merge_request_id,r.user_id,'CHANGES_REQUESTED',false,r.state_changed_at,NULL,NULL
            FROM gitlab.reviewer r WHERE r.state='REQUESTED_CHANGES'
            UNION ALL SELECT n.discussion_id,n.merge_request_id,n.author_id,'COMMENTED',false,n.created_at,n.web_url,
                n.commit_sha
            FROM gitlab.note n JOIN gitlab.merge_request m ON m.id=n.merge_request_id
            WHERE n.discussion_id IS NOT NULL AND (n.new_path IS NOT NULL OR n.old_path IS NOT NULL)
                AND n.author_id IS DISTINCT FROM m.author_id
                AND NOT EXISTS (SELECT 1 FROM gitlab.note earlier WHERE earlier.discussion_id=n.discussion_id
                    AND (earlier.created_at,earlier.native_id)<(n.created_at,n.native_id))) review
            """;

    /** The reviewer {@code r} still owes a verdict. A row without a state waits until the reviewer approved. */
    static final String AWAITED = """
            (r.state NOT IN ('APPROVED','REQUESTED_CHANGES') OR (r.state IS NULL AND NOT EXISTS (
                SELECT 1 FROM gitlab.approval standing WHERE standing.merge_request_id=r.merge_request_id
                    AND standing.user_id=r.user_id AND standing.withdrawn_at IS NULL)))
            """;

    /** The sorted names of the labels of the issue {@code w}. */
    static final String ISSUE_LABELS = """
            ARRAY(SELECT l.name::text FROM gitlab.issue_label il JOIN gitlab.label l ON l.id=il.label_id
                WHERE il.issue_id=w.id ORDER BY l.name) AS labels
            """;

    static final String LATEST = " ORDER BY coalesce(w.updated_at,w.created_at) DESC NULLS LAST,w.id DESC LIMIT :limit";

    private GitLabOwnWorkRows() {}

    static StatementSpec scoped(StatementSpec sql, long workspaceId, Reader reader, Feature... needed) {
        return sql.param("workspace", workspaceId)
                .param("provider", reader.providerId())
                .param("users", bigints(reader.userIds()))
                .param("projects", bigints(reader.repositories(needed)));
    }

    static SqlArrayValue bigints(Collection<Long> ids) {
        return new SqlArrayValue("bigint", ids.toArray());
    }

    /** The projects whose code the developer can read. */
    static Set<Long> code(Reader reader) {
        return reader.repositories(Feature.CHANGES, Feature.FILES);
    }

    static Work work(ResultSet rs, Set<Long> code) throws SQLException {
        boolean change = rs.getBoolean("change");
        String state = rs.getString("state");
        boolean merged = "merged".equals(state);
        return new Work(
                rs.getLong("id"),
                change,
                rs.getInt("iid"),
                rs.getString("title"),
                rs.getString("web_url"),
                rs.getLong("project_id"),
                rs.getString("project"),
                state(state),
                rs.getBoolean("draft"),
                merged,
                person(rs, "author_id", "author", "author_type"),
                instant(rs, "created_at"),
                instant(rs, "updated_at"),
                instant(rs, "closed_at"),
                instant(rs, "merged_at"),
                change && code.contains(rs.getLong("project_id")));
    }

    /** GitLab locks a merge request only while it merges it, so a locked one is still open. */
    private static @Nullable String state(@Nullable String word) {
        if (word == null) return null;
        return switch (word) {
            case "closed" -> "CLOSED";
            case "merged" -> "MERGED";
            default -> "OPEN";
        };
    }

    static @Nullable Person person(ResultSet rs, String id, String login, String type) throws SQLException {
        Long known = rs.getObject(id, Long.class);
        return known == null ? null : new Person(known, rs.getString(login), "BOT".equals(rs.getString(type)));
    }

    static Comment comment(ResultSet rs) throws SQLException {
        return new Comment(
                rs.getLong("native_id"),
                person(rs, "author_id", "author", "author_type"),
                rs.getString("body"),
                instant(rs, "created_at"),
                rs.getString("web_url"));
    }

    static WrittenCommit commit(ResultSet rs) throws SQLException {
        return new WrittenCommit(
                Objects.requireNonNull(rs.getString("project")),
                Objects.requireNonNull(rs.getString("sha")),
                rs.getString("message"),
                rs.getString("html_url"),
                instant(rs, "authored_at"));
    }

    static List<String> strings(ResultSet rs, String column) throws SQLException {
        var stored = rs.getArray(column);
        return stored == null ? List.of() : List.of((String[]) stored.getArray());
    }

    static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp stored = rs.getTimestamp(column);
        return stored == null ? null : stored.toInstant();
    }
}
