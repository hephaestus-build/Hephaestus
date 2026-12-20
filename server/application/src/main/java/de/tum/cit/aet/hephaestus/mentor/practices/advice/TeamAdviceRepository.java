package de.tum.cit.aet.hephaestus.mentor.practices.advice;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** A project team's guidance entries, which {@link TeamGuidanceWriter} writes. */
public interface TeamAdviceRepository extends JpaRepository<TeamAdvice, UUID> {

    Optional<TeamAdvice> findByWorkspaceIdAndTeamIdAndPracticeId(long workspaceId, UUID teamId, long practiceId);

    Optional<TeamAdvice> findByIdAndWorkspaceIdAndTeamId(UUID id, long workspaceId, UUID teamId);

    List<TeamAdvice> findByWorkspaceIdAndTeamIdOrderByPracticeIdAsc(long workspaceId, UUID teamId);

    String ENTRY = "SELECT a.id, a.version, a.state, a.latest_revision AS \"latestRevision\", (SELECT r.id"
            + " FROM team_advice_revision r WHERE r.advice_id = a.id AND r.workspace_id = a.workspace_id"
            + " AND r.number = a.latest_revision) AS revision FROM team_advice a WHERE a.workspace_id = :workspaceId"
            + " AND a.team_id = :teamId AND a.practice_id = :practiceId";

    /** The entry with the id of its latest revision, without a lock. A projection, so a cached entity never answers. */
    @Query(value = ENTRY, nativeQuery = true)
    Optional<EntryRow> findEntry(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("practiceId") long practiceId);

    /** The same, with the entry row locked until the transaction ends. No revision is locked. */
    @Query(value = ENTRY + " FOR UPDATE OF a", nativeQuery = true)
    Optional<EntryRow> lockEntry(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("practiceId") long practiceId);

    /** The first write's entry at version 0; nothing when another write created it first. */
    @Modifying
    @Query(
            value = "INSERT INTO team_advice (id, workspace_id, team_id, practice_id, state, version, created_at)"
                    + " VALUES (:id, :workspaceId, :teamId, :practiceId, 'CURRENT', 0, clock_timestamp())"
                    + " ON CONFLICT ON CONSTRAINT uk_team_advice_practice DO NOTHING",
            nativeQuery = true)
    int insertFirst(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("practiceId") long practiceId);

    /** A new revision makes the entry current again. */
    @Modifying
    @Query(
            value =
                    "UPDATE team_advice SET state = 'CURRENT', retire_reason = NULL, retired_at = NULL,"
                            + " version = version + 1, latest_revision = :number WHERE id = :id AND workspace_id = :workspaceId",
            nativeQuery = true)
    int markRevised(@Param("id") UUID id, @Param("workspaceId") long workspaceId, @Param("number") int number);

    @Modifying
    @Query(
            value = "UPDATE team_advice SET state = 'RETIRED', retire_reason = :reason, retired_at = clock_timestamp(),"
                    + " version = version + 1 WHERE id = :id AND workspace_id = :workspaceId",
            nativeQuery = true)
    int markRetired(@Param("id") UUID id, @Param("workspaceId") long workspaceId, @Param("reason") String reason);

    interface EntryRow {
        UUID getId();

        long getVersion();

        String getState();

        @Nullable
        Integer getLatestRevision();

        @Nullable
        UUID getRevision();
    }
}
