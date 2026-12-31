package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRepository.WorkRow;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Comment;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Person;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Reader;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Work;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.WrittenCommit;
import java.time.Instant;
import java.util.Collection;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** The SQL and the rows that the queries of {@link GitLabOwnWork} share. */
final class GitLabOwnWorkRows {
    /**
     * The project {@code p} is one that the workspace follows on its connected server. The path is compared too, so a
     * project that moved is out until the connection knows its new path.
     */
    static final String FOLLOWED = """
             p.provider_id=:provider AND EXISTS (SELECT 1 FROM gitlab.connected_project followed
                JOIN workspace_source_provider source ON source.workspace_id=followed.workspace_id
                    AND source.connection_id=followed.connection_id AND source.provider_id=followed.provider_id
                WHERE followed.workspace_id=:workspaceId AND followed.provider_id=p.provider_id
                    AND followed.native_id=p.native_id AND followed.path_with_namespace=p.path_with_namespace)
            """;

    /** The developer is the author of {@code w}. */
    static final String OWN = " w.author_id=ANY(CAST(:users AS bigint[])) AND ";

    /** Work that a developer can be shown. GitLab lets the authors read their own work only where they have access. */
    static final String SHOWN =
            " w.deleted_at IS NULL AND w.project_id=ANY(CAST(:projects AS bigint[])) AND " + FOLLOWED;

    static final String ISSUE_COLUMNS = """
             w.id,false AS change,w.iid,w.title,w.web_url,p.id AS project_id,p.path_with_namespace AS project,w.state,
            false AS draft,a.id AS author_id,a.login AS author,a.type AS author_type,w.created_at,w.updated_at,w.closed_at,
            CAST(NULL AS timestamptz) AS merged_at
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
            ARRAY(SELECT CAST(l.name AS text) FROM gitlab.issue_label il JOIN gitlab.label l ON l.id=il.label_id
                WHERE il.issue_id=w.id ORDER BY l.name) AS labels
            """;

    private GitLabOwnWorkRows() {}

    /** A person of GitLab: {@code author} is the username. */
    interface AuthorRow {
        @Nullable
        Long getAuthorId();

        @Nullable
        String getAuthor();

        @Nullable
        String getAuthorType();
    }

    interface NoteRow extends AuthorRow {
        long getNativeId();

        @Nullable
        String getBody();

        @Nullable
        Instant getCreatedAt();

        @Nullable
        String getWebUrl();
    }

    interface CommitRow {
        String getProject();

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

    /** The projects whose code the developer can read. */
    static Set<Long> code(Reader reader) {
        return reader.repositories(Feature.CHANGES, Feature.FILES);
    }

    static Work issue(WorkRow row) {
        return work(row, Set.of());
    }

    static Work work(WorkRow row, Set<Long> code) {
        String state = row.getState();
        return new Work(
                row.getId(),
                row.getChange(),
                row.getIid(),
                row.getTitle(),
                row.getWebUrl(),
                row.getProjectId(),
                row.getProject(),
                state(state),
                row.getDraft(),
                "merged".equals(state),
                author(row),
                row.getCreatedAt(),
                row.getUpdatedAt(),
                row.getClosedAt(),
                row.getMergedAt(),
                row.getChange() && code.contains(row.getProjectId()));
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

    static @Nullable Person author(AuthorRow row) {
        return person(row.getAuthorId(), row.getAuthor(), row.getAuthorType());
    }

    static @Nullable Person person(@Nullable Long id, @Nullable String username, @Nullable String type) {
        return id == null ? null : new Person(id, username, "BOT".equals(type));
    }

    static Comment comment(NoteRow row) {
        return new Comment(row.getNativeId(), author(row), row.getBody(), row.getCreatedAt(), row.getWebUrl());
    }

    static WrittenCommit commit(CommitRow row) {
        return new WrittenCommit(
                row.getProject(), row.getSha(), row.getMessage(), row.getHtmlUrl(), row.getAuthoredAt());
    }
}
