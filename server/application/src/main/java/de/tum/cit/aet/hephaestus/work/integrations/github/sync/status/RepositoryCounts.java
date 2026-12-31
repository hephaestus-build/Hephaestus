package de.tum.cit.aet.hephaestus.work.integrations.github.sync.status;

import de.tum.cit.aet.hephaestus.work.scm.sync.status.ScmResourceCounts;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** How much of each repository is stored, for all repositories of a connection in one query. */
@Component
@RequiredArgsConstructor
class RepositoryCounts {
    private final JdbcClient jdbc;

    /** The caller names repositories that the workspace connects. A repository with nothing stored counts zero. */
    Map<Long, ScmResourceCounts> of(Collection<Long> repositoryIds) {
        if (repositoryIds.isEmpty()) return Map.of();
        var counts = new HashMap<Long, ScmResourceCounts>();
        jdbc.sql("""
                WITH issues AS (SELECT id, repository_id FROM github.issue
                        WHERE repository_id = ANY(:repositories) AND deleted_at IS NULL),
                    requests AS (SELECT id, repository_id FROM github.pull_request
                        WHERE repository_id = ANY(:repositories) AND deleted_at IS NULL),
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
                FROM unnest(:repositories) p(id)
                """).param("repositories", repositoryIds.toArray(Long[]::new)).query(row -> {
            counts.put(
                    row.getLong("id"),
                    new ScmResourceCounts(
                            row.getLong("issues"),
                            row.getLong("requests"),
                            row.getLong("comments"),
                            row.getLong("reviews"),
                            row.getLong("diff_comments"),
                            row.getLong("commits")));
        });
        return counts;
    }
}
