package de.tum.cit.aet.hephaestus.work.integrations.github;

import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.SUBMITTED;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubWorkRows.ACCOUNT;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubWorkRows.KNOWN;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubWorkRows.account;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubWorkRows.accountOrNone;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubWorkRows.at;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubWorkRows.isChange;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubWorkRows.reference;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubWorkRows.table;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ToolWorkHistory;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** What happened to an issue or a pull request of GitHub, for its page. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubWorkHistory implements ToolWorkHistory {
    private final JdbcClient jdbc;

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
}
