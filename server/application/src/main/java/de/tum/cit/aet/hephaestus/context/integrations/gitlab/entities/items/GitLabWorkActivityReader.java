package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.place.ScmPlaces;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkActivityReader;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.RepositoryActivity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/**
 * What happened on GitLab's work, from GitLab's own tables.
 */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitLabWorkActivityReader implements WorkActivityReader {
    /**
     * One row for each act: item, kind, person and time. A merge and a close belong to the person who did them. If
     * GitLab did not say who that was, the act has no person; any other act without a person is left out. A review of
     * one's own work is no review. Reviews and code comments speak about the files, so they need access to them.
     * GitLab knows approvals and requests for changes; a discussion is counted by its notes, and never as a review.
     */
    private static final String ACTS = """
            SELECT a.item_id,'ISSUE_OPENED' AS kind,w.author_id AS person,w.created_at AS at
            FROM readable a JOIN gitlab.issue w ON w.id=a.work_id
            WHERE a.kind='gitlab.work_item' AND w.author_id IS NOT NULL
            UNION ALL
            SELECT a.item_id,'ISSUE_CLOSED',w.closed_by_id,w.closed_at
            FROM readable a JOIN gitlab.issue w ON w.id=a.work_id
            WHERE a.kind='gitlab.work_item' AND w.state='closed'
            UNION ALL
            SELECT a.item_id,'PULL_REQUEST_OPENED',w.author_id,w.created_at
            FROM readable a JOIN gitlab.merge_request w ON w.id=a.work_id
            WHERE a.kind='gitlab.merge_request' AND w.author_id IS NOT NULL
            UNION ALL
            SELECT a.item_id,'PULL_REQUEST_MERGED',w.merge_user_id,w.merged_at
            FROM readable a JOIN gitlab.merge_request w ON w.id=a.work_id
            WHERE a.kind='gitlab.merge_request'
            UNION ALL
            SELECT a.item_id,'PULL_REQUEST_CLOSED',w.closed_by_id,w.closed_at
            FROM readable a JOIN gitlab.merge_request w ON w.id=a.work_id
            WHERE a.kind='gitlab.merge_request' AND w.state='closed' AND w.merged_at IS NULL
            UNION ALL
            SELECT a.item_id,'COMMENTED',n.author_id,n.created_at
            FROM readable a JOIN gitlab.note n ON n.issue_id=a.work_id
            WHERE a.kind='gitlab.work_item' AND n.author_id IS NOT NULL
            UNION ALL
            SELECT a.item_id,CASE WHEN n.new_path IS NULL AND n.old_path IS NULL THEN 'COMMENTED' ELSE 'CODE_COMMENTED' END,
                n.author_id,n.created_at
            FROM readable a JOIN gitlab.note n ON n.merge_request_id=a.work_id
            WHERE a.kind='gitlab.merge_request' AND n.author_id IS NOT NULL
              AND (a.files OR (n.new_path IS NULL AND n.old_path IS NULL))
            UNION ALL
            SELECT a.item_id,'REVIEW_APPROVED',r.user_id,r.approved_at
            FROM readable a JOIN gitlab.approval r ON r.merge_request_id=a.work_id
            JOIN gitlab.merge_request w ON w.id=a.work_id
            WHERE a.kind='gitlab.merge_request' AND a.files AND r.withdrawn_at IS NULL AND r.user_id IS DISTINCT FROM w.author_id
            UNION ALL
            SELECT a.item_id,'REVIEW_CHANGES_REQUESTED',r.user_id,r.state_changed_at
            FROM readable a JOIN gitlab.reviewer r ON r.merge_request_id=a.work_id
            JOIN gitlab.merge_request w ON w.id=a.work_id
            WHERE a.kind='gitlab.merge_request' AND a.files AND r.state='REQUESTED_CHANGES' AND r.user_id IS DISTINCT FROM w.author_id
            """;

    private final RepositoryActivity acts;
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
