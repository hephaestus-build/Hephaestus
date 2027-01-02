package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.StoredIssue;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.StoredItem;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRevision;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.UnstoredNotes;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The issues of one GitLab server. A caller proves its connection before it asks. */
@WorkspaceAgnostic("Issues are shared by the workspaces of one GitLab server; a caller proves its connection first")
@Transactional(readOnly = true)
public interface GitLabIssueRepository extends JpaRepository<GitLabIssue, Long> {
    Optional<GitLabIssue> findByServerIdAndNativeId(long serverId, long nativeId);

    /** The issue that has the number now. A deleted one frees its number. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    Optional<GitLabIssue> findByProject_IdAndIidAndDeletedAtIsNull(long projectId, int iid);

    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @EntityGraph(attributePaths = {"author", "labels"})
    List<GitLabIssue> findByProject_IdAndIidInAndDeletedAtIsNull(long projectId, Collection<Integer> iids);

    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    boolean existsByProject_IdAndDeletedAtIsNull(long projectId);

    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    List<GitLabIssue> findByIdInAndDeletedAtIsNull(Collection<Long> ids);

    @EntityGraph(attributePaths = "project")
    Optional<GitLabIssue> findWithProjectById(long id);

    /** The issues or merge requests whose notes a reconciliation checks. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Query("SELECT i FROM GitLabIssue i WHERE i.project.id = :projectId AND i.deletedAt IS NULL")
    List<GitLabIssue> findLive(@Param("projectId") long projectId);

    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    boolean existsByProject_IdAndIid(long projectId, int iid);

    /** Every writer of an issue and its notes takes this lock first. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM GitLabIssue i WHERE i.project.id = :projectId AND i.iid = :iid AND i.deletedAt IS NULL")
    Optional<GitLabIssue> lock(@Param("projectId") long projectId, @Param("iid") int iid);

    /** As {@link #lock(long, int)}, of a row that the caller read before. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM GitLabIssue i WHERE i.id = :id AND i.deletedAt IS NULL")
    Optional<GitLabIssue> lockById(@Param("id") long id);

    /**
     * Records GitLab's count after the last page of notes, with the notes that have no row. The count and the gap must
     * be the ones that the read saw before it began, so it does not overwrite what a webhook recorded meanwhile.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE GitLabIssue i SET i.userNotesCount = :count, i.discussionsUnstoredNotes = :unstored,
                i.discussionsReadWhole = TRUE
            WHERE i.id = :id AND i.deletedAt IS NULL AND i.userNotesCount IS NOT DISTINCT FROM :previous
                AND i.discussionsUnstoredNotes IS NOT DISTINCT FROM :seen
            """)
    int recordDiscussions(
            @Param("id") long id,
            @Param("previous") @Nullable Integer previous,
            @Param("count") int count,
            @Param("unstored") UnstoredNotes unstored,
            @Param("seen") @Nullable UnstoredNotes seen);

    /** A webhook can report a gap. Only a whole read can clear it. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE GitLabIssue i SET i.discussionsUnstoredNotes = :unstored
            WHERE i.id = :id AND (i.discussionsUnstoredNotes IS NULL OR i.discussionsUnstoredNotes <> REFUSED)
            """)
    int recordUnstoredNote(@Param("id") long id, @Param("unstored") UnstoredNotes unstored);

    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT i FROM GitLabIssue i
            WHERE i.project.id = :projectId AND i.iid = :iid AND i.serverId = :serverId
                AND i.nativeId = :nativeId AND i.deletedAt IS NOT NULL
            """)
    Optional<GitLabIssue> lockHidden(
            @Param("projectId") long projectId,
            @Param("iid") int iid,
            @Param("serverId") long serverId,
            @Param("nativeId") long nativeId);

    /** Two reads can both find an empty number. Only the insert that took it reports a creation. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            INSERT INTO gitlab.issue (server_id, native_id, project_id, iid)
            VALUES (:serverId, :nativeId, :projectId, :iid)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("serverId") long serverId,
            @Param("nativeId") long nativeId,
            @Param("projectId") long projectId,
            @Param("iid") int iid);

    /** The issues that GitLab names by their ids. The caller keeps only those that it may show. */
    List<GitLabIssue> findByServerIdAndNativeIdIn(long serverId, Collection<Long> nativeIds);

    /** What the deletion sweep compares with a complete list. A deleted row whose number has a new owner is left out. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.StoredItem(
                i.iid, i.nativeId, i.deletedAt, i.confidential)
            FROM GitLabIssue i WHERE i.project.id = :projectId AND (i.deletedAt IS NULL OR NOT EXISTS (
                SELECT 1 FROM GitLabIssue owner
                WHERE owner.project.id = :projectId AND owner.iid = i.iid AND owner.deletedAt IS NULL))
            """)
    List<StoredItem> findStored(@Param("projectId") long projectId);

    /** The rows of {@link #findStored} with what GitLab is asked for a proof of the deletion. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.StoredIssue(
                i.id, i.nativeId, i.iid, author.nativeId, i.type, i.lastSyncAt)
            FROM GitLabIssue i LEFT JOIN i.author author
            WHERE i.project.id = :projectId AND (i.deletedAt IS NULL OR NOT EXISTS (
                SELECT 1 FROM GitLabIssue owner
                WHERE owner.project.id = :projectId AND owner.iid = i.iid AND owner.deletedAt IS NULL))
            """)
    List<StoredIssue> findToProve(@Param("projectId") long projectId);

    /** The rows that a complete list does not name. The order keeps two sweeps from waiting for each other. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT i FROM GitLabIssue i
            WHERE i.project.id = :projectId AND i.iid IN :iids AND i.deletedAt IS NULL ORDER BY i.id
            """)
    List<GitLabIssue> lockLive(@Param("projectId") long projectId, @Param("iids") Collection<Integer> iids);

    /**
     * The hidden rows that a complete list names. A row that something hid after {@code before} is left out, and so is
     * a row whose number has a new owner.
     */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT i FROM GitLabIssue i
            WHERE i.project.id = :projectId AND i.serverId = :serverId
                AND i.nativeId IN :nativeIds AND i.deletedAt <= :before AND i.confidential = FALSE
                AND NOT EXISTS (SELECT 1 FROM GitLabIssue owner
                    WHERE owner.project.id = :projectId AND owner.iid = i.iid AND owner.deletedAt IS NULL)
            ORDER BY i.id
            """)
    List<GitLabIssue> lockHiddenBefore(
            @Param("projectId") long projectId,
            @Param("serverId") long serverId,
            @Param("nativeIds") Collection<Long> nativeIds,
            @Param("before") Instant before);

    /** Whether GitLab's count of the notes of an issue is not known. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    boolean existsByProject_IdAndDeletedAtIsNullAndUserNotesCountIsNull(long projectId);

    @Query("""
            SELECT i FROM GitLabIssue i JOIN FETCH i.project LEFT JOIN FETCH i.author LEFT JOIN FETCH i.milestone
            WHERE i.id = :id AND i.confidential = FALSE
            """)
    Optional<GitLabIssue> findForEvidence(@Param("id") long id);

    /** A confidential issue counts as deleted. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRevision(
                i.id, FALSE, i.project.id, CASE WHEN i.deletedAt IS NULL AND i.confidential = FALSE THEN FALSE ELSE TRUE END,
                CAST(NULL AS String), CAST(NULL AS String), CAST(NULL AS String), i.title, i.description)
            FROM GitLabIssue i WHERE i.id = :id
            """)
    Optional<StoredRevision> findRevision(@Param("id") long id);

    @Query(value = """
            SELECT i.* FROM item_relation r JOIN item s ON s.workspace_id=r.workspace_id AND s.id=r.from_item_id
            JOIN item t ON t.workspace_id=r.workspace_id AND t.id=r.to_item_id AND t.kind='gitlab.work_item'
            JOIN item_connection c ON c.workspace_id=t.workspace_id AND c.item_id=t.id AND c.connection_id=r.connection_id
            JOIN gitlab.issue i ON i.server_id=t.server_id AND i.native_id=t.native_number
            WHERE r.workspace_id=:workspaceId AND r.connection_id=coalesce(:connectionId,public.acting_connection(s.workspace_id,s.id))
                AND r.from_item_id=:itemId AND r.type='closes' AND i.deleted_at IS NULL AND NOT i.confidential
            ORDER BY i.project_id,i.iid
            """, nativeQuery = true)
    List<GitLabIssue> findClosedBy(long workspaceId, @Nullable Long connectionId, long itemId);

    @WorkspaceAgnostic("The reader holds the merge request that names these issues, and checks each answer")
    @Query("""
            SELECT i FROM GitLabIssue i JOIN FETCH i.project LEFT JOIN FETCH i.author
            WHERE i.project.id = :projectId AND i.iid IN :iids AND i.confidential = FALSE
            """)
    List<GitLabIssue> findNumbered(@Param("projectId") long projectId, @Param("iids") Collection<Integer> iids);

    interface Children {
        long getTotal();

        long getClosed();
    }

    /** Count only children imported on the same connection in the authorized repository. */
    @Query(value = """
            SELECT count(*) AS total, count(*) FILTER (WHERE child.state='closed') AS closed
            FROM gitlab.issue p
            JOIN item parent ON parent.server_id=p.server_id AND parent.native_number=p.native_id
                AND parent.kind='gitlab.work_item' AND parent.removed_at IS NULL
            JOIN item_relation r ON r.workspace_id=parent.workspace_id AND r.to_item_id=parent.id
                AND r.type='parent'
            JOIN item_actor actor ON actor.workspace_id=parent.workspace_id AND actor.item_id=parent.id
                AND actor.connection_id=r.connection_id AND actor.acting
            JOIN item s ON s.workspace_id=r.workspace_id AND s.id=r.from_item_id AND s.kind=parent.kind
                AND s.server_id=parent.server_id AND s.removed_at IS NULL
            JOIN gitlab.issue child ON child.server_id=s.server_id AND child.native_id=s.native_number
                AND child.project_id=p.project_id AND child.deleted_at IS NULL AND NOT child.confidential
            WHERE parent.workspace_id=:workspaceId AND p.id=:parentId
            """, nativeQuery = true)
    Children countChildren(long parentId, long workspaceId);
}
