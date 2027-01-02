package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.commit;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The commits that GitLab lists for a merge request. A caller proves its connection before it asks. */
@WorkspaceAgnostic("Merge requests are shared by the workspaces of one GitLab server; a caller holds its project first")
@Transactional(readOnly = true)
public interface MergeRequestCommitRepository extends Repository<MergeRequest, Long> {

    /**
     * The numbers of the merge requests updated before {@code before}, of those that are open or were updated since
     * {@code since}, that hold a commit with no linked author, or that hold more commits than are linked to them. An
     * unlinked commit can have an author whom nobody asked for: it was stored after the merge request was last read. The
     * head counts by itself, because the links to the commits that a force push replaced stay.
     */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Query(value = """
            SELECT CAST(m.iid AS text) FROM gitlab.merge_request m
            WHERE m.project_id = :projectId AND m.deleted_at IS NULL
              AND m.updated_at < :before AND (m.state IN ('opened', 'locked') OR m.updated_at >= :since)
              AND (m.commits > (SELECT count(*) FROM gitlab.merge_request_commit l WHERE l.merge_request_id = m.id)
                OR EXISTS (
                  SELECT 1 FROM gitlab.merge_request_commit l JOIN git.commit gc ON gc.id = l.commit_id
                  WHERE l.merge_request_id = m.id AND NOT EXISTS (
                    SELECT FROM git.commit_actor ca JOIN git.actor_account l ON l.actor_id=ca.actor_id
                    WHERE ca.commit_id=gc.id AND ca.role='AUTHOR' AND l.until IS NULL AND l.user_id IS NOT NULL
                  )
                ) OR EXISTS (
                  SELECT 1 FROM git.commit head
                  WHERE head.repository_id = m.project_id AND head.sha = m.head_sha AND NOT EXISTS (
                    SELECT FROM git.commit_actor ca JOIN git.actor_account l ON l.actor_id=ca.actor_id
                    WHERE ca.commit_id=head.id AND ca.role='AUTHOR' AND l.until IS NULL AND l.user_id IS NOT NULL
                  )
                ))
            ORDER BY m.updated_at DESC
            """, nativeQuery = true)
    List<String> findIidsWithUnlinkedAuthors(
            @Param("projectId") long projectId, @Param("since") Instant since, @Param("before") Instant before);

    /** Links a merge request to the stored commits of its project. A pair that is there already stays. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Modifying
    @Query(value = """
            INSERT INTO gitlab.merge_request_commit (merge_request_id, commit_id)
            SELECT m.id, gc.id FROM gitlab.merge_request m
            JOIN gitlab.project p ON p.id = m.project_id AND m.server_id = p.server_id
            JOIN git.commit gc ON gc.repository_id = p.id
            WHERE p.id = :projectId AND m.native_id = :nativeId AND m.deleted_at IS NULL AND gc.sha IN (:shas)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int link(@Param("projectId") long projectId, @Param("nativeId") long nativeId, @Param("shas") List<String> shas);
}
