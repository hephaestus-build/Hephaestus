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
 * What happened on GitLab's work, from the tables that hold the work.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitLabWorkActivityReader implements WorkActivityReader {
    /**
     * One row for each act: item, kind, person and time. A merge and a close belong to the person who did them. If
     * GitLab did not say who that was, the act has no person; any other act without a person is left out. A review of
     * one's own work is no review. Reviews and code comments speak about the files, so they need access to them.
     * GitLab knows approvals and requests for changes, and an approval that was taken back is none. A discussion is
     * counted by its notes, and never as a review.
     */
    private static final String ACTS = """
            SELECT a.item_id,'ISSUE_OPENED' AS kind,w.author_id AS person,w.created_at AS at
            FROM readable a JOIN gitlab.issue w ON w.id=a.source_id
            WHERE a.kind='scm.issue' AND w.author_id IS NOT NULL
            UNION ALL
            SELECT a.item_id,'ISSUE_CLOSED',w.closed_by_id,w.closed_at
            FROM readable a JOIN gitlab.issue w ON w.id=a.source_id
            WHERE a.kind='scm.issue' AND w.state='closed'
            UNION ALL
            SELECT a.item_id,'PULL_REQUEST_OPENED',w.author_id,w.created_at
            FROM readable a JOIN gitlab.merge_request w ON w.id=a.source_id
            WHERE a.kind='scm.pull_request' AND w.author_id IS NOT NULL
            UNION ALL
            SELECT a.item_id,'PULL_REQUEST_MERGED',w.merge_user_id,w.merged_at
            FROM readable a JOIN gitlab.merge_request w ON w.id=a.source_id
            WHERE a.kind='scm.pull_request'
            UNION ALL
            SELECT a.item_id,'PULL_REQUEST_CLOSED',w.closed_by_id,w.closed_at
            FROM readable a JOIN gitlab.merge_request w ON w.id=a.source_id
            WHERE a.kind='scm.pull_request' AND w.state='closed' AND w.merged_at IS NULL
            UNION ALL
            SELECT a.item_id,'COMMENTED',n.author_id,n.created_at
            FROM readable a JOIN gitlab.note n ON n.issue_id=a.source_id
            WHERE a.kind='scm.issue' AND n.author_id IS NOT NULL
            UNION ALL
            SELECT a.item_id,CASE WHEN n.new_path IS NULL AND n.old_path IS NULL THEN 'COMMENTED' ELSE 'CODE_COMMENTED' END,
                n.author_id,n.created_at
            FROM readable a JOIN gitlab.note n ON n.merge_request_id=a.source_id
            WHERE a.kind='scm.pull_request' AND n.author_id IS NOT NULL
              AND (a.files OR (n.new_path IS NULL AND n.old_path IS NULL))
            UNION ALL
            SELECT a.item_id,'REVIEW_APPROVED',r.user_id,r.approved_at
            FROM readable a JOIN gitlab.approval r ON r.merge_request_id=a.source_id AND r.withdrawn_at IS NULL
            JOIN gitlab.merge_request w ON w.id=a.source_id
            WHERE a.kind='scm.pull_request' AND a.files AND r.user_id IS DISTINCT FROM w.author_id
            UNION ALL
            SELECT a.item_id,'REVIEW_CHANGES_REQUESTED',r.user_id,r.state_changed_at
            FROM readable a JOIN gitlab.reviewer r ON r.merge_request_id=a.source_id AND r.state='REQUESTED_CHANGES'
            JOIN gitlab.merge_request w ON w.id=a.source_id
            WHERE a.kind='scm.pull_request' AND a.files AND r.user_id IS DISTINCT FROM w.author_id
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
