package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("A project is shared by the workspaces of one GitLab server; a caller proves its connection first")
@Transactional(readOnly = true)
interface GitLabDeletedItemRepository extends Repository<GitLabDeletedItem, GitLabDeletedItem.Key> {
    String LOCK_KEY = "(hashtextextended('gitlab.deleted-item:' || CAST(:projectId AS text) || ':' || :kind || ':'"
            + " || CAST(:nativeId AS text), 0))";

    @Query(value = "SELECT count(pg_advisory_xact_lock_shared" + LOCK_KEY + ")", nativeQuery = true)
    long lockToStore(@Param("projectId") long projectId, @Param("kind") String kind, @Param("nativeId") long nativeId);

    @Query(value = "SELECT count(pg_advisory_xact_lock" + LOCK_KEY + ")", nativeQuery = true)
    long lockToDelete(@Param("projectId") long projectId, @Param("kind") String kind, @Param("nativeId") long nativeId);

    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    boolean existsById(GitLabDeletedItem.Key key);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            INSERT INTO gitlab.deleted_item (project_id, kind, native_id) VALUES (:projectId, :kind, :nativeId)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insert(@Param("projectId") long projectId, @Param("kind") String kind, @Param("nativeId") long nativeId);
}
