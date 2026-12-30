package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("SCM mirror changes fan out to each explicitly registered workspace item")
public interface ScmItemSourceQuery extends Repository<Issue, Long> {
    @NativeQuery("""
        SELECT i.id, p.type AS tool FROM item i
        JOIN item parent ON parent.id=i.parent_id AND parent.workspace_id=i.workspace_id
            AND parent.kind='scm.repository' AND parent.connection_id=i.connection_id AND parent.source_tool=i.source_tool
        JOIN issue w ON w.id=i.source_id AND w.repository_id=parent.source_id
        JOIN identity_provider_view p ON p.id=w.provider_id
        WHERE i.kind=:kind AND i.source_id=:issueId AND i.source_tool=p.type
        """)
    @WorkspaceAgnostic(
            "A mirror event names a global issue. Find each registered import with its matching parent and provider.")
    List<IssueItem> issueItems(String kind, long issueId);

    record IssueItem(long id, String tool) {}

    @Query(
            value = "SELECT workspace_id AS workspaceId,id AS itemId FROM item WHERE kind=:kind AND"
                    + " source_id=:sourceId",
            nativeQuery = true)
    List<WorkspaceItem> deletedItems(@Param("kind") String kind, @Param("sourceId") long sourceId);

    @Query("""
        SELECT p.id AS sourceId, p.repository.id AS repositoryId
        FROM PullRequest p JOIN p.closingIssues i
        JOIN RepositoryToMonitor pm ON pm.nameWithOwner = p.repository.nameWithOwner
            AND monitor_covers_repository(pm.workspaceId, pm.connectionId, pm.nativeId, pm.providerId, p.repository.nativeId, p.repository.providerId) = true
        JOIN RepositoryToMonitor im ON im.nameWithOwner = i.repository.nameWithOwner
            AND monitor_covers_repository(im.workspaceId, im.connectionId, im.nativeId, im.providerId, i.repository.nativeId, i.repository.providerId) = true
        WHERE pm.workspaceId = :workspaceId AND im.workspaceId = :workspaceId AND pm.connectionId=im.connectionId AND pm.connectionId=:connectionId
          AND i.id = :issueId AND p.deletedAt IS NULL AND i.deletedAt IS NULL
        ORDER BY p.repository.id, p.id
        """)
    List<LinkedWork> closingPullRequests(
            @Param("workspaceId") long workspaceId, long connectionId, @Param("issueId") long issueId);

    /**
     * The workspaces that monitor this repository, or {@code workspaceId} alone if it does. Their monitors stay until the
     * transaction ends: a removal that starts later waits and then finds what this transaction indexed, and one that
     * committed before is not in the answer. NOWAIT, because a removal that runs now can wait for a row of the caller.
     */
    @Query(value = """
        SELECT m.workspace_id AS workspaceId, m.connection_id AS connectionId FROM repository_to_monitor m
        JOIN workspace_source_provider s ON s.workspace_id=m.workspace_id AND s.connection_id=m.connection_id
          AND s.provider_id=m.provider_id AND s.sync_problem IS NULL
        WHERE m.provider_id=:providerId AND m.native_id=:nativeId AND m.name_with_owner=:nameWithOwner
          AND (CAST(:workspaceId AS bigint) IS NULL OR m.workspace_id=:workspaceId)
        ORDER BY m.workspace_id, m.native_id, m.id FOR KEY SHARE OF m NOWAIT
        """, nativeQuery = true)
    @Transactional(propagation = Propagation.MANDATORY)
    List<Import> claimMonitoringWorkspaces(
            long providerId, long nativeId, String nameWithOwner, @Nullable Long workspaceId);

    record Import(long workspaceId, long connectionId) {}

    interface LinkedWork {
        long getSourceId();

        long getRepositoryId();
    }

    interface WorkspaceItem {
        long getWorkspaceId();

        long getItemId();
    }

    @Query(value = """
        SELECT i.workspace_id AS workspaceId, i.id AS itemId
        FROM issue w JOIN repository r ON r.id=w.repository_id AND w.provider_id=r.provider_id
        JOIN identity_provider_view p ON p.id=r.provider_id
        JOIN item i ON i.source_id=w.id AND i.kind=CASE w.issue_type WHEN 'PULL_REQUEST' THEN 'scm.pull_request' ELSE 'scm.issue' END
        WHERE r.id=:repositoryId AND p.type=:provider
          AND ((:nativeParent AND w.issue_type='PULL_REQUEST' AND w.native_id=:parent)
            OR (NOT :nativeParent AND w.id=:parent))
        ORDER BY i.workspace_id, i.id
        """, nativeQuery = true)
    @WorkspaceAgnostic(
            "The provider names the parent in the shared mirror. Each item carries the workspace for its later writes.")
    List<WorkspaceItem> commentItems(long repositoryId, String provider, long parent, boolean nativeParent);
}
