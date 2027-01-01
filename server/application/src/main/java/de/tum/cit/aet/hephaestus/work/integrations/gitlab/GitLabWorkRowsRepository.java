package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** The queries of {@link GitLabWorkRows}. */
@Transactional(readOnly = true)
interface GitLabWorkRowsRepository extends Repository<MergeRequest, Long> {
    /** The issues and merge requests of these ids. The two never share a row id. */
    String WORK = """
        WITH work AS (
          SELECT id, provider_id, project_id, 'ISSUE' AS type, 'issue' AS target, author_id, closed_by_id,
            CAST(NULL AS bigint) AS merge_user_id, state, created_at, closed_at, CAST(NULL AS timestamptz) AS merged_at, web_url
          FROM gitlab.issue WHERE id IN (:sourceIds) AND :type = 'ISSUE'
          UNION ALL
          SELECT id, provider_id, project_id, 'PULL_REQUEST', 'pull_request', author_id, closed_by_id,
            merge_user_id, state, created_at, closed_at, merged_at, web_url
          FROM gitlab.merge_request WHERE id IN (:sourceIds) AND :type = 'PULL_REQUEST'
        )
        """;

    /** The first note of a discussion on the changes that somebody other than the author of the merge request began. */
    String REMARK = """
        SELECT d.id, d.merge_request_id, first.author_id, first.created_at, first.web_url
        FROM gitlab.discussion d JOIN gitlab.merge_request m ON m.id = d.merge_request_id
        JOIN LATERAL (SELECT n.* FROM gitlab.note n WHERE n.discussion_id = d.id
            ORDER BY n.created_at, n.native_id LIMIT 1) first ON first.new_path IS NOT NULL OR first.old_path IS NOT NULL
        WHERE d.merge_request_id IN (:sourceIds) AND NOT first.authored_text_erased AND first.author_id IS NOT NULL
          AND first.author_id IS DISTINCT FROM m.author_id
        """;

    @WorkspaceAgnostic("ToolWorkRows is asked only for work that the reader may open")
    @Query("""
        SELECT w FROM GitLabIssue w JOIN FETCH w.project LEFT JOIN FETCH w.milestone LEFT JOIN w.author a
        WHERE w.id = :id AND w.state IS NOT NULL AND w.deletedAt IS NULL AND NOT w.authoredTextErased AND NOT w.confidential
          AND (a.id IS NULL OR FUNCTION('person_identity_erased', a.providerId, CAST(a.nativeId AS String), '') = FALSE)
        """)
    Optional<GitLabIssue> findIssue(long id);

    @WorkspaceAgnostic("ToolWorkRows is asked only for work that the reader may open")
    @Query("""
        SELECT w FROM MergeRequest w JOIN FETCH w.project LEFT JOIN FETCH w.milestone LEFT JOIN w.author a
        WHERE w.id = :id AND w.state IS NOT NULL AND w.deletedAt IS NULL AND NOT w.authoredTextErased
          AND (a.id IS NULL OR FUNCTION('person_identity_erased', a.providerId, CAST(a.nativeId AS String), '') = FALSE)
        """)
    Optional<MergeRequest> findChange(long id);

    @Query("""
        SELECT w FROM GitLabIssue w JOIN FETCH w.project LEFT JOIN FETCH w.milestone
        WHERE w.id IN :ids AND w.deletedAt IS NULL AND NOT w.authoredTextErased AND NOT w.confidential
          AND EXISTS (SELECT 1 FROM Item admitted JOIN ItemConnection copy
            ON copy.id.workspaceId=admitted.workspaceId AND copy.id.itemId=admitted.id
            WHERE admitted.workspaceId=:workspaceId AND admitted.removedAt IS NULL
            AND admitted.sourceTool='GITLAB' AND admitted.kind=:kind AND admitted.serverId=w.providerId
            AND admitted.nativeId=CAST(w.nativeId AS String))
        """)
    List<GitLabIssue> findListedIssues(long workspaceId, ItemKind kind, Collection<Long> ids);

    @Query("""
        SELECT w FROM MergeRequest w JOIN FETCH w.project LEFT JOIN FETCH w.milestone
        WHERE w.id IN :ids AND w.deletedAt IS NULL AND NOT w.authoredTextErased
          AND EXISTS (SELECT 1 FROM Item admitted JOIN ItemConnection copy
            ON copy.id.workspaceId=admitted.workspaceId AND copy.id.itemId=admitted.id
            WHERE admitted.workspaceId=:workspaceId AND admitted.removedAt IS NULL
            AND admitted.sourceTool='GITLAB' AND admitted.kind=:kind AND admitted.serverId=w.providerId
            AND admitted.nativeId=CAST(w.nativeId AS String))
        """)
    List<MergeRequest> findListedChanges(long workspaceId, ItemKind kind, Collection<Long> ids);

    record PersonRow(
            String role,
            long id,
            String login,
            @Nullable String name,
            @Nullable String avatar,
            @Nullable String url) {}

    @WorkspaceAgnostic("ToolWorkRows is asked only for work that the reader may open")
    // GitLab names who closed work only for work that is closed now. A merge names who merged.
    @NativeQuery(WORK + """
        SELECT x.role, a.id, a.login, a.name, a.avatar_url, a.html_url
        FROM work w
        JOIN LATERAL (
          SELECT 'AUTHOR' AS role, w.author_id AS user_id
          UNION ALL SELECT 'ASSIGNEE', i.user_id FROM gitlab.issue_assignee i WHERE i.issue_id = w.id
          UNION ALL SELECT 'ASSIGNEE', m.user_id FROM gitlab.merge_request_assignee m WHERE m.merge_request_id = w.id
          UNION ALL SELECT 'MERGED_BY', w.merge_user_id WHERE w.merged_at IS NOT NULL
          UNION ALL SELECT 'CLOSED_BY', w.closed_by_id WHERE w.state = 'closed' AND w.closed_at IS NOT NULL
        ) x ON x.user_id IS NOT NULL
        JOIN "user" a ON a.id = x.user_id AND a.provider_id = w.provider_id AND a.login IS NOT NULL
          AND NOT public.person_identity_erased(a.provider_id, CAST(a.native_id AS text), '')
        ORDER BY x.role, a.login, a.id
        """)
    List<PersonRow> people(String type, Collection<Long> sourceIds);

    record LabelRow(long sourceId, long id, String name, String color) {}

    @WorkspaceAgnostic("ToolWorkRows is asked only for work that the reader may open")
    @NativeQuery(WORK + """
        SELECT w.id, l.id, l.name, l.color FROM work w
        JOIN (SELECT issue_id AS work_id, label_id FROM gitlab.issue_label
          UNION ALL SELECT merge_request_id, label_id FROM gitlab.merge_request_label) tag ON tag.work_id = w.id
        JOIN gitlab.label l ON l.id = tag.label_id AND l.provider_id = w.provider_id
          AND (l.project_id IS NULL OR l.project_id = w.project_id)
        WHERE l.color IS NOT NULL
        ORDER BY l.name, l.id
        """)
    List<LabelRow> labels(String type, Collection<Long> sourceIds);

    record ReviewerRow(
            long sourceId,
            String standing,
            @Nullable Instant requestedAt,
            long id,
            String login,
            @Nullable String name,
            @Nullable String avatar,
            @Nullable String url,
            @Nullable Long byId,
            @Nullable String byLogin,
            @Nullable String byName,
            @Nullable String byAvatar,
            @Nullable String byUrl) {}

    @WorkspaceAgnostic("ToolWorkRows is asked only for work that the reader may open")
    // GitLab keeps each reviewer listed and says where the review stands. Where it said nothing, an approval counts,
    // and
    // then a discussion on the changes.
    @NativeQuery("WITH remark AS (" + REMARK + """
        ), verdict AS (
          SELECT work_id, user_id, CASE WHEN bool_or(approved) THEN 'APPROVED' ELSE 'COMMENTED' END AS state
          FROM (SELECT merge_request_id AS work_id, user_id, true AS approved FROM gitlab.approval
              WHERE merge_request_id IN (:sourceIds) AND withdrawn_at IS NULL
            UNION ALL SELECT merge_request_id, author_id, false FROM remark) said
          GROUP BY work_id, user_id
        ), asked AS (
          SELECT merge_request_id AS work_id, user_id, state AS review_state, requested_at, requested_by_id
          FROM gitlab.reviewer WHERE merge_request_id IN (:sourceIds)
        )
        SELECT w.id,
          CASE WHEN asked.user_id IS NULL THEN verdict.state
            WHEN asked.review_state = 'REVIEWED' THEN 'COMMENTED'
            WHEN asked.review_state = 'APPROVED' THEN 'APPROVED'
            WHEN asked.review_state = 'REQUESTED_CHANGES' THEN 'CHANGES_REQUESTED'
            WHEN asked.review_state IS NULL AND verdict.state IS NOT NULL THEN verdict.state
            ELSE 'REQUESTED' END,
          asked.requested_at, a.id, a.login, a.name, a.avatar_url, a.html_url, b.id, b.login, b.name, b.avatar_url, b.html_url
        FROM verdict FULL JOIN asked USING (work_id, user_id)
        JOIN gitlab.merge_request w ON w.id = work_id
        JOIN "user" a ON a.id = user_id AND a.provider_id = w.provider_id AND a.type = 'USER' AND a.login IS NOT NULL
          AND a.id IS DISTINCT FROM w.author_id
          AND NOT public.person_identity_erased(a.provider_id, CAST(a.native_id AS text), '')
        LEFT JOIN "user" b ON b.id = asked.requested_by_id AND b.provider_id = w.provider_id
          AND NOT public.person_identity_erased(b.provider_id, CAST(b.native_id AS text), '')
        ORDER BY w.id, a.id
        """)
    List<ReviewerRow> reviewers(Collection<Long> sourceIds);

    record CommitRow(
            String sha,
            boolean erased,
            @Nullable Long id,
            @Nullable String login,
            @Nullable String name,
            @Nullable String avatar,
            @Nullable String url) {}

    @WorkspaceAgnostic("ToolWorkRows is asked only for work that the reader may open")
    // The mirror lists the commits. The stored commit names the account of the author and carries the erasure marks.
    @NativeQuery("""
        SELECT c.sha, c.authored_text_erased OR c.author_erased, a.id, a.login, a.name, a.avatar_url, a.html_url
        FROM gitlab.merge_request w
        JOIN git_commit c ON c.repository_id = w.project_id AND c.sha IN (:shas)
        LEFT JOIN "user" a ON a.id = c.author_id AND a.provider_id = w.provider_id AND a.login IS NOT NULL
          AND NOT c.author_erased
          AND NOT public.person_identity_erased(a.provider_id, CAST(a.native_id AS text), '')
        WHERE w.id = :sourceId
        """)
    List<CommitRow> commitAuthors(long sourceId, Collection<String> shas);

    record EventRow(
            String id,
            String kind,
            Instant at,
            @Nullable Long actorId,
            @Nullable String login,
            @Nullable String name,
            @Nullable String avatar,
            @Nullable String profile,
            @Nullable String body,
            @Nullable String path,
            @Nullable Integer line,
            @Nullable String threadId,
            @Nullable String decision,
            @Nullable String url) {}

    @WorkspaceAgnostic("ToolWorkRows is asked only for work that the reader may open")
    // A close and a merge are the ones that the work has now, so reopened work has none. A withdrawn approval happened,
    // but it no longer counts. GitLab keeps a request for changes only as the state of the reviewer, until they take it
    // back.
    @NativeQuery(WORK + ", remark AS (" + REMARK + """
        ), event AS (
          SELECT w.target, w.id, w.type || '_OPENED' AS kind, w.created_at AS at, w.author_id AS actor_id,
            CAST(NULL AS text) AS body, CAST(NULL AS text) AS path, CAST(NULL AS integer) AS line, CAST(NULL AS text) AS thread,
            CAST(NULL AS text) AS decision, CAST(NULL AS text) AS url FROM work w
          UNION ALL
          SELECT w.target, w.id, w.type || '_CLOSED', w.closed_at, w.closed_by_id, NULL, NULL, NULL, NULL, NULL, NULL
          FROM work w WHERE w.state = 'closed' AND w.merged_at IS NULL
          UNION ALL
          SELECT w.target, w.id, 'PULL_REQUEST_MERGED', w.merged_at, w.merge_user_id, NULL, NULL, NULL, NULL, NULL, NULL
          FROM work w
          UNION ALL
          SELECT CASE WHEN place.path IS NULL THEN 'issue_comment' ELSE 'review_comment' END, n.id,
            CASE WHEN place.path IS NULL THEN 'COMMENTED' ELSE 'CODE_COMMENTED' END, n.created_at, n.author_id, n.body,
            place.path, CASE WHEN place.line > 0 THEN place.line END,
            CASE WHEN place.path IS NOT NULL THEN COALESCE(d.native_id, CAST(d.id AS text)) END, NULL, n.web_url
          FROM work w JOIN gitlab.note n ON n.issue_id = w.id OR n.merge_request_id = w.id
          LEFT JOIN gitlab.discussion d ON d.id = n.discussion_id
          CROSS JOIN LATERAL (SELECT COALESCE(n.new_path, n.old_path) AS path, COALESCE(n.new_line, n.old_line) AS line) place
          WHERE NOT n.authored_text_erased AND n.author_id IS NOT NULL
          UNION ALL
          SELECT 'review', given.id, 'REVIEW_APPROVED', given.approved_at, given.user_id, NULL, NULL, NULL, NULL,
            CASE WHEN given.withdrawn_at IS NULL THEN 'APPROVED' END, w.web_url
          FROM work w JOIN gitlab.approval given ON given.merge_request_id = w.id
          UNION ALL
          SELECT 'reviewer', asked.user_id, 'REVIEW_CHANGES_REQUESTED', asked.state_changed_at, asked.user_id, NULL, NULL, NULL,
            NULL, 'CHANGES_REQUESTED', w.web_url
          FROM work w JOIN gitlab.reviewer asked ON asked.merge_request_id = w.id
          WHERE asked.state = 'REQUESTED_CHANGES' AND asked.user_id IS DISTINCT FROM w.author_id
          UNION ALL
          SELECT 'review', r.id, 'REVIEW_COMMENTED', r.created_at, r.author_id, NULL, NULL, NULL, NULL, 'COMMENTED', r.web_url
          FROM work w JOIN remark r ON r.merge_request_id = w.id
        )
        SELECT e.target || ':' || e.id, e.kind, e.at, a.id, a.login, a.name, a.avatar_url, a.html_url, e.body, e.path, e.line,
          e.thread, e.decision, e.url
        FROM event e JOIN work w ON true
        LEFT JOIN "user" a ON a.id = e.actor_id AND a.provider_id = w.provider_id
          AND NOT public.person_identity_erased(a.provider_id, CAST(a.native_id AS text), '')
        WHERE e.at IS NOT NULL AND (a.id IS NOT NULL OR e.target IN ('issue', 'pull_request'))
        ORDER BY e.at DESC, e.target DESC, e.id DESC, e.kind DESC LIMIT :maximum OFFSET :offset
        """)
    List<EventRow> history(String type, Collection<Long> sourceIds, int offset, int maximum);

    record ReplyRow(
            @Nullable String threadId,
            @Nullable Boolean resolved,
            @Nullable Boolean outdated,
            long id,
            Instant at,
            String body,
            @Nullable String url,
            long authorId,
            String login,
            @Nullable String name,
            @Nullable String avatar,
            @Nullable String profile,
            boolean root,
            String path,
            @Nullable String side,
            @Nullable String sha,
            @Nullable Integer line) {}

    @WorkspaceAgnostic("ToolWorkRows is asked only for work that the reader may open")
    // GitLab drops the lines of a note when a push takes them out of the changes, so the first note says whether the
    // discussion is outdated.
    @NativeQuery("""
        SELECT COALESCE(d.native_id, CAST(d.id AS text)), d.resolved,
          CASE WHEN d.id IS NOT NULL THEN first.new_line IS NULL AND first.old_line IS NULL END,
          n.id, n.created_at, n.body, n.web_url, a.id, a.login, a.name, a.avatar_url, a.html_url,
          first.id IS NULL OR first.id = n.id, COALESCE(n.new_path, n.old_path),
          CASE WHEN n.new_line IS NOT NULL THEN 'RIGHT' WHEN n.old_line IS NOT NULL THEN 'LEFT' END,
          n.commit_sha, COALESCE(n.new_line, n.old_line)
        FROM gitlab.note n
        LEFT JOIN gitlab.discussion d ON d.id = n.discussion_id
        LEFT JOIN LATERAL (SELECT f.id, f.new_line, f.old_line FROM gitlab.note f WHERE f.discussion_id = d.id
          ORDER BY f.created_at, f.native_id LIMIT 1) first ON true
        JOIN "user" a ON a.id = n.author_id AND a.provider_id = n.provider_id AND a.login IS NOT NULL
          AND NOT public.person_identity_erased(a.provider_id, CAST(a.native_id AS text), '')
        WHERE n.merge_request_id = :sourceId AND (n.new_path IS NOT NULL OR n.old_path IS NOT NULL)
          AND NOT n.authored_text_erased AND n.created_at IS NOT NULL AND n.body IS NOT NULL
        ORDER BY n.created_at DESC, n.id DESC LIMIT :maximum
        """)
    List<ReplyRow> replies(long sourceId, int maximum);
}
