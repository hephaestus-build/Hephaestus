package de.tum.cit.aet.hephaestus.practices.review.setup;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewCadence;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface ReviewSetupRepository extends Repository<ReviewSetup, UUID> {

    /** What a review request reads of its setup. */
    record SetupForRequest(
            long workspaceId,
            String itemKind,
            ReviewAudience audience,
            @Nullable BigDecimal budgetUsd,
            boolean enabled,
            @Nullable Instant removedAt) {}

    /** A setup that its cadence schedules, with what its due time is computed from. */
    record ScheduledSetup(
            UUID id,
            long workspaceId,
            String itemKind,
            ReviewCadence cadence,
            Instant createdAt,
            BigDecimal budgetUsd) {}

    /** A practice that the caller's transaction holds against its delete. */
    interface HeldPractice {
        String getSlug();

        String getKind();
    }

    /** A setup that an offer made, with the team it names. */
    interface Offered {
        UUID getId();

        boolean getRemoved();

        @Nullable
        UUID getTeamId();
    }

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.review.setup.ReviewSetupRepository$SetupForRequest(
               s.workspaceId, s.itemKind, s.audience, s.budgetUsd, s.enabled, s.removedAt)
          FROM ReviewSetup s
         WHERE s.id = :setupId AND s.workspaceId = :workspaceId
        """)
    Optional<SetupForRequest> findForRequest(@Param("workspaceId") long workspaceId, @Param("setupId") UUID setupId);

    /**
     * Every setup that a schedule starts, in one statement: enabled, not removed, with a cadence. Only an operational
     * setup of a scan scope, such as a repository, with a budget: the request command refuses every other setup that a
     * schedule could start.
     */
    @WorkspaceAgnostic("The setup scheduler reads scheduled setups across workspaces")
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.practices.review.setup.ReviewSetupRepository$ScheduledSetup(
               s.id, s.workspaceId, s.itemKind, s.cadence, s.createdAt, s.budgetUsd)
          FROM ReviewSetup s
         WHERE s.cadence IS NOT NULL AND s.enabled = TRUE AND s.removedAt IS NULL AND s.budgetUsd IS NOT NULL
           AND s.itemKind IN :scanScopes
           AND s.audience = de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience.OPERATIONAL
         ORDER BY s.workspaceId, s.id
        """)
    List<ScheduledSetup> findScheduled(@Param("scanScopes") Collection<String> scanScopes);

    @Query("""
        SELECT p.practiceId FROM ReviewSetupPractice p
         WHERE p.setupId = :setupId AND p.workspaceId = :workspaceId
         ORDER BY p.practiceId
        """)
    List<Long> findPracticeIds(@Param("workspaceId") long workspaceId, @Param("setupId") UUID setupId);

    /** The practice in use, held so that its delete waits for the caller's transaction or came before it. */
    @Query(
            value = "SELECT slug AS \"slug\", kind AS \"kind\" FROM practice"
                    + " WHERE id = :practiceId AND workspace_id = :workspaceId AND state = 'ACTIVE' FOR KEY SHARE",
            nativeQuery = true)
    Optional<HeldPractice> holdActivePractice(
            @Param("workspaceId") long workspaceId, @Param("practiceId") long practiceId);

    /** The setup that an offer call with this key made, standing or removed. */
    @Query(value = """
        SELECT s.id AS "id", s.removed_at IS NOT NULL AS "removed",
               t.team_id AS "teamId"
          FROM review_setup s
          LEFT JOIN review_setup_team t ON t.setup_id = s.id AND t.workspace_id = s.workspace_id
         WHERE s.workspace_id = :workspaceId AND s.request_key = :requestKey
        """, nativeQuery = true)
    Optional<Offered> findByRequestKey(@Param("workspaceId") long workspaceId, @Param("requestKey") UUID requestKey);

    @Query("""
        SELECT t.teamId FROM ReviewSetupTeam t
         WHERE t.setupId = :setupId AND t.workspaceId = :workspaceId
        """)
    List<UUID> findTeamIds(@Param("workspaceId") long workspaceId, @Param("setupId") UUID setupId);

    /** The setup's practices with their current versions, as {@code practiceId:versionId} in practice order. */
    @Query(value = """
        SELECT p.id || ':' || p.current_version_id
          FROM review_setup_practice sp
          JOIN practice p ON p.id = sp.practice_id AND p.workspace_id = sp.workspace_id AND p.state = 'ACTIVE'
         WHERE sp.setup_id = :setupId AND sp.workspace_id = :workspaceId
         ORDER BY p.id
        """, nativeQuery = true)
    List<String> findPracticeVersions(@Param("workspaceId") long workspaceId, @Param("setupId") UUID setupId);

    /**
     * How many reviews of the version under the setup, made with exactly these practice versions, failed or stopped
     * partway: each one lets a member ask again. A review made with older practice versions does not count: a late end
     * of it must not move the key of the review that already runs.
     *
     * @param practiceVersions the setup's practices with their current versions, as {@link #findPracticeVersions} lists
     *     them, joined with commas
     */
    @Query(value = """
        SELECT count(*) FROM review r
         WHERE r.workspace_id = :workspaceId AND r.setup_id = :setupId AND r.item_version = :version
           AND r.version_kind = 'SUBMITTED_VERSION' AND r.status IN ('FAILED', 'PARTIAL')
           AND CAST(:practiceVersions AS text) = (
               SELECT string_agg(rp.practice_id || ':' || rp.practice_version_id, ',' ORDER BY rp.practice_id)
                 FROM review_practice rp
                WHERE rp.review_id = r.id AND rp.workspace_id = r.workspace_id)
        """, nativeQuery = true)
    long countRetriable(
            @Param("workspaceId") long workspaceId,
            @Param("setupId") UUID setupId,
            @Param("version") String version,
            @Param("practiceVersions") String practiceVersions);

    /** The team's standing setups. An offer leaves at most one; each names this one team. */
    @Query(value = """
        SELECT s.id AS "id", false AS "removed",
               t.team_id AS "teamId"
          FROM review_setup_team t
          JOIN review_setup s ON s.id = t.setup_id AND s.workspace_id = t.workspace_id
         WHERE t.workspace_id = :workspaceId AND t.team_id = :teamId AND s.removed_at IS NULL
         ORDER BY s.created_at, s.id
        """, nativeQuery = true)
    List<Offered> findStandingOfTeam(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    /** A practice in use of a team's standing setup. */
    record StandingPractice(UUID teamId, UUID setupId, String slug) {}

    /**
     * The practices in use of the teams' standing setups, in one read, by team, then setup age, then slug. An offer
     * leaves at most one standing setup for each team.
     */
    @Query(value = """
        SELECT t.team_id, s.id, p.slug
          FROM review_setup_team t
          JOIN review_setup s ON s.id = t.setup_id AND s.workspace_id = t.workspace_id
          JOIN review_setup_practice sp ON sp.setup_id = s.id AND sp.workspace_id = s.workspace_id
          JOIN practice p ON p.id = sp.practice_id AND p.workspace_id = sp.workspace_id AND p.state = 'ACTIVE'
         WHERE t.workspace_id = :workspaceId AND t.team_id IN (:teamIds) AND s.removed_at IS NULL
         ORDER BY t.team_id, s.created_at, s.id, p.slug
        """, nativeQuery = true)
    List<StandingPractice> findStandingPracticesOfTeams(
            @Param("workspaceId") long workspaceId, @Param("teamIds") Collection<UUID> teamIds);

    record OfferedPractice(UUID setupId, UUID teamId, long practiceId) {}

    /** Lock the affected setups and read each complete offer before the practice delete cascades. */
    @Query(value = """
        SELECT s.id, t.team_id, p.practice_id
          FROM review_setup_practice deleted
          JOIN review_setup s ON s.id = deleted.setup_id AND s.workspace_id = deleted.workspace_id
          JOIN review_setup_team t ON t.setup_id = s.id AND t.workspace_id = s.workspace_id
          JOIN review_setup_practice p ON p.setup_id = s.id AND p.workspace_id = s.workspace_id
         WHERE deleted.workspace_id = :workspaceId AND deleted.practice_id = :practiceId AND s.removed_at IS NULL
         ORDER BY s.id, t.team_id, p.practice_id
           FOR NO KEY UPDATE OF s
        """, nativeQuery = true)
    List<OfferedPractice> holdStandingOffersOfPractice(
            @Param("workspaceId") long workspaceId, @Param("practiceId") long practiceId);

    @Modifying
    @Query(value = """
        UPDATE review_setup SET removed_at = clock_timestamp()
         WHERE workspace_id = :workspaceId AND id IN (:setupIds) AND removed_at IS NULL
        """, nativeQuery = true)
    void removeSetups(@Param("workspaceId") long workspaceId, @Param("setupIds") Collection<UUID> setupIds);

    /**
     * Inserts a team setup unless the workspace has one with the request key. It waits for an unfinished insert of the
     * same key.
     */
    @Modifying
    @Query(value = """
        INSERT INTO review_setup(id, workspace_id, name, item_kind, audience, evidence_slots, enabled, created_at,
                                 request_key)
        VALUES (:id, :workspaceId, :name, :itemKind, 'TEAM', CAST('[]' AS jsonb), true, clock_timestamp(), :requestKey)
        ON CONFLICT (workspace_id, request_key) WHERE request_key IS NOT NULL DO NOTHING
        """, nativeQuery = true)
    int insertTeamSetupIfAbsent(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("name") String name,
            @Param("itemKind") String itemKind,
            @Param("requestKey") UUID requestKey);

    @Modifying
    @Query(
            value = "INSERT INTO review_setup_practice(setup_id, practice_id, workspace_id)"
                    + " VALUES (:setupId, :practiceId, :workspaceId)",
            nativeQuery = true)
    void insertPractice(
            @Param("workspaceId") long workspaceId,
            @Param("setupId") UUID setupId,
            @Param("practiceId") long practiceId);

    @Modifying
    @Query(
            value = "INSERT INTO review_setup_team(setup_id, team_id, workspace_id) VALUES (:setupId, :teamId,"
                    + " :workspaceId)",
            nativeQuery = true)
    void insertTeam(
            @Param("workspaceId") long workspaceId, @Param("setupId") UUID setupId, @Param("teamId") UUID teamId);

    /**
     * Removes the team's standing setups. Each keeps its practices and its team, so a review that names one keeps what
     * it ran with.
     */
    @Modifying
    @Query(value = """
        UPDATE review_setup s SET removed_at = clock_timestamp()
         WHERE s.workspace_id = :workspaceId AND s.removed_at IS NULL
           AND s.id IN (SELECT t.setup_id FROM review_setup_team t
                         WHERE t.workspace_id = :workspaceId AND t.team_id = :teamId)
        """, nativeQuery = true)
    int removeStandingOfTeam(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);
}
