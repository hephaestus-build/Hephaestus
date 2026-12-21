package de.tum.cit.aet.hephaestus.practices;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeEditedIn;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import jakarta.persistence.LockModeType;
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

@WorkspaceAgnostic("Reads carry workspaceId; primary-key locks and writes run after tenant validation")
public interface PracticeRepository extends JpaRepository<Practice, Long> {
    @EntityGraph(attributePaths = {"group", "currentVersion"})
    List<Practice> findByWorkspaceId(Long workspaceId);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    Optional<Practice> findByIdAndWorkspaceId(Long id, Long workspaceId);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    List<Practice> findByWorkspaceIdAndIdIn(Long workspaceId, Collection<Long> ids);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    List<Practice> findByWorkspaceIdAndKind(Long workspaceId, ItemKind kind);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    Optional<Practice> findByWorkspaceIdAndSlug(Long workspaceId, String slug);

    record AssignmentLabel(long id, String slug, PracticeEditedIn editedIn) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.PracticeRepository$AssignmentLabel(p.id, p.slug, p.editedIn)
        FROM Practice p WHERE p.workspace.id = :workspaceId AND p.id IN :ids
        """)
    List<AssignmentLabel> assignmentLabels(long workspaceId, Collection<Long> ids);

    record SlugId(String slug, long id) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.PracticeRepository$SlugId(p.slug, p.id)
        FROM Practice p WHERE p.workspace.id = :workspaceId AND p.state = :state AND p.slug IN :slugs
        """)
    List<SlugId> idsBySlug(long workspaceId, Collection<String> slugs, PracticeState state);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    List<Practice> findByWorkspaceIdAndGroupIdOrderByPositionAsc(Long workspaceId, Long groupId);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    @Query("SELECT p FROM Practice p LEFT JOIN p.group g WHERE p.workspace.id = :workspaceId ORDER"
            + " BY g.position ASC NULLS LAST, p.position ASC, p.slug ASC")
    List<Practice> findAllForCatalog(Long workspaceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Practice p WHERE p.id = :id")
    Optional<Practice> findByIdForUpdate(Long id);

    @Query("SELECT COALESCE(MAX(p.position), -1) FROM Practice p WHERE p.workspace.id ="
            + " :workspaceId AND ((:groupId IS NULL AND p.group IS NULL) OR p.group.id ="
            + " :groupId)")
    int findMaxPosition(Long workspaceId, @Nullable Long groupId);

    boolean existsByWorkspaceIdAndSlug(Long workspaceId, String slug);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    List<Practice> findByWorkspaceIdAndStateOrderBySlugAsc(Long workspaceId, PracticeState state);

    /** The practices of a workspace that one source edits. Spring Data would read {@code EditedIn} as an IN clause. */
    @Query("SELECT p FROM Practice p WHERE p.workspace.id = :workspaceId AND p.editedIn = :editedIn")
    List<Practice> findEditedIn(@Param("workspaceId") Long workspaceId, @Param("editedIn") PracticeEditedIn editedIn);

    /** Deletes the workspace's practices, drafts too. Native, so the draft filter does not hide any. */
    @Modifying
    @Query(value = "DELETE FROM practice WHERE workspace_id = :workspaceId", nativeQuery = true)
    void deleteAllByWorkspaceId(long workspaceId);

    /** Deletes the trials of a practice, so that a draft practice can go: trials are all that refer to a draft. */
    @Modifying
    @Query(
            value = "DELETE FROM review WHERE workspace_id = :workspaceId AND origin = 'TRIAL' AND id IN ("
                    + "SELECT review_id FROM review_practice WHERE workspace_id = :workspaceId"
                    + " AND practice_id = :practiceId)",
            nativeQuery = true)
    void deleteTrialsOf(long workspaceId, long practiceId);
}
