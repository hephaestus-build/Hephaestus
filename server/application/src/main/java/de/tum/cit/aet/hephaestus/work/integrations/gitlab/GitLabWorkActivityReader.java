package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ScmActs;
import de.tum.cit.aet.hephaestus.work.scm.workspace.place.ScmPlaces;
import de.tum.cit.aet.hephaestus.work.spi.WorkActivityReader;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * What happened on GitLab's work, from the tables that hold the work. Each table is named once, so a table can move
 * without a change to a condition.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitLabWorkActivityReader implements WorkActivityReader {
    private static final String ISSUE = "issue";
    private static final String MERGE_REQUEST = "issue";
    private static final String NOTE = "issue_comment";
    private static final String REVIEW = "pull_request_review";
    private static final String DIFF_NOTE = "pull_request_review_comment";

    /**
     * One row for each act: item, kind, person and time. A merge and a close belong to the person who did them. If
     * GitLab did not say who that was, the act has no person; any other act without a person is left out. A review of
     * one's own work is no review. Reviews and code comments speak about the files, so they need access to them.
     * GitLab knows approvals and requests for changes; a discussion is counted by its notes, and never as a review.
     */
    private static final String ACTS = """
            SELECT a.item_id,'ISSUE_OPENED' AS kind,w.author_id AS person,w.created_at AS at
            FROM readable a JOIN\s""" + ISSUE + """
             w ON w.id=a.source_id
            WHERE a.kind='scm.issue' AND w.author_id IS NOT NULL
            UNION ALL
            SELECT a.item_id,'ISSUE_CLOSED',w.closed_by_id,w.closed_at
            FROM readable a JOIN\s""" + ISSUE + """
             w ON w.id=a.source_id
            WHERE a.kind='scm.issue' AND w.state='CLOSED'
            UNION ALL
            SELECT a.item_id,'PULL_REQUEST_OPENED',w.author_id,w.created_at
            FROM readable a JOIN\s""" + MERGE_REQUEST + """
             w ON w.id=a.source_id
            WHERE a.kind='scm.pull_request' AND w.author_id IS NOT NULL
            UNION ALL
            SELECT a.item_id,'PULL_REQUEST_MERGED',w.merged_by_id,w.merged_at
            FROM readable a JOIN\s""" + MERGE_REQUEST + """
             w ON w.id=a.source_id
            WHERE a.kind='scm.pull_request'
            UNION ALL
            SELECT a.item_id,'PULL_REQUEST_CLOSED',w.closed_by_id,w.closed_at
            FROM readable a JOIN\s"""
            + MERGE_REQUEST + """
             w ON w.id=a.source_id
            WHERE a.kind='scm.pull_request' AND w.state='CLOSED' AND w.merged_at IS NULL AND NOT coalesce(w.is_merged,false)
            UNION ALL
            SELECT a.item_id,'COMMENTED',c.author_id,c.created_at
            FROM readable a JOIN\s""" + NOTE + """
             c ON c.issue_id=a.source_id
            WHERE c.author_id IS NOT NULL
            UNION ALL
            SELECT a.item_id,'REVIEW_'||r.state,r.author_id,r.submitted_at
            FROM readable a JOIN\s""" + REVIEW + """
             r ON r.pull_request_id=a.source_id
            JOIN\s""" + MERGE_REQUEST + """
             w ON w.id=a.source_id
            WHERE a.kind='scm.pull_request' AND a.files AND r.author_id IS NOT NULL AND r.author_id IS DISTINCT FROM w.author_id
              AND r.state IN ('APPROVED','CHANGES_REQUESTED')
            UNION ALL
            SELECT a.item_id,'CODE_COMMENTED',c.author_id,c.created_at
            FROM readable a JOIN\s""" + DIFF_NOTE + """
             c ON c.pull_request_id=a.source_id
            WHERE a.kind='scm.pull_request' AND a.files AND c.author_id IS NOT NULL
            """;

    private final ScmActs acts;
    private final ScmPlaces places;

    @Override
    public boolean covers(IntegrationKind tool) {
        return IntegrationKind.GITLAB.equals(tool);
    }

    @Override
    public Found activity(long workspaceId, long accountId, Instant from, Instant to) {
        return acts.read(IntegrationKind.GITLAB, ACTS, workspaceId, accountId, from, to);
    }

    @Override
    public History historySince(long workspaceId, long accountId, Instant from) {
        return places.imported(IntegrationKind.GITLAB, workspaceId, accountId) ? History.COMPLETE : History.PARTIAL;
    }
}
