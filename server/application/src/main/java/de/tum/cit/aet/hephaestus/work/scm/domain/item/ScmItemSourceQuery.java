package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("SCM mirror changes fan out to each explicitly registered workspace item")
public interface ScmItemSourceQuery extends Repository<Issue, Long> {
    @Query(value = """
        SELECT i.id FROM item i
        JOIN item parent ON parent.id=i.parent_id AND parent.workspace_id=i.workspace_id
        WHERE i.kind=:kind AND i.source_id=:issueId
        """, nativeQuery = true)
    List<Long> issueItems(String kind, long issueId);

    @Query(value = """
        SELECT 'general' AS kind, native_id AS nativeId
        FROM issue_comment WHERE issue_id=:pullRequestId AND provider_id=:providerId
          AND native_id=ANY(CAST(:general AS bigint[]))
        UNION ALL
        SELECT 'inline', native_id
        FROM pull_request_review_comment WHERE pull_request_id=:pullRequestId AND provider_id=:providerId
          AND native_id=ANY(CAST(:inline AS bigint[]))
        UNION ALL
        SELECT 'review', native_id
        FROM pull_request_review WHERE pull_request_id=:pullRequestId AND provider_id=:providerId
          AND native_id=ANY(CAST(:reviews AS bigint[]))
        """, nativeQuery = true)
    List<RecordedComment> recordedComments(
            long pullRequestId, long providerId, Long[] general, Long[] inline, Long[] reviews);

    interface RecordedComment {
        String getKind();

        long getNativeId();
    }

    @Query(
            value =
                    "SELECT workspace_id AS workspaceId,id AS itemId FROM item WHERE kind=:kind AND source_id=:sourceId",
            nativeQuery = true)
    List<WorkspaceItem> deletedItems(@Param("kind") String kind, @Param("sourceId") long sourceId);

    @Query("""
        SELECT p.id AS sourceId, p.repository.id AS repositoryId
        FROM PullRequest p JOIN p.closingIssues i
        JOIN RepositoryToMonitor pm ON pm.nameWithOwner = p.repository.nameWithOwner
            AND monitor_covers_repository(pm.workspace.id, pm.nativeId, p.repository.nativeId, p.repository.providerId) = true
        JOIN RepositoryToMonitor im ON im.nameWithOwner = i.repository.nameWithOwner
            AND monitor_covers_repository(im.workspace.id, im.nativeId, i.repository.nativeId, i.repository.providerId) = true
        WHERE pm.workspace.id = :workspaceId AND im.workspace.id = :workspaceId
          AND i.id = :issueId AND p.deletedAt IS NULL AND i.deletedAt IS NULL
        ORDER BY p.repository.id, p.id
        """)
    List<LinkedWork> closingPullRequests(@Param("workspaceId") long workspaceId, @Param("issueId") long issueId);

    /**
     * The workspaces that monitor this path, or {@code workspaceId} alone if it does. Their monitors stay until the
     * transaction ends: a removal that starts later waits and then finds what this transaction indexed, and one that
     * committed before is not in the answer. NOWAIT, because a removal that runs now can wait for a row of the caller.
     */
    @Query(value = """
        SELECT workspace_id FROM repository_to_monitor
        WHERE name_with_owner=:name AND workspace_id=COALESCE(CAST(:workspaceId AS bigint), workspace_id)
        ORDER BY workspace_id FOR KEY SHARE NOWAIT
        """, nativeQuery = true)
    @Transactional(propagation = Propagation.MANDATORY)
    List<Long> claimMonitoringWorkspaces(@Param("name") String name, @Param("workspaceId") @Nullable Long workspaceId);

    interface LinkedWork {
        long getSourceId();

        long getRepositoryId();
    }

    interface WorkspaceItem {
        long getWorkspaceId();

        long getItemId();
    }
}
