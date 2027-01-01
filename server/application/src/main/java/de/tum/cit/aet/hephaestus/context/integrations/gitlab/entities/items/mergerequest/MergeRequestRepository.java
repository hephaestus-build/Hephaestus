package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.StoredIssue;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.StoredItem;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRevision;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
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

/** The merge requests of one GitLab server. A caller proves its connection before it asks. */
@WorkspaceAgnostic(
        "Merge requests are shared by the workspaces of one GitLab server; a caller proves its connection first")
@Transactional(readOnly = true)
public interface MergeRequestRepository extends JpaRepository<MergeRequest, Long> {
    @Query("""
            SELECT m FROM MergeRequest m JOIN FETCH m.project
            JOIN Item i ON i.serverId=m.serverId AND i.nativeNumber=m.nativeId
            JOIN ItemConnection c ON c.id.workspaceId=i.workspaceId AND c.id.itemId=i.id
            WHERE i.workspaceId=:workspaceId AND c.id.connectionId=:connectionId AND i.id=:itemId
              AND i.sourceTool='GITLAB' AND i.kind=:kind AND i.removedAt IS NULL AND m.deletedAt IS NULL
            """)
    Optional<MergeRequest> selected(long workspaceId, long connectionId, long itemId, ItemKind kind);

    Optional<MergeRequest> findByServerIdAndNativeId(long serverId, long nativeId);

    /** The merge request that has the number now. A deleted one frees its number. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    Optional<MergeRequest> findByProject_IdAndIidAndDeletedAtIsNull(long projectId, int iid);

    @EntityGraph(attributePaths = "project")
    Optional<MergeRequest> findWithProjectById(long id);

    /** The issues or merge requests whose notes a reconciliation checks. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Query("SELECT m FROM MergeRequest m WHERE m.project.id = :projectId AND m.deletedAt IS NULL")
    List<MergeRequest> findLive(@Param("projectId") long projectId);

    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    boolean existsByProject_IdAndIid(long projectId, int iid);

    /** Every writer of a merge request, its notes and its reviews takes this lock first. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM MergeRequest m WHERE m.project.id = :projectId AND m.iid = :iid AND m.deletedAt IS NULL")
    Optional<MergeRequest> lock(@Param("projectId") long projectId, @Param("iid") int iid);

    /** As {@link #lock(long, int)}, of a row that the caller read before. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM MergeRequest m WHERE m.id = :id AND m.deletedAt IS NULL")
    Optional<MergeRequest> lockById(@Param("id") long id);

    /**
     * Records how much of the discussions a read stored. A partial read keeps the previous gap, unless it finds a more
     * severe one. A whole read writes only if the gap is the one that it saw before it began, so it does not clear what
     * a webhook recorded meanwhile.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE MergeRequest m SET m.discussionsReadWhole = :whole,
                m.discussionsUnstoredNotes = CASE WHEN :whole = TRUE THEN :unstored
                    WHEN m.discussionsUnstoredNotes = REFUSED THEN m.discussionsUnstoredNotes
                    ELSE COALESCE(:unstored, m.discussionsUnstoredNotes) END
            WHERE m.id = :id AND m.deletedAt IS NULL
                AND (:whole = FALSE OR m.discussionsUnstoredNotes IS NOT DISTINCT FROM :seen)
            """)
    int recordDiscussions(
            @Param("id") long id,
            @Param("whole") boolean whole,
            @Param("unstored") @Nullable UnstoredNotes unstored,
            @Param("seen") @Nullable UnstoredNotes seen);

    /** A webhook can report a gap. Only a whole read can clear it. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE MergeRequest m SET m.discussionsUnstoredNotes = :unstored
            WHERE m.id = :id AND (m.discussionsUnstoredNotes IS NULL OR m.discussionsUnstoredNotes <> REFUSED)
            """)
    int recordUnstoredNote(@Param("id") long id, @Param("unstored") UnstoredNotes unstored);

    /** Whether a merge request that a sync reached since {@code since} has discussions that are not read whole. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Query("""
            SELECT COUNT(m) > 0 FROM MergeRequest m
            WHERE m.project.id = :projectId AND m.deletedAt IS NULL AND m.lastSyncAt >= :since
                AND (m.discussionsReadWhole = FALSE OR m.discussionsReadWhole IS NULL)
            """)
    boolean existsUnfinishedDiscussionsSince(@Param("projectId") long projectId, @Param("since") Instant since);

    /** The deleted row of the merge request {@code nativeId}, which kept its number. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT m FROM MergeRequest m
            WHERE m.project.id = :projectId AND m.iid = :iid AND m.serverId = :serverId
                AND m.nativeId = :nativeId AND m.deletedAt IS NOT NULL
            """)
    Optional<MergeRequest> lockHidden(
            @Param("projectId") long projectId,
            @Param("iid") int iid,
            @Param("serverId") long serverId,
            @Param("nativeId") long nativeId);

    /** Two writers can both find an empty number. Only the insert that took it reports a creation. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            INSERT INTO gitlab.merge_request (server_id, native_id, project_id, iid)
            VALUES (:serverId, :nativeId, :projectId, :iid)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("serverId") long serverId,
            @Param("nativeId") long nativeId,
            @Param("projectId") long projectId,
            @Param("iid") int iid);

    /** What the deletion sweep compares with a complete list. A deleted row whose number has a new owner is left out. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.StoredItem(
                m.iid, m.nativeId, m.deletedAt, FALSE)
            FROM MergeRequest m WHERE m.project.id = :projectId AND (m.deletedAt IS NULL OR NOT EXISTS (
                SELECT 1 FROM MergeRequest owner
                WHERE owner.project.id = :projectId AND owner.iid = m.iid AND owner.deletedAt IS NULL))
            """)
    List<StoredItem> findStored(@Param("projectId") long projectId);

    /** The rows of {@link #findStored} with what GitLab is asked for a proof of the deletion. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.StoredIssue(
                m.id, m.nativeId, m.iid, author.nativeId, CAST(NULL AS String), m.lastSyncAt)
            FROM MergeRequest m LEFT JOIN m.author author
            WHERE m.project.id = :projectId AND (m.deletedAt IS NULL OR NOT EXISTS (
                SELECT 1 FROM MergeRequest owner
                WHERE owner.project.id = :projectId AND owner.iid = m.iid AND owner.deletedAt IS NULL))
            """)
    List<StoredIssue> findToProve(@Param("projectId") long projectId);

    /** The rows that a complete list does not name. The order keeps two sweeps from waiting for each other. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT m FROM MergeRequest m
            WHERE m.project.id = :projectId AND m.iid IN :iids AND m.deletedAt IS NULL ORDER BY m.id
            """)
    List<MergeRequest> lockLive(@Param("projectId") long projectId, @Param("iids") Collection<Integer> iids);

    /**
     * The hidden rows that a complete list names. A row that something hid after {@code before} is left out, and so is
     * a row whose number has a new owner.
     */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT m FROM MergeRequest m
            WHERE m.project.id = :projectId AND m.serverId = :serverId
                AND m.nativeId IN :nativeIds AND m.deletedAt <= :before
                AND NOT EXISTS (SELECT 1 FROM MergeRequest owner
                    WHERE owner.project.id = :projectId AND owner.iid = m.iid AND owner.deletedAt IS NULL)
            ORDER BY m.id
            """)
    List<MergeRequest> lockHiddenBefore(
            @Param("projectId") long projectId,
            @Param("serverId") long serverId,
            @Param("nativeIds") Collection<Long> nativeIds,
            @Param("before") Instant before);

    /** Hidden rows count too: what GitLab counted before they were deleted is not missing. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    long countByProject_Id(long projectId);

    /** Whether a merge request of the project has discussions that are not read whole. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Query("""
            SELECT COUNT(m) > 0 FROM MergeRequest m WHERE m.project.id = :projectId AND m.deletedAt IS NULL
                AND (m.discussionsReadWhole = FALSE OR m.discussionsReadWhole IS NULL)
            """)
    boolean existsUnfinishedDiscussions(@Param("projectId") long projectId);

    @Query("""
            SELECT m FROM MergeRequest m JOIN FETCH m.project LEFT JOIN FETCH m.author LEFT JOIN FETCH m.milestone
            LEFT JOIN FETCH m.mergeUser WHERE m.id = :id
            """)
    Optional<MergeRequest> findForEvidence(@Param("id") long id);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRevision(
                m.id, TRUE, m.project.id, CASE WHEN m.deletedAt IS NULL THEN FALSE ELSE TRUE END,
                m.baseSha, m.headSha, m.sourceBranch, m.title, m.description)
            FROM MergeRequest m WHERE m.id = :id
            """)
    Optional<StoredRevision> findRevision(@Param("id") long id);
}
