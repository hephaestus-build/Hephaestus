package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.status;

import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** The query of {@link RepositoryCounts}. */
@Transactional(readOnly = true)
interface RepositoryCountsRepository extends Repository<Issue, Long> {
    interface CountsRow {
        long getId();

        long getIssues();

        long getRequests();

        long getComments();

        long getReviews();

        long getDiffComments();

        long getCommits();
    }

    @WorkspaceAgnostic("The caller names repositories that the workspace connects")
    @NativeQuery("""
        WITH issues AS (SELECT id, repository_id FROM github.issue
                WHERE repository_id = ANY(CAST(:repositories AS bigint[])) AND deleted_at IS NULL),
            requests AS (SELECT id, repository_id FROM github.pull_request
                WHERE repository_id = ANY(CAST(:repositories AS bigint[])) AND deleted_at IS NULL),
            comments AS (SELECT i.repository_id FROM issues i JOIN github.comment c ON c.issue_id = i.id
                UNION ALL
                SELECT r.repository_id FROM requests r JOIN github.comment c ON c.pull_request_id = r.id),
            reviews AS (SELECT r.repository_id FROM requests r JOIN github.review v ON v.pull_request_id = r.id),
            diff_comments AS (SELECT r.repository_id FROM requests r
                JOIN github.review_comment c ON c.pull_request_id = r.id)
        SELECT p.id, (SELECT count(*) FROM issues i WHERE i.repository_id = p.id) AS issues,
            (SELECT count(*) FROM requests r WHERE r.repository_id = p.id) AS requests,
            (SELECT count(*) FROM comments c WHERE c.repository_id = p.id) AS comments,
            (SELECT count(*) FROM reviews v WHERE v.repository_id = p.id) AS reviews,
            (SELECT count(*) FROM diff_comments c WHERE c.repository_id = p.id) AS diff_comments,
            (SELECT count(*) FROM git_commit g WHERE g.repository_id = p.id) AS commits
        FROM unnest(CAST(:repositories AS bigint[])) p(id)
        """)
    List<CountsRow> count(Long[] repositories);
}
