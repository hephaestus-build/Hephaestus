package de.tum.cit.aet.hephaestus.practices;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.practices.model.PracticeVersion;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import tools.jackson.databind.JsonNode;

@WorkspaceAgnostic("Versions are read through a tenant-validated owning practice")
public interface PracticeVersionRepository extends JpaRepository<PracticeVersion, Long> {
    Optional<PracticeVersion> findFirstByPracticeIdOrderByNumberDesc(Long practiceId);

    Optional<PracticeVersion> findByIdAndWorkspaceId(Long id, Long workspaceId);

    @Query("""
        SELECT v FROM PracticeVersion v JOIN FETCH v.practice p
        WHERE v.workspaceId = :workspaceId AND p.workspace.id = :workspaceId AND v.id IN :ids
        """)
    List<PracticeVersion> findWithPractices(long workspaceId, Collection<Long> ids);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository$DigestAt(v.id, v.practice.id, v.reviewDigest)
        FROM PracticeVersion v
        WHERE v.workspaceId = :workspaceId AND v.practice.id IN :practiceIds AND v.createdAt <= :at AND v.tried = false
        AND NOT EXISTS (SELECT newer.id FROM PracticeVersion newer
            WHERE newer.workspaceId = :workspaceId AND newer.practice.id = v.practice.id
            AND newer.createdAt <= :at AND newer.number > v.number AND newer.tried = false)
        """)
    List<DigestAt> findAt(long workspaceId, Collection<Long> practiceIds, Instant at);

    record DigestAt(long id, long practiceId, String reviewDigest) {}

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

    List<PracticeVersion> findByWorkspaceIdAndPracticeIdAndTriedFalseOrderByNumberAsc(
            Long workspaceId, Long practiceId);

    List<PracticeVersion> findByWorkspaceIdAndPracticeIdAndTriedTrueOrderByNumberAsc(Long workspaceId, Long practiceId);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository$VersionQuestion(
            v.id, v.practice.id, v.number, v.reviewDigest, v.createdAt, v.tried)
        FROM PracticeVersion v
        WHERE v.workspaceId = :workspaceId AND v.practice.id IN (
            SELECT named.practice.id FROM PracticeVersion named
            WHERE named.workspaceId = :workspaceId AND named.id IN :versionIds)
        """)
    List<VersionQuestion> questionsOfOwners(long workspaceId, Collection<Long> versionIds);

    record VersionQuestion(
            long id, long practiceId, int number, String reviewDigest, Instant createdAt, boolean tried) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository$PreviousDefinition(
            current.id, previous.definition, previous.reviewDigest)
        FROM PracticeVersion current JOIN PracticeVersion previous
          ON previous.workspaceId = :workspaceId AND previous.practice.id = current.practice.id
        WHERE current.workspaceId = :workspaceId AND current.id IN :currentVersionIds
          AND previous.number = (SELECT MAX(older.number) FROM PracticeVersion older
            WHERE older.workspaceId = :workspaceId AND older.practice.id = current.practice.id
              AND older.number < current.number AND older.tried = false)
        """)
    List<PreviousDefinition> previousDefinitions(long workspaceId, Collection<Long> currentVersionIds);

    record PreviousDefinition(long currentVersionId, JsonNode definition, String reviewDigest) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository$ReviewDigestRow(
            v.id, v.practice.id, v.reviewDigest)
        FROM PracticeVersion v
        WHERE v.workspaceId = :workspaceId AND v.practice.id IN :practiceIds
        """)
    List<ReviewDigestRow> findReviewDigests(long workspaceId, Collection<Long> practiceIds);

    record ReviewDigestRow(
            long versionId, long practiceId, @Nullable String reviewDigest) {}

    @Modifying
    @Query(value = "DELETE FROM practice_version WHERE workspace_id = :workspaceId", nativeQuery = true)
    void deleteAllByWorkspaceId(Long workspaceId);

    /** Takes a tried version out of {@link #proposals}. Returns 0 when it is out already. */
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

    String FINISHED_TRIAL = """
            FROM review r JOIN review_practice rp ON rp.workspace_id = r.workspace_id AND rp.review_id = r.id
            WHERE r.workspace_id = :workspaceId AND r.origin = 'TRIAL' AND r.status = 'COMPLETE' AND rp.status = 'DONE'
            """;

    @Query(
            value = "SELECT EXISTS (SELECT 1 " + FINISHED_TRIAL + " AND rp.practice_version_id = :versionId)",
            nativeQuery = true)
    boolean hasFinishedTrial(long workspaceId, long versionId);

    interface Proposal {
        String getSlug();

        String getState();

        String getDefinition();

        String getCurrentDefinition();

        long getVersionId();

        int getNumber();

        long getCurrentId();

        boolean getTried();

        @Nullable
        UUID getOwnTrialId();
    }

    /**
     * Drafts, and tried versions of practices in use whose stored definition differs from the current one. The caller
     * drops the ones that differ only in a pin that publishing keeps ({@link SourceContractPins#forEdit}). Only the
     * requester can open a trial. Other admins can see that the version ran.
     */
    @Query(value = """
            SELECT p.slug, p.state, CAST(v.definition AS text) AS definition, v.id AS "versionId", v.number,
                CAST(live.definition AS text) AS "currentDefinition", p.current_version_id AS "currentId",
                trial.id IS NOT NULL AS tried,
                CASE WHEN trial.requested_by_id = :accountId THEN trial.id END AS "ownTrialId"
            FROM practice p JOIN practice_version v ON v.practice_id = p.id AND v.workspace_id = p.workspace_id
            JOIN practice_version live ON live.workspace_id = p.workspace_id AND live.id = p.current_version_id
            LEFT JOIN LATERAL (
                SELECT r.id, r.requested_by_id
            """ + FINISHED_TRIAL + """
                AND rp.practice_version_id = v.id
                ORDER BY (r.requested_by_id = :accountId) DESC NULLS LAST, r.completed_at DESC, r.id DESC LIMIT 1
            ) trial ON true
            WHERE p.workspace_id = :workspaceId AND p.edited_in = 'HEPHAESTUS'
              AND ((p.state = 'DRAFT' AND v.id = p.current_version_id)
                OR (p.state = 'ACTIVE' AND v.tried AND v.dismissed_at IS NULL
                    AND v.definition <> live.definition))
            ORDER BY p.slug, v.number DESC
            """, nativeQuery = true)
    List<Proposal> proposals(long workspaceId, long accountId);

    /**
     * Whether a trial of the practice ran a version with one of these review digests to the end (ADR 0118 decision 5).
     * A trial whose run produced a candidate is done and counts, also when admission refused that candidate. A trial
     * that is still running, failed, or was withheld before it produced a candidate tried nothing.
     */
    @Query(value = """
                    SELECT EXISTS (
                        SELECT 1 FROM review r
                        JOIN review_practice rp ON rp.workspace_id = r.workspace_id AND rp.review_id = r.id
                        JOIN practice_version v ON v.workspace_id = rp.workspace_id AND v.id = rp.practice_version_id
                        WHERE r.workspace_id = :workspaceId AND r.origin = 'TRIAL' AND rp.practice_id = :practiceId
                          AND rp.status = 'DONE' AND v.review_digest IN (:reviewDigests))
                    """, nativeQuery = true)
    boolean existsTrialWithDigest(long workspaceId, long practiceId, Collection<String> reviewDigests);
}
