package de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
@WorkspaceAgnostic("SCM mirror rows are shared across workspaces; callers validate the provider or monitored scope")
public interface IssueCommentRepository extends JpaRepository<IssueComment, Long> {
    /** Every workspace's mirror rows. Only tests call it, to check what sync stored; production code reads by scope. */
    @Override
    @WorkspaceAgnostic("Reads every workspace's mirror rows; only tests call it, to check what sync stored")
    long count();

    /** Every workspace's mirror rows. Only tests call it, to check what sync stored; production code reads by scope. */
    @Override
    @WorkspaceAgnostic("Reads every workspace's mirror rows; only tests call it, to check what sync stored")
    List<IssueComment> findAll();

    /** Deletes every workspace's mirror rows. Only tests call it, to start from an empty mirror. */
    @Override
    @WorkspaceAgnostic("Deletes every workspace's mirror rows; only tests call it, to start from an empty mirror")
    void deleteAll();

    Optional<IssueComment> findByNativeIdAndProviderId(Long nativeId, Long providerId);

    /**
     * Leaves a note as its author's erasure does: no author, no words, and the erased-text mark, so a later write that
     * names another author or none cannot restore the words (#6208). It flushes first and writes only these.
     *
     * @return 1 when the note still had an author or words, else 0
     */
    @WorkspaceAgnostic(
            "Blanks one shared mirror row by its ID, which the caller found and locked by its provider and the provider's ID")
    @Modifying(flushAutomatically = true)
    @Query(value = """
        UPDATE github.comment SET author_id = NULL, body = NULL, authored_text_erased = true
        WHERE id = :id AND (author_id IS NOT NULL OR body IS NOT NULL)
        """, nativeQuery = true)
    int withhold(@Param("id") long id);

    /** Locks the comment, so a compare with its stored {@code updated_at} and the write after it are atomic. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM IssueComment c WHERE c.nativeId = :nativeId AND c.providerId = :providerId")
    Optional<IssueComment> findForUpdateByNativeIdAndProviderId(
            @Param("nativeId") Long nativeId, @Param("providerId") Long providerId);

    /** The comments on the pull request itself with their author, oldest first. */
    @Query("""
        SELECT c FROM IssueComment c LEFT JOIN FETCH c.author
        WHERE c.pullRequest.id = :pullRequestId ORDER BY c.createdAt, c.id
        """)
    List<IssueComment> findByPullRequestIdWithAuthor(@Param("pullRequestId") long pullRequestId);
}
