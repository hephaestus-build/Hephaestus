package de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.NoteIdProjection;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.RepositoryItemCountProjection;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

@WorkspaceAgnostic("SCM mirror rows are shared across workspaces; callers validate the provider or monitored scope")
public interface PullRequestReviewCommentRepository extends JpaRepository<PullRequestReviewComment, Long> {
    @Query(
            "SELECT c.id AS id, c.nativeId AS nativeId FROM PullRequestReviewComment c WHERE c.pullRequest.id = :parentId"
                    + " AND COALESCE(c.createdAt, :createdBefore) <= :createdBefore")
    List<NoteIdProjection> findNoteIdsByParentId(
            @Param("parentId") long parentId, @Param("createdBefore") Instant createdBefore);

    @WorkspaceAgnostic(
            "GitLab note reconciliation clears or deletes what the provider no longer lists, under one shared parent it syncs")
    @Modifying
    @Query(
            "UPDATE PullRequestReviewComment c SET c.inReplyTo = NULL WHERE c.pullRequest.id = :parentId AND c.inReplyTo.id IN :ids")
    int clearDeletedReplies(@Param("parentId") long parentId, @Param("ids") Collection<Long> ids);

    @WorkspaceAgnostic(
            "GitLab note reconciliation clears or deletes what the provider no longer lists, under one shared parent it syncs")
    @Modifying
    @Query("DELETE FROM PullRequestReviewComment c WHERE c.pullRequest.id = :parentId AND c.id IN :ids")
    int deleteReconciled(@Param("parentId") long parentId, @Param("ids") Collection<Long> ids);

    Optional<PullRequestReviewComment> findByNativeIdAndProviderId(Long nativeId, Long providerId);

    /** Deletes one shared mirror row. The foreign keys clear its optional links from the thread and surviving replies. */
    @WorkspaceAgnostic("A provider's delete removes the shared mirror row that it names by provider and native id")
    @Modifying
    @Query("DELETE FROM PullRequestReviewComment c WHERE c.nativeId = :nativeId AND c.providerId = :providerId")
    int deleteByNativeIdAndProviderId(@Param("nativeId") Long nativeId, @Param("providerId") Long providerId);

    /** Locks the comment, so a compare with its stored {@code updated_at} and the write after it are atomic. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM PullRequestReviewComment c WHERE c.nativeId = :nativeId AND c.providerId = :providerId")
    Optional<PullRequestReviewComment> findForUpdateByNativeIdAndProviderId(
            @Param("nativeId") Long nativeId, @Param("providerId") Long providerId);

    boolean existsByNativeIdAndProviderId(Long nativeId, Long providerId);

    /**
     * Leaves a note as its author's erasure does: no author, no words, no review, and the erased-text mark, so a later
     * write that names another author or none cannot restore the words (#6208). It flushes first and writes only these
     * columns, so the note keeps its place in its thread.
     *
     * @return 1 when the note still had an author, words or a review, else 0
     */
    @WorkspaceAgnostic(
            "Blanks one shared mirror row by its ID, which the caller found and locked by its provider and the provider's ID")
    @Modifying(flushAutomatically = true)
    @Query(value = """
        UPDATE pull_request_review_comment SET author_id = NULL, body = NULL, review_id = NULL, authored_text_erased = true
        WHERE id = :id AND (author_id IS NOT NULL OR body IS NOT NULL OR review_id IS NOT NULL)
        """, nativeQuery = true)
    int withhold(@Param("id") long id);

    /**
     * Per-repository review-comment count for the sync-observability breakdown, batched over every
     * repository of a connection in one grouped join. Joins through the direct {@code pullRequest}
     * association rather than {@code review} — a review comment always has the former, while the
     * latter is null for comments that arrive outside a review decision.
     *
     * <p>Comments of a tombstoned pull request are excluded, matching how the pull-request count itself
     * already drops tombstoned rows. A review comment has no tombstone of its own; the parent's is the
     * only signal, and counting orphans of a deleted PR would leave this row permanently inflated. The
     * predicate rides the {@code c.pullRequest} join the grouping already needs.
     */
    @WorkspaceAgnostic(
            "Counts the shared mirror rows of repositories that the caller resolved through the workspace's monitors")
    @Query("SELECT c.pullRequest.repository.id AS repositoryId, COUNT(c) AS itemCount "
            + "FROM PullRequestReviewComment c "
            + "WHERE c.pullRequest.repository.id IN :repositoryIds AND c.pullRequest.deletedAt IS NULL "
            + "GROUP BY c.pullRequest.repository.id")
    List<RepositoryItemCountProjection> countGroupedByRepositoryIds(
            @Param("repositoryIds") Collection<Long> repositoryIds);

    /** GitLab notes have no parent review. GitHub needs the submitted review on this exact pull request. */
    String SUBMITTED = """
            (EXISTS (SELECT 1 FROM identity_provider_view ip WHERE ip.id=c.provider_id AND ip.type='GITLAB')
             OR EXISTS (SELECT 1 FROM pull_request_review submitted WHERE submitted.id=c.review_id
                AND submitted.provider_id=c.provider_id AND submitted.pull_request_id=c.pull_request_id
                AND submitted.state NOT IN ('PENDING','UNKNOWN')))
            """;

    /** The newest comments with their author, thread and parent. The caller applies delivery provenance. */
    @WorkspaceAgnostic("Reads the shared mirror rows of one pull request that the caller resolved in its workspace")
    @Query("SELECT prrc FROM PullRequestReviewComment prrc LEFT JOIN FETCH prrc.author "
            + "LEFT JOIN FETCH prrc.thread LEFT JOIN FETCH prrc.inReplyTo "
            + "WHERE prrc.pullRequest.id = :pullRequestId "
            + "AND (:gitLab = true OR EXISTS (SELECT 1 FROM PullRequestReview linked WHERE linked.id=prrc.review.id "
            + "AND linked.providerId=prrc.providerId AND linked.pullRequest.id=prrc.pullRequest.id AND linked.state NOT IN ('PENDING','UNKNOWN'))) "
            + "ORDER BY prrc.createdAt DESC, prrc.id DESC")
    @WorkspaceAgnostic("Reads the shared mirror rows of one pull request that the caller resolved in its workspace")
    List<PullRequestReviewComment> findRecentWithContextByPullRequestId(
            @Param("pullRequestId") Long pullRequestId, @Param("gitLab") boolean gitLab, Pageable pageable);

    Optional<PullRequestReviewComment> findFirstByThreadIdOrderByCreatedAtAsc(Long threadId);
}
