package de.tum.cit.aet.hephaestus.work.integrations.github;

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
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.jdbc.support.SqlArrayValue;

/** The SQL and the rows that the reads of {@link GitHubOwnWork} share. */
final class GitHubOwnWorkRows {
    /**
     * The repository {@code r} is one that the workspace monitors on its connected server. The path is compared too, so
     * a repository that moved is out until the connection knows its new path.
     */
    static final String FOLLOWED = """
             r.provider_id=:provider AND EXISTS (SELECT 1 FROM github.connected_repository followed
                JOIN workspace_source_provider source ON source.workspace_id=followed.workspace_id
                    AND source.connection_id=followed.connection_id AND source.provider_id=followed.provider_id
                WHERE followed.workspace_id=:workspace AND followed.provider_id=r.provider_id
                    AND followed.native_id=r.native_id AND followed.name_with_owner=r.name_with_owner)
            """;

    /** Work in a monitored repository that is not removed. For the developer's own work this is enough. */
    static final String MONITORED = " w.deleted_at IS NULL AND " + FOLLOWED;

    /** Work of anybody in the repositories that the developer can read. */
    static final String READABLE = " w.repository_id=ANY(:repositories) AND " + MONITORED;

    /** Work that a developer can be shown. On GitHub the authors always see their own work. */
    static final String SHOWN = " (w.repository_id=ANY(:repositories) OR w.author_id=ANY(:users)) AND " + MONITORED;

    static final String ISSUE_COLUMNS = """
             w.id,false AS change,w.number,w.title,w.html_url,r.id AS repository_id,r.name_with_owner AS repository,w.state,
            false AS draft,false AS merged,a.id AS author_id,a.login AS author,a.type AS author_type,w.created_at,
            w.updated_at,w.closed_at,NULL::timestamptz AS merged_at
            """;

    static final String CHANGE_COLUMNS = """
             w.id,true AS change,w.number,w.title,w.html_url,r.id AS repository_id,r.name_with_owner AS repository,w.state,
            w.draft,w.merged,a.id AS author_id,a.login AS author,a.type AS author_type,w.created_at,
            w.updated_at,w.closed_at,w.merged_at
            """;

    static final String ISSUES = """
             FROM github.issue w JOIN github.repository r ON r.id=w.repository_id
            LEFT JOIN "user" a ON a.id=w.author_id
            """;

    static final String CHANGES = """
             FROM github.pull_request w JOIN github.repository r ON r.id=w.repository_id
            LEFT JOIN "user" a ON a.id=w.author_id
            """;

    /** The comment {@code c} in the code belongs to a submitted review of its own pull request. */
    static final String SUBMITTED = """
             EXISTS (SELECT 1 FROM github.review linked WHERE linked.id=c.review_id
                AND linked.provider_id=c.provider_id AND linked.pull_request_id=c.pull_request_id
                AND linked.state NOT IN ('PENDING','UNKNOWN'))
            """;

    /** The sorted names of the labels of the issue {@code w}. */
    static final String ISSUE_LABELS = """
            ARRAY(SELECT l.name::text FROM github.issue_label il JOIN github.label l ON l.id=il.label_id
                WHERE il.issue_id=w.id ORDER BY l.name) AS labels
            """;

    static final String LATEST = " ORDER BY coalesce(w.updated_at,w.created_at) DESC NULLS LAST,w.id DESC LIMIT :limit";

    private GitHubOwnWorkRows() {}

    /** @param needed the features that work of other people needs */
    static StatementSpec scoped(StatementSpec sql, long workspaceId, Reader reader, Feature... needed) {
        return sql.param("workspace", workspaceId)
                .param("provider", reader.providerId())
                .param("users", bigints(reader.userIds()))
                .param("repositories", bigints(reader.repositories(needed)));
    }

    static SqlArrayValue bigints(Collection<Long> ids) {
        return new SqlArrayValue("bigint", ids.toArray());
    }

    static Work work(ResultSet rs) throws SQLException {
        boolean change = rs.getBoolean("change");
        Instant mergedAt = instant(rs, "merged_at");
        return new Work(
                rs.getLong("id"),
                change,
                rs.getInt("number"),
                rs.getString("title"),
                rs.getString("html_url"),
                rs.getLong("repository_id"),
                rs.getString("repository"),
                rs.getString("state"),
                rs.getBoolean("draft"),
                rs.getBoolean("merged") || mergedAt != null,
                person(rs, "author_id", "author", "author_type"),
                instant(rs, "created_at"),
                instant(rs, "updated_at"),
                instant(rs, "closed_at"),
                mergedAt,
                change);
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
                rs.getString("html_url"));
    }

    static WrittenCommit commit(ResultSet rs) throws SQLException {
        return new WrittenCommit(
                Objects.requireNonNull(rs.getString("repository")),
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
