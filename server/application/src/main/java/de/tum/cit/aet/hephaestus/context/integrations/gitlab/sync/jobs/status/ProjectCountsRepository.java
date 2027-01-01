package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.status;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** How much of each project is stored. */
@Transactional(readOnly = true)
interface ProjectCountsRepository extends Repository<Project, Long> {
    record Stored(
            long projectId, long issues, long requests, long comments, long reviews, long diffComments, long commits) {}

    /** One row for each project. A project with nothing stored counts zero. */
    @WorkspaceAgnostic("The caller names projects that the workspace connects")
    @NativeQuery("""
            WITH issues AS (SELECT id, project_id FROM gitlab.issue
                    WHERE project_id = ANY(CAST(:projectIds AS bigint[])) AND deleted_at IS NULL),
                requests AS (SELECT id, project_id FROM gitlab.merge_request
                    WHERE project_id = ANY(CAST(:projectIds AS bigint[])) AND deleted_at IS NULL),
                notes AS (SELECT i.project_id, false AS on_diff FROM issues i JOIN gitlab.note n ON n.issue_id = i.id
                    UNION ALL
                    SELECT r.project_id, n.new_path IS NOT NULL OR n.old_path IS NOT NULL
                    FROM requests r JOIN gitlab.note n ON n.merge_request_id = r.id),
                approvals AS (SELECT r.project_id FROM requests r
                    JOIN gitlab.approval a ON a.merge_request_id = r.id WHERE a.withdrawn_at IS NULL)
            SELECT p.id, (SELECT count(*) FROM issues i WHERE i.project_id = p.id) AS issues,
                (SELECT count(*) FROM requests r WHERE r.project_id = p.id) AS requests,
                (SELECT count(*) FROM notes n WHERE n.project_id = p.id AND NOT n.on_diff) AS comments,
                (SELECT count(*) FROM approvals a WHERE a.project_id = p.id) AS reviews,
                (SELECT count(*) FROM notes n WHERE n.project_id = p.id AND n.on_diff) AS diff_comments,
                (SELECT count(*) FROM git_commit c WHERE c.repository_id = p.id) AS commits
            FROM unnest(CAST(:projectIds AS bigint[])) p(id)
            """)
    List<Stored> count(Long[] projectIds);
}
