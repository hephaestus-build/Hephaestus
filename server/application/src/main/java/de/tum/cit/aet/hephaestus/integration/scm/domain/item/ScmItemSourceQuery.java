package de.tum.cit.aet.hephaestus.integration.scm.domain.item;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

@WorkspaceAgnostic("SCM mirror changes fan out to each explicitly registered workspace item")
public interface ScmItemSourceQuery extends Repository<Issue, Long> {
    @Query(
            value =
                    "SELECT workspace_id AS workspaceId,id AS itemId FROM item WHERE kind=:kind AND source_id=:sourceId",
            nativeQuery = true)
    List<WorkspaceItem> deletedItems(@Param("kind") String kind, @Param("sourceId") long sourceId);

    @Query("""
        SELECT p.id AS sourceId, p.repository.id AS repositoryId
        FROM PullRequest p JOIN p.closingIssues i
        JOIN RepositoryToMonitor pm ON pm.nameWithOwner = p.repository.nameWithOwner
            AND monitor_covers_repository(pm.workspace.id, pm.nativeId, p.repository.nativeId, p.repository.provider.id) = true
        JOIN RepositoryToMonitor im ON im.nameWithOwner = i.repository.nameWithOwner
            AND monitor_covers_repository(im.workspace.id, im.nativeId, i.repository.nativeId, i.repository.provider.id) = true
        WHERE pm.workspace.id = :workspaceId AND im.workspace.id = :workspaceId
          AND i.id = :issueId AND p.deletedAt IS NULL AND i.deletedAt IS NULL
        ORDER BY p.repository.id, p.id
        """)
    List<LinkedWork> closingPullRequests(@Param("workspaceId") long workspaceId, @Param("issueId") long issueId);

    @Query(
            value = "SELECT workspace_id FROM repository_to_monitor WHERE name_with_owner=:name ORDER BY workspace_id",
            nativeQuery = true)
    List<Long> monitoredWorkspaces(@Param("name") String name);

    interface LinkedWork {
        long getSourceId();

        long getRepositoryId();
    }

    interface WorkspaceItem {
        long getWorkspaceId();

        long getItemId();
    }
}
