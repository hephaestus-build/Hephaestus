package de.tum.cit.aet.hephaestus.work.integrations.github;

import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.SUBMITTED;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.instant;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.Standing;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.Reviewer;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ToolWorkHistory;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ToolWorkRows;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** What the tables of GitHub say of an issue or a pull request, for its page. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubWorkRows implements ToolWorkRows, ToolWorkHistory {
    /** The person {@code a} is not erased. */
    private static final String KNOWN =
            " NOT public.person_identity_erased(a.provider_id,CAST(a.native_id AS text),'') ";

    private static final String ACCOUNT =
            " a.id AS user_id,a.login,a.name AS user_name,a.avatar_url,a.html_url AS profile ";

    /** Who asked for a review. */
    private static final String BY =
            " b.id AS by_id,b.login AS by_login,b.name AS by_name,b.avatar_url AS by_avatar,b.html_url AS by_profile ";

    private static final String ASKED_BY = """
             LEFT JOIN "user" b ON b.id=q.requested_by_id AND b.provider_id=w.provider_id
               AND NOT public.person_identity_erased(b.provider_id,CAST(b.native_id AS text),'')
            """;

    private final JdbcClient jdbc;
    private final IssueRepository issues;
    private final PullRequestRepository pullRequests;

    @Override
    public IntegrationKind tool() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public ToolWorkHistory happened() {
        return this;
    }

    @Override
    public Optional<Work> work(ItemKind kind, long sourceId) {
        boolean shown = jdbc.sql("SELECT EXISTS (SELECT 1 FROM " + table(kind)
                        + " w LEFT JOIN \"user\" a ON a.id=w.author_id"
                        + " WHERE w.id=:work AND w.state IS NOT NULL AND w.deleted_at IS NULL"
                        + " AND NOT w.authored_text_erased AND (a.id IS NULL OR" + KNOWN + "))")
                .param("work", sourceId)
                .query(Boolean.class)
                .single();
        if (!shown) return Optional.empty();
        return isChange(kind)
                ? pullRequests.findStored(sourceId).map(pull -> work(pull, pull))
                : issues.findStored(sourceId).map(issue -> work(issue, null));
    }

    private static Work work(GitHubWork work, @Nullable PullRequest pull) {
        var repository = work.getRepository();
        var milestone =
                work.getMilestone() == null || work.getMilestone().isAuthoredTextErased() ? null : work.getMilestone();
        return new Work(
                Objects.requireNonNull(repository.getId()),
                Objects.requireNonNull(repository.getProviderId()),
                repository.getNameWithOwner(),
                repository.getHtmlUrl(),
                work.getState().name(),
                work.getBody(),
                work.getCreatedAt(),
                work.getUpdatedAt(),
                pull == null ? null : pull.isDraft(),
                pull == null ? null : pull.getReviewDecision(),
                pull == null ? null : pull.getHeadRefName(),
                pull == null ? null : pull.getBaseRefName(),
                pull == null ? null : pull.getHeadRefOid(),
                pull == null ? null : pull.getBaseRefOid(),
                pull == null ? null : pull.getHeadCheckSha(),
                pull == null ? null : pull.getHeadCheckState(),
                pull == null ? null : pull.getHeadCheckRuns(),
                null,
                pull == null ? null : pull.getHeadCheckObservedAt(),
                pull != null && pull.countsKnown() ? pull.getChangedFiles() : null,
                pull != null && pull.countsKnown() ? pull.getAdditions() : null,
                pull != null && pull.countsKnown() ? pull.getDeletions() : null,
                pull != null && pull.countsKnown() ? pull.getCommits() : null,
                work.getClosedAt(),
                pull == null ? null : pull.getMergedAt(),
                pull == null ? null : pull.getMergeCommitSha(),
                pull == null ? null : pull.getMergeable(),
                pull == null || pull.getMergeStateStatus() == null
                        ? null
                        : pull.getMergeStateStatus().name(),
                milestone == null ? null : milestone.getTitle(),
                milestone == null ? null : milestone.getHtmlUrl(),
                milestone == null || milestone.getState() == null
                        ? null
                        : milestone.getState().name(),
                milestone == null ? null : milestone.getDueOn());
    }

    // GitHub names who closed work only for work that is closed now. A merge names who merged.
    @Override
    public List<Involved> people(ItemKind kind, long sourceId) {
        String merged =
                isChange(kind) ? " UNION ALL SELECT 'MERGED_BY',w.merged_by_id WHERE w.merged_at IS NOT NULL" : "";
        return jdbc.sql("SELECT x.role," + ACCOUNT + " FROM " + table(kind) + " w JOIN LATERAL ("
                        + "SELECT 'AUTHOR' AS role,w.author_id AS user_id"
                        + " UNION ALL SELECT 'ASSIGNEE',m.user_id FROM " + table(kind) + "_assignee m WHERE m."
                        + reference(kind) + "=w.id" + merged
                        + " UNION ALL SELECT 'CLOSED_BY',w.closed_by_id WHERE w.state='CLOSED' AND w.closed_at IS NOT NULL"
                        + ") x ON x.user_id IS NOT NULL"
                        + " JOIN \"user\" a ON a.id=x.user_id AND a.login IS NOT NULL AND" + KNOWN
                        + " WHERE w.id=:work ORDER BY x.role,a.login,a.id")
                .param("work", sourceId)
                .query((rs, row) -> new Involved(Role.valueOf(rs.getString("role")), account(rs)))
                .list();
    }

    @Override
    public Map<Long, List<Label>> labels(ItemKind kind, Collection<Long> sourceIds) {
        if (sourceIds.isEmpty()) return Map.of();
        return jdbc
                .sql("SELECT tag." + reference(kind) + " AS work_id,l.id,l.name,l.color FROM " + table(kind)
                        + "_label tag JOIN github.label l ON l.id=tag.label_id WHERE tag." + reference(kind)
                        + " IN (:work) AND l.name IS NOT NULL AND l.color IS NOT NULL ORDER BY l.name,l.id")
                .param("work", sourceIds)
                .query((rs, row) -> Map.entry(
                        rs.getLong("work_id"),
                        new Label(rs.getLong("id"), rs.getString("name"), rs.getString("color"))))
                .list()
                .stream()
                .collect(groupingBy(Map.Entry::getKey, mapping(Map.Entry::getValue, toList())));
    }

    // GitHub lists only the reviewers that it waits for. A verdict counts over a comment, and the latest over an
    // earlier one.
    @Override
    public Map<Long, List<Reviewer>> reviewers(Collection<Long> sourceIds) {
        if (sourceIds.isEmpty()) return Map.of();
        return jdbc
                .sql("""
                        WITH reviewed AS (
                          SELECT DISTINCT ON (v.pull_request_id,v.author_id) v.pull_request_id,v.author_id AS user_id,v.state
                          FROM github.review v
                          WHERE v.pull_request_id IN (:work) AND NOT v.is_dismissed AND NOT v.authored_text_erased
                            AND v.author_id IS NOT NULL AND v.state IN ('APPROVED','CHANGES_REQUESTED','COMMENTED')
                          ORDER BY v.pull_request_id,v.author_id,(v.state<>'COMMENTED') DESC,
                            v.submitted_at DESC NULLS FIRST,v.id DESC
                        ), asked AS (
                          SELECT * FROM github.requested_reviewer WHERE pull_request_id IN (:work)
                        )
                        SELECT w.id AS work_id,CASE WHEN q.user_id IS NULL THEN v.state ELSE 'REQUESTED' END AS standing,
                          q.requested_at,""" + ACCOUNT + "," + BY + """
                         FROM reviewed v FULL JOIN asked q USING (pull_request_id,user_id)
                        JOIN github.pull_request w ON w.id=pull_request_id
                        JOIN "user" a ON a.id=user_id AND a.type='USER' AND a.login IS NOT NULL
                          AND a.id IS DISTINCT FROM w.author_id AND""" + KNOWN + ASKED_BY + " ORDER BY w.id,a.id")
                .param("work", sourceIds)
                .query((rs, row) -> Map.entry(
                        rs.getLong("work_id"),
                        new Reviewer(
                                account(rs),
                                Standing.valueOf(rs.getString("standing")),
                                instant(rs, "requested_at"),
                                askedBy(rs))))
                .list()
                .stream()
                .collect(groupingBy(Map.Entry::getKey, mapping(Map.Entry::getValue, toList())));
    }

    @Override
    public List<TeamRequest> requestedTeams(long sourceId, Collection<Long> organizations) {
        if (organizations.isEmpty()) return List.of();
        return jdbc.sql("SELECT t.id,t.name,t.slug,q.requested_at," + BY + """
                         FROM github.pull_request w JOIN github.requested_team q ON q.pull_request_id=w.id
                        JOIN github.team t ON t.id=q.team_id AND t.organization_id IN (:organizations)
                        """ + ASKED_BY
                        + " WHERE w.id=:work ORDER BY t.name,t.id")
                .param("work", sourceId)
                .param("organizations", organizations)
                .query((rs, row) -> new TeamRequest(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getString("slug"),
                        instant(rs, "requested_at"),
                        askedBy(rs)))
                .list();
    }

    @Override
    public List<CommitAuthor> commitAuthors(long sourceId, Collection<String> shas) {
        if (shas.isEmpty()) return List.of();
        return jdbc.sql("SELECT c.sha,c.authored_text_erased OR c.author_erased AS erased," + ACCOUNT + """
                         FROM github.pull_request w
                        JOIN git_commit c ON c.repository_id=w.repository_id AND c.sha IN (:shas)
                        LEFT JOIN "user" a ON a.id=c.author_id AND a.provider_id=w.provider_id AND a.login IS NOT NULL
                          AND NOT c.author_erased AND""" + KNOWN
                        + " WHERE w.id=:work")
                .param("work", sourceId)
                .param("shas", shas)
                .query((rs, row) -> new CommitAuthor(rs.getString("sha"), rs.getBoolean("erased"), accountOrNone(rs)))
                .list();
    }

    // A close and a merge are the ones that the work has now, so reopened work has none.
    @Override
    public List<Event> history(ItemKind kind, long sourceId, int maximum) {
        boolean change = isChange(kind);
        String target = change ? "pull_request" : "issue";
        String prefix = change ? "PULL_REQUEST" : "ISSUE";
        String nothing = ",NULL,NULL,NULL,NULL,NULL,NULL";
        String own = "SELECT '" + target + "' AS target,w.id,'" + prefix + "_OPENED' AS kind,w.created_at AS at,"
                + "w.author_id AS actor_id,NULL::text AS body,NULL::text AS path,NULL::integer AS line,"
                + "NULL::text AS thread,NULL::text AS decision,NULL::text AS url FROM work w"
                + " UNION ALL SELECT '" + target + "',w.id,'" + prefix + "_CLOSED',w.closed_at,w.closed_by_id" + nothing
                + " FROM work w WHERE w.state='CLOSED'" + (change ? " AND w.merged_at IS NULL" : "")
                + (change
                        ? " UNION ALL SELECT 'pull_request',w.id,'PULL_REQUEST_MERGED',w.merged_at,w.merged_by_id"
                                + nothing + " FROM work w"
                        : "");
        String comments = " UNION ALL SELECT 'issue_comment',c.id,'COMMENTED',c.created_at,c.author_id,c.body,"
                + "NULL,NULL,NULL,NULL,c.html_url FROM github.comment c"
                + " WHERE c." + reference(kind) + "=:work AND NOT c.authored_text_erased AND c.author_id IS NOT NULL";
        return jdbc.sql("WITH work AS (SELECT * FROM " + table(kind) + " WHERE id=:work),event AS (" + own + comments
                        + (change ? reviewEvents() : "")
                        + ") SELECT e.target||':'||e.id AS event_id,e.kind,e.at,e.body,e.path,e.line,e.thread,e.decision,"
                        + "e.url," + ACCOUNT + " FROM event e LEFT JOIN \"user\" a ON a.id=e.actor_id AND" + KNOWN
                        + "WHERE e.at IS NOT NULL AND (a.id IS NOT NULL OR e.target IN ('issue','pull_request'))"
                        + " ORDER BY e.at DESC,e.target DESC,e.id DESC,e.kind DESC LIMIT :maximum")
                .param("work", sourceId)
                .param("maximum", maximum)
                .query((rs, row) -> new Event(
                        rs.getString("event_id"),
                        rs.getString("kind"),
                        at(rs, "at"),
                        accountOrNone(rs),
                        rs.getString("body"),
                        rs.getString("path"),
                        rs.getObject("line", Integer.class),
                        rs.getString("thread"),
                        rs.getString("decision"),
                        rs.getString("url")))
                .list();
    }

    private static String reviewEvents() {
        return """
                 UNION ALL
                SELECT 'review_comment',c.id,'CODE_COMMENTED',c.created_at,c.author_id,c.body,c.path,
                  CASE WHEN c.line>0 THEN c.line END,COALESCE(t.node_id,CAST(t.id AS text)),NULL,c.html_url
                FROM github.review_comment c LEFT JOIN github.review_thread t ON t.id=c.thread_id
                WHERE c.pull_request_id=:work AND NOT c.authored_text_erased AND c.author_id IS NOT NULL AND
                """ + SUBMITTED + """
                UNION ALL
                SELECT 'review',v.id,CASE v.state WHEN 'APPROVED' THEN 'REVIEW_APPROVED'
                    WHEN 'CHANGES_REQUESTED' THEN 'REVIEW_CHANGES_REQUESTED' ELSE 'REVIEW_COMMENTED' END,
                  v.submitted_at,v.author_id,v.body,NULL,NULL,NULL,CASE WHEN NOT v.is_dismissed THEN v.state END,v.html_url
                FROM github.review v
                WHERE v.pull_request_id=:work AND NOT v.authored_text_erased AND v.author_id IS NOT NULL
                  AND v.state IN ('APPROVED','CHANGES_REQUESTED','COMMENTED','DISMISSED')
                """;
    }

    @Override
    public List<Reply> replies(long sourceId, int maximum) {
        return jdbc.sql("""
                        SELECT COALESCE(t.node_id,CAST(t.id AS text)) AS thread,
                          CASE t.state WHEN 'RESOLVED' THEN true WHEN 'UNRESOLVED' THEN false END AS resolved,t.outdated,
                          c.id,c.created_at,c.body,c.html_url,
                          CASE WHEN t.root_comment_id IS NULL THEN c.in_reply_to_id IS NULL
                            ELSE t.root_comment_id=c.id END AS root,
                          c.path,c.side,c.start_side,c.commit_id,NULLIF(c.line,0) AS line,NULLIF(c.start_line,0) AS start_line,
                          c.original_commit_id,NULLIF(c.original_line,0) AS original_line,
                          NULLIF(c.original_start_line,0) AS original_start_line,""" + ACCOUNT + """
                         FROM github.review_comment c JOIN github.review_thread t ON t.id=c.thread_id
                        JOIN "user" a ON a.id=c.author_id AND a.login IS NOT NULL AND""" + KNOWN + """
                        WHERE c.pull_request_id=:work AND NOT c.authored_text_erased AND c.created_at IS NOT NULL
                          AND c.body IS NOT NULL AND
                        """ + SUBMITTED
                        + " ORDER BY c.created_at DESC,c.id DESC LIMIT :maximum")
                .param("work", sourceId)
                .param("maximum", maximum)
                .query((rs, row) -> new Reply(
                        rs.getString("thread"),
                        rs.getObject("resolved", Boolean.class),
                        rs.getObject("outdated", Boolean.class),
                        rs.getLong("id"),
                        at(rs, "created_at"),
                        rs.getString("body"),
                        rs.getString("html_url"),
                        account(rs),
                        rs.getBoolean("root"),
                        rs.getString("path"),
                        rs.getString("side"),
                        rs.getString("start_side"),
                        rs.getString("commit_id"),
                        rs.getObject("line", Integer.class),
                        rs.getObject("start_line", Integer.class),
                        rs.getString("original_commit_id"),
                        rs.getObject("original_line", Integer.class),
                        rs.getObject("original_start_line", Integer.class)))
                .list();
    }

    private static boolean isChange(ItemKind kind) {
        return kind.equals(ScmItemEvents.PULL_REQUEST);
    }

    private static String table(ItemKind kind) {
        return isChange(kind) ? "github.pull_request" : "github.issue";
    }

    /** The column of a table that belongs to the work. */
    private static String reference(ItemKind kind) {
        return isChange(kind) ? "pull_request_id" : "issue_id";
    }

    private static Instant at(ResultSet rs, String column) throws SQLException {
        return Objects.requireNonNull(instant(rs, column));
    }

    private static Account account(ResultSet rs) throws SQLException {
        return Objects.requireNonNull(accountOrNone(rs));
    }

    private static @Nullable Account accountOrNone(ResultSet rs) throws SQLException {
        return account(rs, "user_id", "login", "user_name", "avatar_url", "profile");
    }

    private static @Nullable Account askedBy(ResultSet rs) throws SQLException {
        return account(rs, "by_id", "by_login", "by_name", "by_avatar", "by_profile");
    }

    private static @Nullable Account account(
            ResultSet rs, String id, String login, String name, String avatar, String url) throws SQLException {
        Long known = rs.getObject(id, Long.class);
        String handle = rs.getString(login);
        return known == null || handle == null
                ? null
                : new Account(known, handle, rs.getString(name), rs.getString(avatar), rs.getString(url));
    }
}
