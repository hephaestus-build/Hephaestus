package de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredMessage;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@WorkspaceAgnostic("SCM mirror rows are shared across workspaces; callers validate the provider or monitored scope")
@Transactional(readOnly = true)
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
    @Transactional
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
    @Transactional(propagation = Propagation.MANDATORY)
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

    /**
     * The comments on the issue or the pull request itself, newest first, as stored. A projection rather than entities:
     * in the transaction that wrote a comment, an entity has the times that Java set, while the column has them as
     * PostgreSQL rounded them, so a digest of entities would differ from the same digest taken after the commit.
     */
    @WorkspaceAgnostic("Reads the comments of the one issue or pull request that the caller holds")
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredMessage(
            c.nativeId, a, c.body, c.authoredTextErased, c.createdAt, c.updatedAt)
        FROM IssueComment c LEFT JOIN c.author a
        WHERE c.issue.id = :workId OR c.pullRequest.id = :workId
        ORDER BY c.createdAt DESC NULLS FIRST, c.id DESC
        """)
    List<StoredMessage> findMessages(@Param("workId") long workId);

    @WorkspaceAgnostic("Reads the comments of the one issue or pull request that the caller holds")
    long countByIssue_Id(long issueId);

    /** The kind is the name of a {@code DiscussionEntries.Kind}. */
    record Present(String kind, long id) {}

    /**
     * Those of the named entries that this issue or pull request still has. A comment without words counts as removed,
     * and so does one of a review that is not submitted.
     */
    @NativeQuery("""
        WITH target AS (
            SELECT id, provider_id FROM github.issue WHERE id = :workId AND deleted_at IS NULL
            UNION ALL
            SELECT id, provider_id FROM github.pull_request WHERE id = :workId AND deleted_at IS NULL
        )
        SELECT 'ISSUE_COMMENT' AS kind, c.native_id AS id
        FROM target t JOIN github.comment c ON t.id IN (c.issue_id, c.pull_request_id) AND c.provider_id = t.provider_id
        WHERE c.native_id = ANY(CAST(:messages AS bigint[])) AND c.body ~ '[^[:space:]]'
        UNION ALL
        SELECT 'INLINE_COMMENT', c.native_id
        FROM target t JOIN github.review_comment c ON c.pull_request_id = t.id AND c.provider_id = t.provider_id
        WHERE c.native_id = ANY(CAST(:lineComments AS bigint[])) AND c.body ~ '[^[:space:]]' AND EXISTS (
            SELECT FROM github.review r
            WHERE r.id = c.review_id AND r.provider_id = c.provider_id AND r.pull_request_id = c.pull_request_id
              AND r.state NOT IN ('PENDING', 'UNKNOWN'))
        UNION ALL
        SELECT 'REVIEW_DECISION', r.native_id
        FROM target t JOIN github.review r ON r.pull_request_id = t.id AND r.provider_id = t.provider_id
        WHERE r.native_id = ANY(CAST(:decisions AS bigint[]))
        UNION ALL
        SELECT 'LINKED_ISSUE', i.id
        FROM target t JOIN github.issue i ON i.provider_id = t.provider_id
        JOIN github.repository place ON place.id=i.repository_id AND place.provider_id=i.provider_id
            JOIN item repository ON repository.workspace_id=:workspaceId AND repository.kind='github.repository'
                AND repository.server_id=place.provider_id AND repository.native_id=CAST(place.native_id AS text)
                AND repository.removed_at IS NULL
        WHERE i.id = ANY(CAST(:issues AS bigint[])) AND i.deleted_at IS NULL
        """)
    List<Present> findPresent(
            @Param("workspaceId") long workspaceId,
            @Param("workId") long workId,
            @Param("messages") Long[] messages,
            @Param("lineComments") Long[] lineComments,
            @Param("decisions") Long[] decisions,
            @Param("issues") Long[] issues);
}
