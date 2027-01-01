package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewthread;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface ReviewThreadStateRepository extends Repository<PullRequestReviewThread, Long> {
    interface ThreadRow {
        long getWorkspaceId();

        long getItemId();

        String getThreadRef();

        /** The provider id of the account that resolved the thread, as the thread records it. */
        @Nullable
        Long getResolvedBy();

        /** The provider id of the account that sent the event, when the event names one. */
        @Nullable
        Long getSender();
    }

    /**
     * The workspaces that index the thread's work. {@code actorUserId} is the local user who sent the event; the row
     * names that user's provider id, or the thread's resolver.
     */
    @WorkspaceAgnostic("A shared provider thread event discovers indexed workspaces; it returns identifiers only")
    @Query(value = """
        SELECT i.workspace_id AS workspaceId,i.id AS itemId,t.node_id AS threadRef,r.native_id AS resolvedBy,
          (SELECT s.native_id FROM "user" s WHERE s.id=CAST(:actorUserId AS BIGINT)) AS sender FROM item i
        JOIN github.pull_request pr ON pr.provider_id=i.server_id AND CAST(pr.native_id AS text)=i.native_id
        JOIN github.review_thread t ON t.pull_request_id=pr.id AND t.id=:threadId
        LEFT JOIN "user" r ON r.id=t.resolved_by_id
        WHERE i.kind='github.pull_request' AND i.removed_at IS NULL AND t.node_id IS NOT NULL
        """, nativeQuery = true)
    List<ThreadRow> find(@Param("threadId") long threadId, @Param("actorUserId") @Nullable Long actorUserId);

    interface StateRow {
        String getThreadRef();

        boolean isResolved();
    }

    /** The mirrored threads named by {@code threadRefs} on the workspace's pull and merge request items. */
    @Query(value = """
        SELECT t.node_id AS threadRef, t.state = 'RESOLVED' AS resolved FROM item i
        JOIN github.pull_request pr ON pr.provider_id=i.server_id AND CAST(pr.native_id AS text)=i.native_id
        JOIN github.review_thread t ON t.pull_request_id=pr.id
        WHERE i.workspace_id = :workspaceId AND i.id IN (:itemIds) AND i.kind = 'github.pull_request' AND i.removed_at IS NULL
          AND t.node_id IN (:threadRefs) AND t.state IS NOT NULL
          AND (EXISTS (SELECT 1 FROM github.review_comment c WHERE c.thread_id = t.id)
            OR NOT EXISTS (
              SELECT 1 FROM github.review_thread other
              JOIN github.review_comment c ON c.thread_id = other.id
              WHERE other.pull_request_id = t.pull_request_id AND other.node_id = t.node_id))
        """, nativeQuery = true)
    List<StateRow> states(
            @Param("workspaceId") long workspaceId,
            @Param("itemIds") Collection<Long> itemIds,
            @Param("threadRefs") Collection<String> threadRefs);
}
