package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.Group;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The milestones of one GitLab server. A caller proves its connection before it asks. */
@WorkspaceAgnostic("Milestones are shared by the workspaces of one GitLab server; a caller proves its connection first")
@Transactional(readOnly = true)
public interface GitLabMilestoneRepository extends JpaRepository<GitLabMilestone, Long> {
    Optional<GitLabMilestone> findByServerIdAndNativeId(long serverId, long nativeId);

    /** The lock makes the compare with the stored version and the write after it one step. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM GitLabMilestone m WHERE m.serverId = :serverId AND m.nativeId = :nativeId")
    Optional<GitLabMilestone> lock(@Param("serverId") long serverId, @Param("nativeId") long nativeId);

    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    Optional<GitLabMilestone> findByProject_IdAndIid(long projectId, int iid);

    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    Optional<GitLabMilestone> findByGroup_IdAndIid(long groupId, int iid);

    /** The group that a milestone's address names, as far as it is stored. */
    @Query("SELECT g FROM Group g WHERE g.serverId = :serverId AND LOWER(g.fullPath) = LOWER(:path)")
    Optional<Group> findGroup(@Param("serverId") long serverId, @Param("path") String path);

    /** The project's copy of a group's milestone, from before GitLab had its own tables. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    Optional<GitLabMilestone> findFirstByProject_IdAndNativeIdIsNullAndIidIsNullAndWebUrlOrderById(
            long projectId, String webUrl);

    /** What an issue or a merge request says of its milestone. */
    record Named(
            int iid, String title, String state, @Nullable String webUrl) {}

    /** Stores a milestone that an issue or a merge request names. Another writer can store it at the same time. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            INSERT INTO gitlab.milestone
                (server_id, native_id, project_id, group_id, iid, title, state, web_url, last_sync_at)
            VALUES (:serverId, :nativeId, CAST(:projectId AS bigint), CAST(:groupId AS bigint), :#{#named.iid()},
                :#{#named.title()}, :#{#named.state()}, CAST(:#{#named.webUrl()} AS text), :now)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    void insertIfAbsent(
            @Param("serverId") long serverId,
            @Param("nativeId") long nativeId,
            @Param("projectId") @Nullable Long projectId,
            @Param("groupId") @Nullable Long groupId,
            @Param("named") Named named,
            @Param("now") Instant now);

    /** Gives the work of one milestone to another one. The caller then deletes the first. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            WITH issues AS (UPDATE gitlab.issue SET milestone_id = :to WHERE milestone_id = :from)
            UPDATE gitlab.merge_request SET milestone_id = :to WHERE milestone_id = :from
            """, nativeQuery = true)
    void moveWork(@Param("from") long from, @Param("to") long to);

    /**
     * The milestones that a complete list of the project did not name, although the project or a group above it owns
     * them, or work of the project has them.
     */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Query(value = """
            WITH RECURSIVE above AS (
                SELECT g.id, g.parent_group_id FROM gitlab.project p JOIN gitlab."group" g ON g.id = p.group_id
                WHERE p.id = :projectId
                UNION
                SELECT g.id, g.parent_group_id FROM gitlab."group" g JOIN above a ON g.id = a.parent_group_id)
            SELECT m.id FROM gitlab.milestone m
            WHERE (m.native_id IS NULL OR m.native_id <> ALL (CAST(:listed AS bigint[])))
                AND (m.project_id = :projectId
                    OR m.group_id IN (SELECT id FROM above)
                    OR m.id IN (SELECT milestone_id FROM gitlab.issue WHERE project_id = :projectId)
                    OR m.id IN (SELECT milestone_id FROM gitlab.merge_request WHERE project_id = :projectId))
            ORDER BY m.id
            """, nativeQuery = true)
    List<Long> findUnlisted(@Param("projectId") long projectId, @Param("listed") Long[] listedNativeIds);

    /** Takes the milestones off the work of the project. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            WITH issues AS (UPDATE gitlab.issue SET milestone_id = NULL
                            WHERE project_id = :projectId AND milestone_id = ANY (CAST(:ids AS bigint[])))
            UPDATE gitlab.merge_request SET milestone_id = NULL
            WHERE project_id = :projectId AND milestone_id = ANY (CAST(:ids AS bigint[]))
            """, nativeQuery = true)
    void takeOffWork(@Param("projectId") long projectId, @Param("ids") Long[] ids);

    /** Deletes those of the milestones that no work has any more. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            DELETE FROM gitlab.milestone m
            WHERE m.id = ANY (CAST(:ids AS bigint[]))
                AND NOT EXISTS (SELECT FROM gitlab.issue WHERE milestone_id = m.id)
                AND NOT EXISTS (SELECT FROM gitlab.merge_request WHERE milestone_id = m.id)
            """, nativeQuery = true)
    int deleteUnused(@Param("ids") Long[] ids);
}
