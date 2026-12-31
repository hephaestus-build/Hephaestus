package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Comment;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Person;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Work;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.WrittenCommit;
import java.time.Instant;
import java.util.Collection;
import org.jspecify.annotations.Nullable;

/** The SQL and the rows that the queries of {@link GitHubOwnWork} share. */
final class GitHubOwnWorkRows {
    /**
     * The repository {@code r} is one that the workspace monitors on its connected server. The path is compared too, so
     * a repository that moved is out until the connection knows its new path.
     */
    static final String FOLLOWED = """
             r.provider_id=:provider AND EXISTS (SELECT 1 FROM github.connected_repository followed
                JOIN workspace_source_provider source ON source.workspace_id=followed.workspace_id
                    AND source.connection_id=followed.connection_id AND source.provider_id=followed.provider_id
                WHERE followed.workspace_id=:workspaceId AND followed.provider_id=r.provider_id
                    AND followed.native_id=r.native_id AND followed.name_with_owner=r.name_with_owner)
            """;

    /** The developer is the author of {@code w}. */
    static final String OWN = " w.author_id=ANY(CAST(:users AS bigint[])) AND ";

    /** Work in a monitored repository that is not removed. For the developer's own work this is enough. */
    static final String MONITORED = " w.deleted_at IS NULL AND " + FOLLOWED;

    /** Work of anybody in the repositories that the developer can read. */
    static final String READABLE = " w.repository_id=ANY(CAST(:repositories AS bigint[])) AND " + MONITORED;

    /** Work that a developer can be shown. On GitHub the authors always see their own work. */
    static final String SHOWN = """
             (w.repository_id=ANY(CAST(:repositories AS bigint[])) OR w.author_id=ANY(CAST(:users AS bigint[]))) AND
            """ + MONITORED;

    static final String ISSUE_COLUMNS = """
             w.id,false AS change,w.number,w.title,w.html_url,r.id AS repository_id,r.name_with_owner AS repository,w.state,
            false AS draft,false AS merged,a.id AS author_id,a.login AS author,a.type AS author_type,w.created_at,
            w.updated_at,w.closed_at,CAST(NULL AS timestamptz) AS merged_at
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
            ARRAY(SELECT CAST(l.name AS text) FROM github.issue_label il JOIN github.label l ON l.id=il.label_id
                WHERE il.issue_id=w.id ORDER BY l.name) AS labels
            """;

    /** Whether the counts of the pull request {@code w} are GitHub's: a stub has zeros that nobody may state. */
    static final String COUNTED = "(w.read_whole_at IS NOT NULL OR w.commits>0) AS counted";

    private GitHubOwnWorkRows() {}

    /** A person of GitHub: {@code author} is the login. */
    interface AuthorRow {
        @Nullable
        Long getAuthorId();

        @Nullable
        String getAuthor();

        @Nullable
        String getAuthorType();
    }

    /** The columns of {@link #ISSUE_COLUMNS} and {@link #CHANGE_COLUMNS}. */
    interface WorkRow extends AuthorRow {
        long getId();

        boolean getChange();

        int getNumber();

        @Nullable
        String getTitle();

        @Nullable
        String getHtmlUrl();

        long getRepositoryId();

        @Nullable
        String getRepository();

        @Nullable
        String getState();

        @Nullable
        Boolean getDraft();

        @Nullable
        Boolean getMerged();

        @Nullable
        Instant getCreatedAt();

        @Nullable
        Instant getUpdatedAt();

        @Nullable
        Instant getClosedAt();

        @Nullable
        Instant getMergedAt();
    }

    interface CommentRow extends AuthorRow {
        long getNativeId();

        @Nullable
        String getBody();

        @Nullable
        Instant getCreatedAt();

        @Nullable
        String getHtmlUrl();
    }

    interface CommitRow {
        String getRepository();

        String getSha();

        @Nullable
        String getMessage();

        @Nullable
        String getHtmlUrl();

        @Nullable
        Instant getAuthoredAt();
    }

    static Long[] ids(Collection<Long> ids) {
        return ids.toArray(Long[]::new);
    }

    static Work work(WorkRow row) {
        return new Work(
                row.getId(),
                row.getChange(),
                row.getNumber(),
                row.getTitle(),
                row.getHtmlUrl(),
                row.getRepositoryId(),
                row.getRepository(),
                row.getState(),
                Boolean.TRUE.equals(row.getDraft()),
                Boolean.TRUE.equals(row.getMerged()) || row.getMergedAt() != null,
                author(row),
                row.getCreatedAt(),
                row.getUpdatedAt(),
                row.getClosedAt(),
                row.getMergedAt(),
                row.getChange());
    }

    static @Nullable Person author(AuthorRow row) {
        return person(row.getAuthorId(), row.getAuthor(), row.getAuthorType());
    }

    static @Nullable Person person(@Nullable Long id, @Nullable String login, @Nullable String type) {
        return id == null ? null : new Person(id, login, "BOT".equals(type));
    }

    static Comment comment(CommentRow row) {
        return new Comment(row.getNativeId(), author(row), row.getBody(), row.getCreatedAt(), row.getHtmlUrl());
    }

    static WrittenCommit commit(CommitRow row) {
        return new WrittenCommit(
                row.getRepository(), row.getSha(), row.getMessage(), row.getHtmlUrl(), row.getAuthoredAt());
    }
}
