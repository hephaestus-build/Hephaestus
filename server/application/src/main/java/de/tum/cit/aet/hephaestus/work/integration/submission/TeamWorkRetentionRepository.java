package de.tum.cit.aet.hephaestus.work.integration.submission;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * A workspace's default project end, and the expiry dates of its teams' versions that the default project end shortens.
 */
public interface TeamWorkRetentionRepository extends Repository<TeamWorkRetention, Long> {

    /**
     * Holds the workspace's default project end against every other change of it, and against every submit, until the
     * caller's transaction ends. The caller holds the workspace first.
     */
    @NativeQuery("SELECT count(*) FROM (SELECT pg_advisory_xact_lock(hashtextextended("
            + "'team_work_retention:' || CAST(:workspaceId AS text), 0))) AS held")
    long holdForChange(@Param("workspaceId") long workspaceId);

    /**
     * Holds the workspace's default project end for a submit until the caller's transaction ends: submits do not wait
     * for each other, and a change of the default project end waits for them. The caller holds the workspace first.
     */
    @NativeQuery("SELECT count(*) FROM (SELECT pg_advisory_xact_lock_shared(hashtextextended("
            + "'team_work_retention:' || CAST(:workspaceId AS text), 0))) AS held")
    long holdForSubmit(@Param("workspaceId") long workspaceId);

    @Query("SELECT r.defaultProjectEndsOn FROM TeamWorkRetention r WHERE r.workspaceId = :workspaceId")
    Optional<LocalDate> findDefaultProjectEnd(@Param("workspaceId") long workspaceId);

    @Modifying
    @NativeQuery("""
            INSERT INTO team_work_retention(workspace_id, default_project_ends_on, updated_at)
            VALUES (:workspaceId, :defaultProjectEndsOn, clock_timestamp())
            ON CONFLICT (workspace_id)
            DO UPDATE SET default_project_ends_on = EXCLUDED.default_project_ends_on, updated_at = EXCLUDED.updated_at
            """)
    void save(@Param("workspaceId") long workspaceId, @Param("defaultProjectEndsOn") LocalDate defaultProjectEndsOn);

    @Modifying
    @Query("DELETE FROM TeamWorkRetention r WHERE r.workspaceId = :workspaceId")
    int delete(@Param("workspaceId") long workspaceId);

    /** How many versions that members can still read a keep-until would end earlier than now planned. */
    @Query("""
            SELECT COUNT(v) FROM TeamItemVersion v
             WHERE v.workspaceId = :workspaceId
               AND v.state = de.tum.cit.aet.hephaestus.work.integration.submission.TeamVersionState.AVAILABLE
               AND v.expiresAt > :keepUntil AND v.expiresAt > CURRENT_TIMESTAMP
            """)
    long countShortened(@Param("workspaceId") long workspaceId, @Param("keepUntil") Instant keepUntil);

    /** The earliest end of a version that members can still read. */
    @Query("""
            SELECT MIN(v.expiresAt) FROM TeamItemVersion v
             WHERE v.workspaceId = :workspaceId
               AND v.state = de.tum.cit.aet.hephaestus.work.integration.submission.TeamVersionState.AVAILABLE
               AND v.expiresAt > CURRENT_TIMESTAMP
            """)
    @Nullable
    Instant findEarliestExpiry(@Param("workspaceId") long workspaceId);

    /**
     * Moves every available version of the workspace that would end later than the keep-until to it. It locks them in
     * id order, as an erasure and a team or item removal do. A stored end only ever moves earlier.
     */
    @Modifying
    @NativeQuery("""
            UPDATE team_item_version v SET expires_at = :keepUntil
             WHERE v.workspace_id = :workspaceId AND v.state = 'AVAILABLE' AND v.expires_at > :keepUntil
               AND v.id IN (SELECT l.id FROM team_item_version l
                             WHERE l.workspace_id = :workspaceId AND l.state = 'AVAILABLE' AND l.expires_at > :keepUntil
                             ORDER BY l.id FOR NO KEY UPDATE)
            """)
    int shorten(@Param("workspaceId") long workspaceId, @Param("keepUntil") Instant keepUntil);
}
