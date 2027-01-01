package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The labels of one GitLab server. A caller proves its connection before it asks. */
@WorkspaceAgnostic("Labels are shared by the workspaces of one GitLab server; a caller proves its connection first")
@Transactional(readOnly = true)
public interface GitLabLabelRepository extends JpaRepository<GitLabLabel, Long> {
    Optional<GitLabLabel> findByServerIdAndNativeId(long serverId, long nativeId);

    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    Optional<GitLabLabel> findByProject_IdAndName(long projectId, String name);

    /** Stores a label that an issue or a merge request names. Another writer can store it at the same time. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            INSERT INTO gitlab.label (server_id, native_id, project_id, name, color)
            VALUES (:serverId, CAST(:nativeId AS bigint), :projectId, :name, :color)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    void insertIfAbsent(
            @Param("serverId") long serverId,
            @Param("nativeId") @Nullable Long nativeId,
            @Param("projectId") long projectId,
            @Param("name") String name,
            @Param("color") @Nullable String color);

    /** Gives the work of one label to another one. The caller then deletes the first. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            WITH issues AS (
                INSERT INTO gitlab.issue_label (issue_id, label_id)
                SELECT l.issue_id, :to FROM gitlab.issue_label l WHERE l.label_id = :from ON CONFLICT DO NOTHING)
            INSERT INTO gitlab.merge_request_label (merge_request_id, label_id)
            SELECT l.merge_request_id, :to FROM gitlab.merge_request_label l WHERE l.label_id = :from
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    void copyWork(@Param("from") long from, @Param("to") long to);

    /** The labels that the project owns or its work has, and that a complete list of the project did not name. */
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Query(value = """
            SELECT l.id FROM gitlab.label l
            WHERE (l.native_id IS NULL OR l.native_id <> ALL (CAST(:listed AS bigint[])))
                AND (l.project_id = :projectId
                    OR l.id IN (SELECT w.label_id FROM gitlab.issue_label w JOIN gitlab.issue i ON i.id = w.issue_id
                                WHERE i.project_id = :projectId)
                    OR l.id IN (SELECT w.label_id FROM gitlab.merge_request_label w
                                JOIN gitlab.merge_request m ON m.id = w.merge_request_id
                                WHERE m.project_id = :projectId))
            ORDER BY l.id
            """, nativeQuery = true)
    List<Long> findUnlisted(@Param("projectId") long projectId, @Param("listed") Long[] listedNativeIds);

    /** Takes the labels off the work of the project. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            WITH issues AS (
                DELETE FROM gitlab.issue_label w USING gitlab.issue i
                WHERE i.id = w.issue_id AND i.project_id = :projectId AND w.label_id = ANY (CAST(:ids AS bigint[])))
            DELETE FROM gitlab.merge_request_label w USING gitlab.merge_request m
            WHERE m.id = w.merge_request_id AND m.project_id = :projectId AND w.label_id = ANY (CAST(:ids AS bigint[]))
            """, nativeQuery = true)
    void takeOffWork(@Param("projectId") long projectId, @Param("ids") Long[] ids);

    /** Deletes those of the labels that the project owns, and those of a group that no work has any more. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            DELETE FROM gitlab.label l
            WHERE l.id = ANY (CAST(:ids AS bigint[]))
                AND (l.project_id = :projectId OR (l.project_id IS NULL
                    AND NOT EXISTS (SELECT FROM gitlab.issue_label w WHERE w.label_id = l.id)
                    AND NOT EXISTS (SELECT FROM gitlab.merge_request_label w WHERE w.label_id = l.id)))
            """, nativeQuery = true)
    int deleteUnused(@Param("projectId") long projectId, @Param("ids") Long[] ids);
}
