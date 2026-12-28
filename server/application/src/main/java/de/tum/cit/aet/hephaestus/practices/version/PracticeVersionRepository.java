package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import tools.jackson.databind.JsonNode;

@WorkspaceAgnostic("Versions are read through a tenant-validated owning practice")
public interface PracticeVersionRepository extends JpaRepository<PracticeVersion, Long> {
    Optional<PracticeVersion> findFirstByPracticeIdOrderByNumberDesc(Long practiceId);

    Optional<PracticeVersion> findByIdAndWorkspaceId(Long id, Long workspaceId);

    /**
     * The named versions with their practices, draft practices too: a review keeps the versions that it was given. By the
     * slug of the practice, then by title.
     */
    @Query("""
        SELECT v FROM PracticeVersion v JOIN FETCH v.practice p
        WHERE v.workspaceId = :workspaceId AND p.workspace.id = :workspaceId AND v.id IN :ids
        ORDER BY p.slug, v.name, v.id
        """)
    List<PracticeVersion> findWithPracticesAndDrafts(long workspaceId, Collection<Long> ids);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository$ContentRow(
            p.id, v.id, v.number, p.slug, p.kind, v.definition, v.reviewDigest, v.meaningKey)
        FROM PracticeVersion v JOIN v.practice p
        WHERE v.workspaceId = :workspaceId AND p.workspace.id = :workspaceId AND v.id IN :ids
        """)
    List<ContentRow> findContents(long workspaceId, Collection<Long> ids);

    record ContentRow(
            long practiceId,
            long versionId,
            int number,
            String slug,
            ItemKind itemKind,
            JsonNode definition,
            String reviewDigest,
            long meaningKey) {}

    /** The version of each practice that was in use at that time; a practice that was not in use yet is absent. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository$MeaningAt(v.id, used.practiceId, v.meaningKey)
        FROM PracticeVersionUse used JOIN PracticeVersion v ON v.workspaceId = used.workspaceId AND v.id = used.practiceVersionId
        WHERE used.workspaceId = :workspaceId AND used.practiceId IN :practiceIds AND used.usedAt <= :at
        AND NOT EXISTS (SELECT newer.id FROM PracticeVersionUse newer
            WHERE newer.workspaceId = :workspaceId AND newer.practiceId = used.practiceId
            AND newer.usedAt <= :at AND newer.id > used.id)
        """)
    List<MeaningAt> findAt(long workspaceId, Collection<Long> practiceIds, Instant at);

    record MeaningAt(long id, long practiceId, long meaningKey) {}

    /** The item kind that each version's scan section declares; null when it declares no scan. */
    @Query(value = """
        SELECT v.id AS id, v.definition -> 'scan' ->> 'itemKind' AS "itemKind" FROM practice_version v
        WHERE v.workspace_id = :workspaceId AND v.id IN (:ids)
        """, nativeQuery = true)
    List<ScanKind> scanKinds(long workspaceId, Collection<Long> ids);

    interface ScanKind {
        long getId();

        @Nullable
        String getItemKind();
    }

    List<PracticeVersion> findByWorkspaceIdAndPracticeIdAndProposedFalseOrderByNumberAsc(
            Long workspaceId, Long practiceId);

    List<PracticeVersion> findByWorkspaceIdAndPracticeIdAndProposedTrueOrderByNumberAsc(
            Long workspaceId, Long practiceId);

    /**
     * The versions that a page shows: each one that was saved as the current version, came into use later, or is published
     * and waits for its first use. Call it through {@link PracticePublications#history}.
     */
    @Query("""
        SELECT v FROM PracticeVersion v
        WHERE v.workspaceId = :workspaceId AND v.practice.id = :practiceId AND (v.proposed = false OR EXISTS (
            SELECT used.id FROM PracticeVersionUse used
            WHERE used.workspaceId = :workspaceId AND used.practiceVersionId = v.id) OR EXISTS (
            SELECT published.practiceVersionId FROM PracticePublication published
            WHERE published.workspaceId = :workspaceId AND published.practiceVersionId = v.id))
        ORDER BY v.number
        """)
    List<PracticeVersion> findHistory(long workspaceId, long practiceId);

    /** The ID of the version of each use of the practice, in the order of the uses. */
    @Query("""
        SELECT used.practiceVersionId FROM PracticeVersionUse used
        WHERE used.workspaceId = :workspaceId AND used.practiceId = :practiceId ORDER BY used.id
        """)
    List<Long> findUses(long workspaceId, long practiceId);

    /**
     * The comparability class of each version of the practice with this check that is the current one or was in use: the
     * current one first, then the one that was in use last.
     */
    @Query("""
        SELECT v.comparabilityClass FROM PracticeVersion v LEFT JOIN PracticeVersionUse used
            ON used.workspaceId = v.workspaceId AND used.practiceVersionId = v.id
        WHERE v.workspaceId = :workspaceId AND v.practice.id = :practiceId AND v.reviewDigest = :reviewDigest
          AND v.workflowVersionId = :workflowVersionId AND v.workflowPracticeKey = :workflowPracticeKey
          AND (v.id = :currentId OR used.id IS NOT NULL)
        ORDER BY CASE WHEN v.id = :currentId THEN 0 ELSE 1 END, used.id DESC
        """)
    List<String> findClassesOfCheck(
            long workspaceId,
            long practiceId,
            long currentId,
            String reviewDigest,
            long workflowVersionId,
            String workflowPracticeKey);

    /** Those of the versions that were in use, now or earlier. */
    @Query("""
        SELECT DISTINCT used.practiceVersionId FROM PracticeVersionUse used
        WHERE used.workspaceId = :workspaceId AND used.practiceVersionId IN :versionIds
        """)
    Set<Long> findUsed(long workspaceId, Collection<Long> versionIds);

    /** Every version of the practices that own these versions: one row for each time it came into use, or one without. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository$VersionQuestion(
            v.id, v.practice.id, v.number, v.meaningKey, used.id, used.usedAt)
        FROM PracticeVersion v LEFT JOIN PracticeVersionUse used
            ON used.workspaceId = v.workspaceId AND used.practiceVersionId = v.id
        WHERE v.workspaceId = :workspaceId AND v.practice.id IN (
            SELECT named.practice.id FROM PracticeVersion named
            WHERE named.workspaceId = :workspaceId AND named.id IN :versionIds)
        """)
    List<VersionQuestion> questionsOfOwners(long workspaceId, Collection<Long> versionIds);

    record VersionQuestion(
            long id,
            long practiceId,
            int number,
            long meaningKey,
            @Nullable Long useId,
            @Nullable Instant usedAt) {}

    /**
     * The version that was in use before each of these came into use last. Without one it is the version with the next
     * lower number that is no proposal: an earlier draft of the practice.
     */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository$PreviousDefinition(
            current.id, previous.definition, previous.meaningKey)
        FROM PracticeVersion current JOIN PracticeVersion previous
          ON previous.workspaceId = :workspaceId AND previous.practice.id = current.practice.id
        WHERE current.workspaceId = :workspaceId AND current.id IN :currentVersionIds
          AND previous.id = COALESCE(
            (SELECT before.practiceVersionId FROM PracticeVersionUse before WHERE before.workspaceId = :workspaceId
              AND before.id = (SELECT MAX(earlier.id) FROM PracticeVersionUse earlier
                WHERE earlier.workspaceId = :workspaceId AND earlier.practiceId = current.practice.id
                  AND earlier.id < (SELECT MAX(last.id) FROM PracticeVersionUse last
                    WHERE last.workspaceId = :workspaceId AND last.practiceVersionId = current.id))),
            (SELECT draft.id FROM PracticeVersion draft
              WHERE draft.workspaceId = :workspaceId AND draft.practice.id = current.practice.id
                AND draft.number = (SELECT MAX(older.number) FROM PracticeVersion older
                  WHERE older.workspaceId = :workspaceId AND older.practice.id = current.practice.id
                    AND older.number < current.number AND older.proposed = false)))
        """)
    List<PreviousDefinition> previousDefinitions(long workspaceId, Collection<Long> currentVersionIds);

    record PreviousDefinition(long currentVersionId, JsonNode definition, long meaningKey) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository$ReviewDigestRow(
            v.id, v.practice.id, v.reviewDigest, v.workflowVersionId, v.workflowPracticeKey)
        FROM PracticeVersion v
        WHERE v.workspaceId = :workspaceId AND v.practice.id IN :practiceIds
        """)
    List<ReviewDigestRow> findReviewDigests(long workspaceId, Collection<Long> practiceIds);

    record ReviewDigestRow(
            long versionId,
            long practiceId,
            @Nullable String reviewDigest,
            @Nullable Long workflowVersionId,
            @Nullable String workflowPracticeKey) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository$VersionMeaning(v.id, v.meaningKey)
        FROM PracticeVersion v
        WHERE v.workspaceId = :workspaceId AND v.practice.id IN :practiceIds
        """)
    List<VersionMeaning> findMeanings(long workspaceId, Collection<Long> practiceIds);

    record VersionMeaning(long versionId, long meaningKey) {}

    /** The versions of the practice with the same digest and the same package: only they check in the same way. */
    @Query("""
        SELECT same.id FROM PracticeVersion asked JOIN PracticeVersion same
          ON same.workspaceId = :workspaceId AND same.practice.id = asked.practice.id
        WHERE asked.workspaceId = :workspaceId AND asked.id = :versionId
          AND (same.id = asked.id OR (same.reviewDigest = asked.reviewDigest
            AND same.workflowVersionId IS NOT DISTINCT FROM asked.workflowVersionId
            AND same.workflowPracticeKey IS NOT DISTINCT FROM asked.workflowPracticeKey))
        """)
    List<Long> findWithSameDigest(long workspaceId, long versionId);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository$Question(
            v.id, v.practice.id, v.definition, v.workflowVersionId, v.workflowPracticeKey)
        FROM PracticeVersion v
        WHERE v.workspaceId = :workspaceId AND v.id IN :ids
        """)
    List<Question> findQuestions(long workspaceId, Collection<Long> ids);

    record Question(
            long versionId,
            long practiceId,
            JsonNode definition,
            @Nullable Long workflowVersionId,
            @Nullable String workflowPracticeKey) {}

    @Modifying
    @Query(value = "DELETE FROM practice_version WHERE workspace_id = :workspaceId", nativeQuery = true)
    void deleteAllByWorkspaceId(Long workspaceId);

    /** Takes a proposed version out of {@link #proposals}. Returns 0 when it is out already. */
    @Modifying
    @Query(value = """
            UPDATE practice_version SET dismissed_at = CURRENT_TIMESTAMP
            WHERE workspace_id = :workspaceId AND id = :versionId AND tried AND dismissed_at IS NULL
            """, nativeQuery = true)
    int dismissProposal(long workspaceId, long versionId);

    @Modifying
    @Query(value = """
            UPDATE practice_version SET dismissed_at = NULL
            WHERE workspace_id = :workspaceId AND id = :versionId AND dismissed_at IS NOT NULL
            """, nativeQuery = true)
    void bringBackProposal(long workspaceId, long versionId);

    interface Proposal {
        long getPracticeId();

        @Nullable
        Instant getUpdatedAt();

        String getSlug();

        String getKind();

        @Nullable
        String getGroupSlug();

        String getState();

        String getDefinition();

        String getCurrentDefinition();

        long getVersionId();

        int getNumber();

        long getCurrentId();

        boolean getSameWorkflow();
    }

    /**
     * Drafts, and proposed versions of practices in use that were never in use themselves and whose stored definition or
     * package differs from the current one. A published version stays until its first use. The caller drops the ones that
     * differ only in accepted pins ({@link SourceContractPins#forEdit}).
     */
    @Query(value = """
            SELECT p.id AS "practiceId", p.updated_at AS "updatedAt", p.slug, p.kind, g.slug AS "groupSlug", p.state, CAST(v.definition AS text) AS definition, v.id AS "versionId", v.number,
                CAST(live.definition AS text) AS "currentDefinition", p.current_version_id AS "currentId",
                (v.workflow_version_id, v.workflow_practice_key) IS NOT DISTINCT FROM (live.workflow_version_id, live.workflow_practice_key) AS "sameWorkflow"
            FROM practice p JOIN practice_version v ON v.practice_id = p.id AND v.workspace_id = p.workspace_id
            JOIN practice_version live ON live.workspace_id = p.workspace_id AND live.id = p.current_version_id
            LEFT JOIN practice_group g ON g.workspace_id = p.workspace_id AND g.id = p.group_id
            WHERE p.workspace_id = :workspaceId
              AND ((p.state = 'DRAFT' AND v.id = p.current_version_id)
                OR (p.state <> 'DRAFT' AND v.tried AND v.dismissed_at IS NULL
                    AND (v.definition <> live.definition OR (v.workflow_version_id, v.workflow_practice_key)
                        IS DISTINCT FROM (live.workflow_version_id, live.workflow_practice_key))
                    AND NOT EXISTS (SELECT 1 FROM practice_version_use u
                        WHERE u.workspace_id = :workspaceId AND u.practice_version_id = v.id)))
            ORDER BY p.slug, v.number DESC
            """, nativeQuery = true)
    List<Proposal> proposals(long workspaceId);
}
