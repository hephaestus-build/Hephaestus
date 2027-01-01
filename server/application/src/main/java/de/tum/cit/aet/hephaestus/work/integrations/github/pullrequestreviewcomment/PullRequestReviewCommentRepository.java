package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("SCM mirror rows are shared across workspaces; callers validate the provider or monitored scope")
@Transactional(readOnly = true)
public interface PullRequestReviewCommentRepository extends JpaRepository<PullRequestReviewComment, Long> {
    Optional<PullRequestReviewComment> findByNativeIdAndProviderId(Long nativeId, Long providerId);

    @WorkspaceAgnostic("A provider's delete names the shared mirror row by provider and native id")
    @Query(
            "SELECT c.pullRequest.id FROM PullRequestReviewComment c WHERE c.nativeId = :nativeId AND c.providerId = :providerId")
    Optional<Long> findPullRequestId(@Param("nativeId") long nativeId, @Param("providerId") long providerId);

    /** Deletes one shared mirror row. The foreign keys clear its optional links from the thread and surviving replies. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("A provider's delete removes the shared mirror row that it names by provider and native id")
    @Modifying
    @Query("DELETE FROM PullRequestReviewComment c WHERE c.nativeId = :nativeId AND c.providerId = :providerId")
    int deleteByNativeIdAndProviderId(@Param("nativeId") Long nativeId, @Param("providerId") Long providerId);

    /** Locks the comment, so a compare with its stored {@code updated_at} and the write after it are atomic. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM PullRequestReviewComment c WHERE c.nativeId = :nativeId AND c.providerId = :providerId")
    Optional<PullRequestReviewComment> findForUpdateByNativeIdAndProviderId(
            @Param("nativeId") Long nativeId, @Param("providerId") Long providerId);

    /**
     * Leaves a note as its author's erasure does: no author, no words, no review, and the erased-text mark, so a later
     * write that names another author or none cannot restore the words (#6208). It flushes first and writes only these
     * columns, so the note keeps its place in its thread.
     *
     * @return 1 when the note still had an author, words or a review, else 0
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "Blanks one shared mirror row by its ID, which the caller found and locked by its provider and the provider's ID")
    @Modifying(flushAutomatically = true)
    @Query(value = """
        UPDATE github.review_comment SET author_id = NULL, body = NULL, review_id = NULL, authored_text_erased = true
        WHERE id = :id AND (author_id IS NOT NULL OR body IS NOT NULL OR review_id IS NOT NULL)
        """, nativeQuery = true)
    int withhold(@Param("id") long id);

    /**
     * The comments of submitted reviews with their author, thread and parent, newest first. The caller leaves out what
     * Hephaestus posted.
     */
    @Query("""
        SELECT c FROM PullRequestReviewComment c
        LEFT JOIN FETCH c.author LEFT JOIN FETCH c.thread LEFT JOIN FETCH c.inReplyTo parent
        LEFT JOIN FETCH parent.author
        WHERE c.pullRequest.id = :pullRequestId AND EXISTS (
            SELECT 1 FROM PullRequestReview r
            WHERE r.id = c.review.id AND r.providerId = c.providerId AND r.pullRequest.id = c.pullRequest.id
                AND r.state NOT IN ('PENDING', 'UNKNOWN'))
        ORDER BY c.createdAt DESC NULLS FIRST, c.id DESC
        """)
    @WorkspaceAgnostic("Reads the shared mirror rows of one pull request that the caller resolved in its workspace")
    List<PullRequestReviewComment> findSubmittedByPullRequestId(
            @Param("pullRequestId") long pullRequestId, Limit limit);
}
