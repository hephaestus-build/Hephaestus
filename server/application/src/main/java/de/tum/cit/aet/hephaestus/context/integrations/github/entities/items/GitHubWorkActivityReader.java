package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.place.ScmPlaces;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkActivityReader;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.RepositoryActivity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/**
 * What happened on GitHub's work, from GitHub's own tables.
 */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubWorkActivityReader implements WorkActivityReader {
    /**
     * A review without a text of its own that holds only answers: the answers are counted as code comments, and GitHub
     * makes such a review for each of them.
     */
    private static final String ONLY_ANSWERS = "r.state IN ('COMMENTED','DISMISSED')"
            + " AND coalesce(r.body,'') !~ '[^[:space:]]'"
            + " AND EXISTS (SELECT 1 FROM github.review_comment c WHERE c.review_id=r.id AND c.in_reply_to_id IS NOT NULL)"
            + " AND NOT EXISTS (SELECT 1 FROM github.review_comment c WHERE c.review_id=r.id AND c.in_reply_to_id IS NULL)";

    /**
     * One row for each act: item, kind, person and time. A merge and a close belong to the person who did them. If
     * GitHub did not say who that was, the act has no person; any other act without a person is left out. A review of
     * one's own work is no review. Reviews and code comments speak about the files, so they need access to them.
     */
    private static final String ACTS = """
            SELECT a.item_id,'ISSUE_OPENED' AS kind,w.author_id AS person,w.created_at AS at
            FROM readable a JOIN github.issue w ON w.id=a.work_id
            WHERE a.kind='github.issue' AND w.author_id IS NOT NULL
            UNION ALL
            SELECT a.item_id,'ISSUE_CLOSED',w.closed_by_id,w.closed_at
            FROM readable a JOIN github.issue w ON w.id=a.work_id
            WHERE a.kind='github.issue' AND w.state='CLOSED'
            UNION ALL
            SELECT a.item_id,'PULL_REQUEST_OPENED',w.author_id,w.created_at
            FROM readable a JOIN github.pull_request w ON w.id=a.work_id
            WHERE a.kind='github.pull_request' AND w.author_id IS NOT NULL
            UNION ALL
            SELECT a.item_id,'PULL_REQUEST_MERGED',w.merged_by_id,w.merged_at
            FROM readable a JOIN github.pull_request w ON w.id=a.work_id
            WHERE a.kind='github.pull_request'
            UNION ALL
            SELECT a.item_id,'PULL_REQUEST_CLOSED',w.closed_by_id,w.closed_at
            FROM readable a JOIN github.pull_request w ON w.id=a.work_id
            WHERE a.kind='github.pull_request' AND w.state='CLOSED' AND w.merged_at IS NULL AND NOT coalesce(w.merged,false)
              AND w.head_sha IS NOT NULL
            UNION ALL
            SELECT a.item_id,'COMMENTED',c.author_id,c.created_at
            FROM readable a JOIN github.comment c ON c.issue_id=a.work_id
            WHERE a.kind='github.issue' AND c.author_id IS NOT NULL
            UNION ALL
            SELECT a.item_id,'COMMENTED',c.author_id,c.created_at
            FROM readable a JOIN github.comment c ON c.pull_request_id=a.work_id
            WHERE a.kind='github.pull_request' AND c.author_id IS NOT NULL
            UNION ALL
            SELECT a.item_id,CASE WHEN r.state='DISMISSED' THEN 'REVIEW_COMMENTED' ELSE 'REVIEW_'||r.state END,
                r.author_id,r.submitted_at
            FROM readable a JOIN github.review r ON r.pull_request_id=a.work_id
            JOIN github.pull_request w ON w.id=a.work_id
            WHERE a.kind='github.pull_request' AND a.files AND r.author_id IS NOT NULL AND r.author_id IS DISTINCT FROM w.author_id
              AND r.state IN ('APPROVED','CHANGES_REQUESTED','COMMENTED','DISMISSED') AND NOT (""" + ONLY_ANSWERS + """
            )
            UNION ALL
            SELECT a.item_id,'CODE_COMMENTED',c.author_id,c.created_at
            FROM readable a JOIN github.review_comment c ON c.pull_request_id=a.work_id
            JOIN github.review r ON r.id=c.review_id AND r.pull_request_id=c.pull_request_id AND r.state NOT IN ('PENDING','UNKNOWN')
            WHERE a.kind='github.pull_request' AND a.files AND c.author_id IS NOT NULL
            """;

    private final RepositoryActivity acts;
    private final ScmPlaces places;

    @Override
    public boolean covers(IntegrationKind tool) {
        return IntegrationKind.GITHUB.equals(tool);
    }

    @Override
    public Found activity(long workspaceId, long accountId, Instant from, Instant to) {
        return acts.read(IntegrationKind.GITHUB, ACTS, workspaceId, accountId, from, to);
    }

    @Override
    public History historySince(long workspaceId, long accountId, Instant from) {
        return places.imported(IntegrationKind.GITHUB, workspaceId, accountId) ? History.COMPLETE : History.PARTIAL;
    }
}
