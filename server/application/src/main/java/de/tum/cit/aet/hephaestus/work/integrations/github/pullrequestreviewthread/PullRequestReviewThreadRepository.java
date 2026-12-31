package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewthread;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment.PullRequestReviewComment;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Review threads are shared mirror rows: a workspace reaches them through its monitored scope (ADR 0077). */
@WorkspaceAgnostic("SCM mirror rows are shared across workspaces; callers validate the provider or monitored scope")
public interface PullRequestReviewThreadRepository extends JpaRepository<PullRequestReviewThread, Long> {
    @WorkspaceAgnostic(
            "GitLab note reconciliation clears or deletes what the provider no longer lists, under one shared parent it syncs")
    @Modifying
    @Query(
            "UPDATE PullRequestReviewThread t SET t.rootComment = NULL WHERE t.pullRequest.id = :parentId AND t.rootComment.id IN :ids")
    int clearDeletedRoots(@Param("parentId") long parentId, @Param("ids") List<Long> ids);

    @WorkspaceAgnostic(
            "GitLab note reconciliation clears or deletes what the provider no longer lists, under one shared parent it syncs")
    @Modifying
    @Query(
            "DELETE FROM PullRequestReviewThread t WHERE t.pullRequest.id = :parentId AND t.id IN :ids AND NOT EXISTS (SELECT c.id FROM PullRequestReviewComment c WHERE c.thread = t)")
    int deleteEmptyReconciled(@Param("parentId") long parentId, @Param("ids") List<Long> ids);

    @Query(
            "SELECT COUNT(t) > 0 FROM PullRequestReviewThread t WHERE t.pullRequest.id = :parentId AND NOT EXISTS (SELECT c.id FROM PullRequestReviewComment c WHERE c.thread = t)")
    boolean existsEmptyByParentId(@Param("parentId") long parentId);

    Optional<PullRequestReviewThread> findByNativeIdAndProviderId(Long nativeId, Long providerId);

    /**
     * GitHub can list a different first comment after a deletion. A surviving comment identifies its thread even
     * when the webhook stored no node id or an earlier sync gave the same node id to an empty copy.
     * Return a scalar so the resolution writer can lock the row before it loads the entity.
     */
    default Optional<Long> findNativeIdByNodeOrComments(
            long providerId, long pullRequestId, @Nullable String nodeId, List<Long> commentIds, long firstId) {
        return findThreadOfComments(providerId, pullRequestId, commentIds)
                .or(() -> nodeId == null ? Optional.empty() : findThreadByNode(providerId, pullRequestId, nodeId))
                .or(() -> findThreadByRoot(providerId, pullRequestId, firstId));
    }

    @Query("""
            SELECT t.nativeId FROM PullRequestReviewThread t JOIN t.comments c
            WHERE t.providerId = :providerId AND t.pullRequest.id = :pullRequestId
              AND c.providerId = :providerId AND c.nativeId IN :commentIds
            ORDER BY t.id LIMIT 1
            """)
    Optional<Long> findThreadOfComments(
            @Param("providerId") long providerId,
            @Param("pullRequestId") long pullRequestId,
            @Param("commentIds") List<Long> commentIds);

    @Query("""
            SELECT t.nativeId FROM PullRequestReviewThread t
            WHERE t.providerId = :providerId AND t.pullRequest.id = :pullRequestId AND t.nodeId = :nodeId
            ORDER BY CASE WHEN t.comments IS EMPTY THEN 1 ELSE 0 END, t.id LIMIT 1
            """)
    Optional<Long> findThreadByNode(
            @Param("providerId") long providerId,
            @Param("pullRequestId") long pullRequestId,
            @Param("nodeId") String nodeId);

    @Query("""
            SELECT t.nativeId FROM PullRequestReviewThread t
            WHERE t.providerId = :providerId AND t.pullRequest.id = :pullRequestId AND t.nativeId = :firstId
            """)
    Optional<Long> findThreadByRoot(
            @Param("providerId") long providerId,
            @Param("pullRequestId") long pullRequestId,
            @Param("firstId") long firstId);

    /**
     * Records the thread's node id when it has none. It writes only that column, so a resolution that a webhook
     * commits meanwhile stays as written.
     */
    @WorkspaceAgnostic("Sync completes the identity of one shared mirror row that it read by its provider id")
    @Modifying(flushAutomatically = true)
    @Query("UPDATE PullRequestReviewThread t SET t.nodeId = :nodeId WHERE t.id = :id AND t.nodeId IS NULL")
    int completeNodeId(@Param("id") long id, @Param("nodeId") String nodeId);

    /** Records the thread's root comment when it has none, in that column alone, like {@link #completeNodeId}. */
    @WorkspaceAgnostic("Sync completes the root comment of one shared mirror row that it read by its provider id")
    @Modifying(flushAutomatically = true)
    @Query("UPDATE PullRequestReviewThread t SET t.rootComment = :root WHERE t.id = :id AND t.rootComment IS NULL")
    int completeRootComment(@Param("id") long id, @Param("root") PullRequestReviewComment root);

    /**
     * Locks the thread without loading it, so a compare with its stored resolution and the write after it are atomic.
     * It must be the transaction's first read of the thread: the caller then reads it through
     * {@link #findByNativeIdAndProviderId}, which sees what the last writer committed.
     */
    @WorkspaceAgnostic("Sync locks one shared mirror row of a repository taken from the provider event")
    @Query(
            value =
                    "SELECT id FROM pull_request_review_thread WHERE native_id = :nativeId AND provider_id = :providerId"
                            + " FOR NO KEY UPDATE",
            nativeQuery = true)
    Optional<Long> lockByNativeIdAndProviderId(@Param("nativeId") long nativeId, @Param("providerId") long providerId);

    Optional<PullRequestReviewThread> findByNodeIdAndProviderId(String nodeId, Long providerId);

    @Query("SELECT t.id FROM PullRequestReviewThread t WHERE t.pullRequest.id = :pullRequestId ORDER BY t.id DESC")
    List<Long> findRecentIdsByPullRequestId(@Param("pullRequestId") Long pullRequestId, Pageable pageable);

    @Query("SELECT DISTINCT t FROM PullRequestReviewThread t "
            + "LEFT JOIN FETCH t.resolvedBy LEFT JOIN FETCH t.comments c LEFT JOIN FETCH c.author LEFT JOIN FETCH c.review "
            + "WHERE t.id IN :ids ORDER BY t.id")
    List<PullRequestReviewThread> findAllByIdWithResolvedBy(@Param("ids") List<Long> ids);
}
