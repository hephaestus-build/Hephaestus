package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The discussions of one GitLab server. A caller proves its connection before it asks. */
@WorkspaceAgnostic(
        "Discussions are shared by the workspaces of one GitLab server; a caller proves its connection first")
@Transactional(readOnly = true)
public interface DiscussionRepository extends JpaRepository<Discussion, Long> {
    /** An issue and a merge request never have the same row id, so one id names the work. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Query("""
            SELECT d FROM Discussion d
            WHERE d.serverId = :serverId AND d.nativeId = :nativeId
                AND (d.mergeRequest.id = :workId OR d.issue.id = :workId)
            """)
    Optional<Discussion> find(
            @Param("serverId") long serverId, @Param("workId") long workId, @Param("nativeId") String nativeId);

    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Query("""
            SELECT d.id FROM Discussion d
            WHERE (d.mergeRequest.id = :workId OR d.issue.id = :workId)
                AND NOT EXISTS (SELECT n.id FROM Note n WHERE n.discussion = d)
            """)
    List<Long> findEmpty(@Param("workId") long workId);

    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Query("SELECT d.id FROM Discussion d WHERE d.mergeRequest.id = :workId OR d.issue.id = :workId")
    List<Long> findIds(@Param("workId") long workId);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Modifying(flushAutomatically = true)
    @Query(
            "DELETE FROM Discussion d WHERE d.id IN :ids AND NOT EXISTS (SELECT n.id FROM Note n WHERE n.discussion = d)")
    int deleteEmpty(@Param("ids") Collection<Long> ids);
}
