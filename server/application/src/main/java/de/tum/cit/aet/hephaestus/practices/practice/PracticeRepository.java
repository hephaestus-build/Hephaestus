package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersion;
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
import tools.jackson.databind.JsonNode;

/**
 * Each query here names the state, or has {@code WithDrafts} in its name and includes drafts, so a draft never reaches
 * selection, a member or a review unseen (ADR 0118 decision 7). A query that names the state leaves out {@code DRAFT}
 * and does not ask for {@code ACTIVE}, so a new state cannot hide a practice in use. A Hibernate filter
 * must not hide them: while one is enabled in a session, Hibernate keeps no query plan and translates each JPQL query
 * again on every call.
 */
@WorkspaceAgnostic("Reads carry workspaceId; primary-key locks and writes run after tenant validation;"
        + " the instance catalog reads workspace IDs to count where an offer is in use")
public interface PracticeRepository extends JpaRepository<Practice, Long> {
    @EntityGraph(attributePaths = {"group", "currentVersion"})
    @Query("""
        SELECT p FROM Practice p WHERE p.workspaceId = :workspaceId
        AND p.state <> de.tum.cit.aet.hephaestus.practices.practice.PracticeState.DRAFT
        """)
    List<Practice> findByWorkspaceId(Long workspaceId);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    @Query("""
        SELECT p FROM Practice p WHERE p.workspaceId = :workspaceId AND p.id = :id
        AND p.state <> de.tum.cit.aet.hephaestus.practices.practice.PracticeState.DRAFT
        """)
    Optional<Practice> findByIdAndWorkspaceId(Long id, Long workspaceId);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    Optional<Practice> findWithDraftsByIdAndWorkspaceId(Long id, Long workspaceId);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    @Query("""
        SELECT p FROM Practice p WHERE p.workspaceId = :workspaceId AND p.id IN :ids
        AND p.state <> de.tum.cit.aet.hephaestus.practices.practice.PracticeState.DRAFT
        """)
    List<Practice> findByWorkspaceIdAndIdIn(Long workspaceId, Collection<Long> ids);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    @Query("""
        SELECT p FROM Practice p WHERE p.workspaceId = :workspaceId
        AND p.state <> de.tum.cit.aet.hephaestus.practices.practice.PracticeState.DRAFT
        ORDER BY p.slug
        """)
    List<Practice> findInUseBySlug(long workspaceId);

    @EntityGraph(attributePaths = {"currentVersion"})
    List<Practice> findWithDraftsByWorkspaceIdOrderBySlugAsc(Long workspaceId);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    List<Practice> findWithDraftsByWorkspaceIdAndIdInOrderBySlugAsc(Long workspaceId, Collection<Long> ids);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    @Query("""
        SELECT p FROM Practice p WHERE p.workspaceId = :workspaceId AND p.kind = :kind
        AND p.state <> de.tum.cit.aet.hephaestus.practices.practice.PracticeState.DRAFT
        """)
    List<Practice> findByWorkspaceIdAndKind(Long workspaceId, ItemKind kind);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    @Query("""
        SELECT p FROM Practice p WHERE p.workspaceId = :workspaceId AND p.slug = :slug
        AND p.state <> de.tum.cit.aet.hephaestus.practices.practice.PracticeState.DRAFT
        """)
    Optional<Practice> findByWorkspaceIdAndSlug(Long workspaceId, String slug);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    Optional<Practice> findWithDraftsByWorkspaceIdAndSlug(Long workspaceId, String slug);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository$ContentRow(
            p.id, v.id, v.number, p.slug, p.kind, v.definition, v.reviewDigest, v.meaningKey)
        FROM PracticeVersion v JOIN v.practice p
        WHERE v.workspaceId = :workspaceId AND p.workspaceId = :workspaceId AND v.id IN :ids
        """)
    List<ContentRow> findContentsWithDrafts(long workspaceId, Collection<Long> ids);

    record ContentRow(
            long practiceId,
            long versionId,
            int number,
            String slug,
            ItemKind itemKind,
            JsonNode definition,
            String reviewDigest,
            long meaningKey) {}

    // PostgreSQL gives an updated version a new xmin, also when a dismissed proposal returns to the list.
    @Query(value = """
        SELECT v.practice_id AS "practiceId", string_agg(concat(v.id, ':', v.xmin), ',' ORDER BY v.id) AS versions
        FROM practice_version v
        WHERE v.workspace_id = :workspaceId AND v.practice_id IN (:ids)
        GROUP BY v.practice_id
        """, nativeQuery = true)
    List<History> historiesWithDrafts(long workspaceId, Collection<Long> ids);

    interface History {
        long getPracticeId();

        String getVersions();
    }

    record Member(long groupId, long id) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository$Member(
            p.group.id, p.id)
        FROM Practice p WHERE p.workspaceId = :workspaceId AND p.group.id IN :ids ORDER BY p.id
        """)
    List<Member> membersWithDrafts(long workspaceId, Collection<Long> ids);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository$WithCurrentMeaning(v, p, cv.meaningKey)
        FROM PracticeVersion v JOIN v.practice p
        LEFT JOIN p.currentVersion cv ON cv.workspaceId = :workspaceId AND cv.practice.id = p.id
        WHERE v.workspaceId = :workspaceId AND p.workspaceId = :workspaceId AND v.id IN :ids
        ORDER BY p.slug, v.name, v.id
        """)
    List<WithCurrentMeaning> versionsWithDraftsAndCurrentMeaning(long workspaceId, Collection<Long> ids);

    record WithCurrentMeaning(
            PracticeVersion version,
            Practice practice,
            @Nullable Long currentMeaningKey) {}

    record AssignmentLabel(long id, String slug) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository$AssignmentLabel(p.id, p.slug)
        FROM Practice p WHERE p.workspaceId = :workspaceId AND p.id IN :ids
        """)
    List<AssignmentLabel> assignmentLabelsWithDrafts(long workspaceId, Collection<Long> ids);

    record SlugId(String slug, long id) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository$SlugId(p.slug, p.id)
        FROM Practice p WHERE p.workspaceId = :workspaceId AND p.slug IN :slugs
          AND p.state <> de.tum.cit.aet.hephaestus.practices.practice.PracticeState.DRAFT
        """)
    List<SlugId> idsBySlug(long workspaceId, Collection<String> slugs);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    @Query("""
        SELECT p FROM Practice p WHERE p.workspaceId = :workspaceId AND p.group.id = :groupId
        AND p.state <> de.tum.cit.aet.hephaestus.practices.practice.PracticeState.DRAFT
        ORDER BY p.position ASC
        """)
    List<Practice> findByWorkspaceIdAndGroupIdOrderByPositionAsc(Long workspaceId, Long groupId);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    @Query("""
        SELECT p FROM Practice p LEFT JOIN p.group g WHERE p.workspaceId = :workspaceId
        AND p.state <> de.tum.cit.aet.hephaestus.practices.practice.PracticeState.DRAFT
        ORDER BY g.position ASC NULLS LAST, p.position ASC, p.slug ASC
        """)
    List<Practice> findAllForCatalog(Long workspaceId);

    @EntityGraph(attributePaths = {"group", "currentVersion"})
    @Query("""
        SELECT p FROM Practice p LEFT JOIN p.group g WHERE p.workspaceId = :workspaceId
        ORDER BY g.position ASC NULLS LAST, p.position ASC, p.slug ASC
        """)
    List<Practice> findAllForCatalogWithDrafts(Long workspaceId);

    /** A draft too: its next version is added under this lock. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Practice p WHERE p.id = :id")
    Optional<Practice> findWithDraftsByIdForUpdate(Long id);

    @Query("""
        SELECT COALESCE(MAX(p.position), -1) FROM Practice p WHERE p.workspaceId = :workspaceId
        AND p.state <> de.tum.cit.aet.hephaestus.practices.practice.PracticeState.DRAFT
        AND ((:groupId IS NULL AND p.group IS NULL) OR p.group.id = :groupId)
        """)
    int findMaxPosition(Long workspaceId, @Nullable Long groupId);

    @Query("""
        SELECT COALESCE(MAX(p.position), -1) FROM Practice p WHERE p.workspaceId = :workspaceId
        AND ((:groupId IS NULL AND p.group IS NULL) OR p.group.id = :groupId)
        """)
    int findMaxPositionWithDrafts(Long workspaceId, @Nullable Long groupId);

    @Query("""
        SELECT CASE WHEN COUNT(p) > 0 THEN true ELSE false END
        FROM Practice p WHERE p.workspaceId = :workspaceId AND p.slug = :slug
        AND p.state <> de.tum.cit.aet.hephaestus.practices.practice.PracticeState.DRAFT
        """)
    boolean existsByWorkspaceIdAndSlug(Long workspaceId, String slug);

    boolean existsWithDraftsByWorkspaceIdAndSlug(Long workspaceId, String slug);

    /** Workspace IDs for the instance catalog's count of active team workspaces. */
    @Query("""
        SELECT DISTINCT p.workspaceId FROM Practice p
        WHERE p.catalogSlug = :catalogSlug
          AND p.state <> de.tum.cit.aet.hephaestus.practices.practice.PracticeState.DRAFT
        """)
    List<Long> findWorkspaceIdsByCatalogSlug(String catalogSlug);
}
