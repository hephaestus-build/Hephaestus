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
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Each query here names the state, so a draft never reaches selection, a member or a review (ADR 0118 decision 7). Where
 * a query chooses the state itself, it leaves out {@code DRAFT} and does not ask for {@code ACTIVE}, so a new state
 * cannot hide a practice in use. A query that includes drafts has {@code WithDrafts} in its name. A Hibernate filter
 * must not hide them: while one is enabled in a session, Hibernate keeps no query plan and translates each JPQL query
 * again on every call.
 */
@WorkspaceAgnostic("Reads carry workspaceId; primary-key locks and writes run after tenant validation")
public interface PracticeRepository extends JpaRepository<Practice, Long> {
    @EntityGraph(attributePaths = {"group", "currentVersion"})
    @Query("""
        SELECT p FROM Practice p WHERE p.workspace.id = :workspaceId
        AND p.state <> de.tum.cit.aet.hephaestus.practices.model.PracticeState.DRAFT
        """)
    List<Practice> findByWorkspaceId(Long workspaceId);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    List<Practice> findWithDraftsByWorkspaceId(Long workspaceId);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    @Query("""
        SELECT p FROM Practice p WHERE p.workspace.id = :workspaceId AND p.id = :id
        AND p.state <> de.tum.cit.aet.hephaestus.practices.model.PracticeState.DRAFT
        """)
    Optional<Practice> findByIdAndWorkspaceId(Long id, Long workspaceId);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    Optional<Practice> findWithDraftsByIdAndWorkspaceId(Long id, Long workspaceId);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    @Query("""
        SELECT p FROM Practice p WHERE p.workspace.id = :workspaceId AND p.id IN :ids
        AND p.state <> de.tum.cit.aet.hephaestus.practices.model.PracticeState.DRAFT
        """)
    List<Practice> findByWorkspaceIdAndIdIn(Long workspaceId, Collection<Long> ids);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    List<Practice> findWithDraftsByWorkspaceIdAndIdIn(Long workspaceId, Collection<Long> ids);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    @Query("""
        SELECT p FROM Practice p WHERE p.workspace.id = :workspaceId AND p.kind = :kind
        AND p.state <> de.tum.cit.aet.hephaestus.practices.model.PracticeState.DRAFT
        """)
    List<Practice> findByWorkspaceIdAndKind(Long workspaceId, ItemKind kind);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    @Query("""
        SELECT p FROM Practice p WHERE p.workspace.id = :workspaceId AND p.slug = :slug
        AND p.state <> de.tum.cit.aet.hephaestus.practices.model.PracticeState.DRAFT
        """)
    Optional<Practice> findByWorkspaceIdAndSlug(Long workspaceId, String slug);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    Optional<Practice> findWithDraftsByWorkspaceIdAndSlug(Long workspaceId, String slug);

    record AssignmentLabel(long id, String slug, PracticeEditedIn editedIn) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.PracticeRepository$AssignmentLabel(p.id, p.slug, p.editedIn)
        FROM Practice p WHERE p.workspace.id = :workspaceId AND p.id IN :ids
        """)
    List<AssignmentLabel> assignmentLabelsWithDrafts(long workspaceId, Collection<Long> ids);

    record SlugId(String slug, long id) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.PracticeRepository$SlugId(p.slug, p.id)
        FROM Practice p WHERE p.workspace.id = :workspaceId AND p.state = :state AND p.slug IN :slugs
        """)
    List<SlugId> idsBySlug(long workspaceId, Collection<String> slugs, PracticeState state);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    @Query("""
        SELECT p FROM Practice p WHERE p.workspace.id = :workspaceId AND p.group.id = :groupId
        AND p.state <> de.tum.cit.aet.hephaestus.practices.model.PracticeState.DRAFT
        ORDER BY p.position ASC
        """)
    List<Practice> findByWorkspaceIdAndGroupIdOrderByPositionAsc(Long workspaceId, Long groupId);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    @Query("""
        SELECT p FROM Practice p LEFT JOIN p.group g WHERE p.workspace.id = :workspaceId
        AND p.state <> de.tum.cit.aet.hephaestus.practices.model.PracticeState.DRAFT
        ORDER BY g.position ASC NULLS LAST, p.position ASC, p.slug ASC
        """)
    List<Practice> findAllForCatalog(Long workspaceId);

    /** A draft too: its next version is added under this lock. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Practice p WHERE p.id = :id")
    Optional<Practice> findWithDraftsByIdForUpdate(Long id);

    @Query("""
        SELECT COALESCE(MAX(p.position), -1) FROM Practice p WHERE p.workspace.id = :workspaceId
        AND p.state <> de.tum.cit.aet.hephaestus.practices.model.PracticeState.DRAFT
        AND ((:groupId IS NULL AND p.group IS NULL) OR p.group.id = :groupId)
        """)
    int findMaxPosition(Long workspaceId, @Nullable Long groupId);

    @Query("""
        SELECT COALESCE(MAX(p.position), -1) FROM Practice p WHERE p.workspace.id = :workspaceId
        AND ((:groupId IS NULL AND p.group IS NULL) OR p.group.id = :groupId)
        """)
    int findMaxPositionWithDrafts(Long workspaceId, @Nullable Long groupId);

    @Query("""
        SELECT CASE WHEN COUNT(p) > 0 THEN true ELSE false END
        FROM Practice p WHERE p.workspace.id = :workspaceId AND p.slug = :slug
        AND p.state <> de.tum.cit.aet.hephaestus.practices.model.PracticeState.DRAFT
        """)
    boolean existsByWorkspaceIdAndSlug(Long workspaceId, String slug);

    boolean existsWithDraftsByWorkspaceIdAndSlug(Long workspaceId, String slug);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    List<Practice> findByWorkspaceIdAndStateOrderBySlugAsc(Long workspaceId, PracticeState state);

    /** The practices of a workspace that one source edits. Spring Data would read {@code EditedIn} as an IN clause. */
    @Query("""
        SELECT p FROM Practice p WHERE p.workspace.id = :workspaceId AND p.editedIn = :editedIn
        AND p.state <> de.tum.cit.aet.hephaestus.practices.model.PracticeState.DRAFT
        """)
    List<Practice> findEditedIn(@Param("workspaceId") Long workspaceId, @Param("editedIn") PracticeEditedIn editedIn);
}
