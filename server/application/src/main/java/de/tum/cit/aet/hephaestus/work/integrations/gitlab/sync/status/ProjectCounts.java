package de.tum.cit.aet.hephaestus.work.integrations.gitlab.sync.status;

import de.tum.cit.aet.hephaestus.work.scm.sync.status.ScmResourceCountReader.ScmResourceCounts;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** How much of each project is stored, for all projects of a connection in one query. */
@Component
@RequiredArgsConstructor
class ProjectCounts {
    private final JdbcClient jdbc;

    /** The caller names projects that the workspace connects. A project with nothing stored counts zero. */
    Map<Long, ScmResourceCounts> of(Collection<Long> projectIds) {
        if (projectIds.isEmpty()) return Map.of();
        var counts = new HashMap<Long, ScmResourceCounts>();
        jdbc.sql("""
                WITH issues AS (SELECT id, project_id FROM gitlab.issue
                        WHERE project_id = ANY(:projects) AND deleted_at IS NULL),
                    requests AS (SELECT id, project_id FROM gitlab.merge_request
                        WHERE project_id = ANY(:projects) AND deleted_at IS NULL),
                    notes AS (SELECT i.project_id, false AS on_diff FROM issues i JOIN gitlab.note n ON n.issue_id = i.id
                        UNION ALL
                        SELECT r.project_id, n.new_path IS NOT NULL OR n.old_path IS NOT NULL
                        FROM requests r JOIN gitlab.note n ON n.merge_request_id = r.id),
                    reviews AS (SELECT r.project_id FROM requests r
                        JOIN gitlab.approval a ON a.merge_request_id = r.id WHERE a.withdrawn_at IS NULL)
                SELECT p.id, (SELECT count(*) FROM issues i WHERE i.project_id = p.id) AS issues,
                    (SELECT count(*) FROM requests r WHERE r.project_id = p.id) AS requests,
                    (SELECT count(*) FROM notes n WHERE n.project_id = p.id AND NOT n.on_diff) AS comments,
                    (SELECT count(*) FROM reviews r WHERE r.project_id = p.id) AS reviews,
                    (SELECT count(*) FROM notes n WHERE n.project_id = p.id AND n.on_diff) AS diff_comments,
                    (SELECT count(*) FROM git_commit c WHERE c.repository_id = p.id) AS commits
                FROM unnest(:projects) p(id)
                """).param("projects", projectIds.toArray(Long[]::new)).query(row -> {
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
