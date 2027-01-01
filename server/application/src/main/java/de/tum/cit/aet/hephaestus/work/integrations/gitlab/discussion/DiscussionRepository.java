package de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion;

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
            WHERE d.providerId = :providerId AND d.nativeId = :nativeId
                AND (d.mergeRequest.id = :workId OR d.issue.id = :workId)
            """)
    Optional<Discussion> find(
            @Param("providerId") long providerId, @Param("workId") long workId, @Param("nativeId") String nativeId);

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

    interface OnItem {
        long getWorkspaceId();

        long getItemId();
    }

    /** The items of the merge request, one in each workspace that imports it. */
    @Query(value = """
            SELECT i.workspace_id AS "workspaceId", i.id AS "itemId" FROM item i
            JOIN gitlab.merge_request m ON m.provider_id=i.server_id AND CAST(m.native_id AS text)=i.native_id
            WHERE i.kind='gitlab.merge_request' AND m.id=:mergeRequestId AND i.removed_at IS NULL
            """, nativeQuery = true)
    List<OnItem> findItems(@Param("mergeRequestId") long mergeRequestId);

    interface State {
        String getNativeId();

        boolean isResolved();
    }

    /** The state of the named discussions on the workspace's merge requests. */
    @Query(value = """
            SELECT d.native_id AS "nativeId", d.resolved AS "resolved" FROM item i
            JOIN gitlab.merge_request m ON m.provider_id=i.server_id AND CAST(m.native_id AS text)=i.native_id
            JOIN gitlab.discussion d ON d.merge_request_id = m.id AND d.provider_id = m.provider_id
            WHERE i.workspace_id = :workspaceId AND i.id IN (:itemIds) AND i.kind='gitlab.merge_request' AND i.removed_at IS NULL
                AND d.native_id IN (:nativeIds) AND d.resolved IS NOT NULL
            """, nativeQuery = true)
    List<State> findStates(
            @Param("workspaceId") long workspaceId,
            @Param("itemIds") Collection<Long> itemIds,
            @Param("nativeIds") Collection<String> nativeIds);
}
