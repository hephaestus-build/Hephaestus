package de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The notes of one GitLab server. A caller proves its connection before it asks. */
@WorkspaceAgnostic("Notes are shared by the workspaces of one GitLab server; a caller proves its connection first")
@Transactional(readOnly = true)
public interface NoteRepository extends JpaRepository<Note, Long> {
    Optional<Note> findByProviderIdAndNativeId(long providerId, long nativeId);

    /** The lock makes the compare with the stored note and the write after it one step. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT n FROM Note n WHERE n.providerId = :providerId AND n.nativeId = :nativeId")
    Optional<Note> lock(@Param("providerId") long providerId, @Param("nativeId") long nativeId);

    /** The note that started the discussion, as far as it is stored. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    Optional<Note> findFirstByDiscussion_IdOrderByCreatedAtAscNativeIdAsc(long discussionId);

    /** The notes on the changes of a merge request, oldest first. */
    @WorkspaceAgnostic("Reads the stored rows of an indexed item; its project is authorized before use")
    @Query("""
            SELECT n FROM Note n LEFT JOIN FETCH n.author LEFT JOIN FETCH n.discussion d LEFT JOIN FETCH d.resolvedBy
            WHERE n.mergeRequest.id = :mergeRequestId AND (n.newPath IS NOT NULL OR n.oldPath IS NOT NULL)
            ORDER BY n.createdAt, n.nativeId
            """)
    List<Note> findOnChanges(@Param("mergeRequestId") long mergeRequestId);

    /** The notes on the merge request itself, oldest first. */
    @WorkspaceAgnostic("Reads the stored rows of an indexed item; its project is authorized before use")
    @Query("""
            SELECT n FROM Note n LEFT JOIN FETCH n.author
            WHERE n.mergeRequest.id = :mergeRequestId AND n.newPath IS NULL AND n.oldPath IS NULL
            ORDER BY n.createdAt, n.nativeId
            """)
    List<Note> findOnWhole(@Param("mergeRequestId") long mergeRequestId);

    /** Leaves a note as its author's erasure does. The database takes the author and the words with the mark. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Modifying(flushAutomatically = true)
    @Query(
            value = "UPDATE gitlab.note SET authored_text_erased = TRUE WHERE id = :id AND NOT authored_text_erased",
            nativeQuery = true)
    int withhold(@Param("id") long id);

    interface Listed {
        long getId();

        long getNativeId();

        boolean isOnChanges();
    }

    /** The notes that were there before {@code settled}: a list that GitLab gives now names each of them. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Query(value = """
            SELECT n.id AS id, n.native_id AS "nativeId",
                (n.new_path IS NOT NULL OR n.old_path IS NOT NULL) AS "onChanges"
            FROM gitlab.note n
            WHERE (n.merge_request_id = :workId OR n.issue_id = :workId)
                AND (n.created_at IS NULL OR n.created_at <= :settled)
            """, nativeQuery = true)
    List<Listed> findListed(@Param("workId") long workId, @Param("settled") Instant settled);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM Note n WHERE n.id IN :ids AND (n.mergeRequest.id = :workId OR n.issue.id = :workId)")
    int deleteListed(@Param("workId") long workId, @Param("ids") Collection<Long> ids);

    @WorkspaceAgnostic("Reads the stored rows of an indexed item; its project is authorized before use")
    long countByIssue_Id(long issueId);

    /** The notes on the work itself, on no line of the changes. */
    @WorkspaceAgnostic("Reads the stored rows of an indexed item; its project is authorized before use")
    @Query("""
            SELECT n FROM Note n LEFT JOIN FETCH n.author
            WHERE (n.issue.id = :workId OR n.mergeRequest.id = :workId) AND n.newPath IS NULL AND n.oldPath IS NULL
            """)
    List<Note> findOnWork(@Param("workId") long workId);

    /**
     * The first note of a discussion on the changes. It stands for a review unless the author of the merge request wrote
     * it, or its author was erased: then nobody can say any more whose review it was.
     */
    String STARTING = """
            SELECT n FROM Note n JOIN FETCH n.author writer JOIN FETCH n.discussion d JOIN FETCH n.mergeRequest m
            LEFT JOIN FETCH m.author owner
            WHERE (n.newPath IS NOT NULL OR n.oldPath IS NOT NULL) AND (owner IS NULL OR owner.id <> writer.id)
                AND NOT EXISTS (SELECT 1 FROM Note earlier WHERE earlier.discussion = d AND (earlier.createdAt < n.createdAt
                    OR (earlier.createdAt = n.createdAt AND earlier.nativeId < n.nativeId)))
            """;

    @WorkspaceAgnostic("Reads the stored rows of an indexed item; its project is authorized before use")
    @Query(STARTING + " AND d.id IN :discussionIds")
    List<Note> findStarting(@Param("discussionIds") Collection<Long> discussionIds);

    @WorkspaceAgnostic("Reads the stored rows of an indexed item; its project is authorized before use")
    @Query(STARTING + " AND m.id = :mergeRequestId")
    List<Note> findStartingOn(@Param("mergeRequestId") long mergeRequestId);
}
