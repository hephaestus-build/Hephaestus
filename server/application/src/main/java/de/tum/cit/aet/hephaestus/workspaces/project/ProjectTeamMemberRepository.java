package de.tum.cit.aet.hephaestus.workspaces.project;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface ProjectTeamMemberRepository extends JpaRepository<ProjectTeamMember, UUID> {

    record TeamAccount(UUID teamId, long accountId) {}

    /** The members of these teams. A row exists only while the membership holds. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.workspaces.project.ProjectTeamMemberRepository$TeamAccount(m.teamId, m.accountId)
        FROM ProjectTeamMember m WHERE m.workspaceId = :workspaceId AND m.teamId IN :teamIds
        """)
    List<TeamAccount> findOfTeams(@Param("workspaceId") long workspaceId, @Param("teamIds") Collection<UUID> teamIds);

    @Query("SELECT COUNT(m) FROM ProjectTeamMember m WHERE m.workspaceId = :workspaceId AND m.teamId = :teamId")
    long countOfTeam(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    /**
     * Adds the account unless it is in the team already. The membership begins at the database's clock when the row is
     * written, which is after every lock that the caller holds.
     */
    @Modifying
    @Query(value = """
        INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)
        VALUES (:id, :workspaceId, :teamId, :accountId, clock_timestamp())
        ON CONFLICT (team_id, account_id) DO NOTHING
        """, nativeQuery = true)
    int insertIfAbsent(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("accountId") long accountId);

    /** Locks the account's row in the team against every other change of it, and returns its id. */
    @Query(
            value = "SELECT id FROM project_team_member"
                    + " WHERE team_id = :teamId AND workspace_id = :workspaceId AND account_id = :accountId FOR UPDATE",
            nativeQuery = true)
    List<UUID> lockMember(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("accountId") long accountId);

    /** Deletes this one membership row. */
    @Modifying
    @Query(value = "DELETE FROM project_team_member WHERE id = :id AND workspace_id = :workspaceId", nativeQuery = true)
    void deleteRow(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    /** Takes the account out of every team of the workspace, as its departure from the workspace does. */
    @Modifying
    @Transactional
    @Query(
            value = "DELETE FROM project_team_member WHERE workspace_id = :workspaceId AND account_id = :accountId",
            nativeQuery = true)
    void deleteMemberOfWorkspace(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    @Query("""
        SELECT COUNT(m) > 0 FROM ProjectTeamMember m
        JOIN ProjectTeam t ON t.id = m.teamId AND t.workspaceId = m.workspaceId
        WHERE m.workspaceId = :workspaceId AND t.workspaceId = :workspaceId
          AND m.teamId = :teamId AND m.accountId = :accountId AND t.removedAt IS NULL
        """)
    boolean existsStandingTeamMember(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("accountId") long accountId);

    /** When the account joined the standing team that it is in now. */
    @Query("""
        SELECT m.joinedAt FROM ProjectTeamMember m
        JOIN ProjectTeam t ON t.id = m.teamId AND t.workspaceId = m.workspaceId
        WHERE m.workspaceId = :workspaceId AND t.workspaceId = :workspaceId
          AND m.teamId = :teamId AND m.accountId = :accountId AND t.removedAt IS NULL
        """)
    Optional<Instant> findStandingJoinedAt(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("accountId") long accountId);

    /**
     * Share-locks a standing team and the account's row in it. Empty while another transaction holds one of them, and
     * when the account is not in the team.
     */
    @Query(value = """
        SELECT m.id FROM project_team_member m
        JOIN project_team t ON t.id = m.team_id AND t.workspace_id = m.workspace_id
        WHERE m.workspace_id = :workspaceId AND m.team_id = :teamId AND m.account_id = :accountId
          AND t.removed_at IS NULL
        FOR SHARE SKIP LOCKED
        """, nativeQuery = true)
    Optional<UUID> lockStandingForShareOrSkip(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("accountId") long accountId);

    @Query("""
        SELECT m.teamId FROM ProjectTeamMember m
        JOIN ProjectTeam t ON t.id = m.teamId AND t.workspaceId = m.workspaceId
        WHERE m.workspaceId = :workspaceId AND t.workspaceId = :workspaceId
          AND m.accountId = :accountId AND t.removedAt IS NULL
        """)
    List<UUID> findStandingTeamIdsOfMember(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    record AccountTeam(long workspaceId, UUID teamId, String teamName) {}

    /** The account's teams that are not removed, in every workspace; the caller checks each workspace membership. */
    @WorkspaceAgnostic("An editor host session lists the teams of its person, in any workspace (ADR 0175)")
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.workspaces.project.ProjectTeamMemberRepository$AccountTeam(
            m.workspaceId, t.id, t.name)
        FROM ProjectTeamMember m JOIN ProjectTeam t ON t.id = m.teamId AND t.workspaceId = m.workspaceId
        WHERE m.accountId = :accountId AND t.removedAt IS NULL
        ORDER BY t.name, t.id
        """)
    List<AccountTeam> findStandingTeamsOfAccount(@Param("accountId") long accountId);

    /** The workspace of a team that is not removed and that the account is a member of; the caller checks the workspace. */
    @WorkspaceAgnostic("A host session names a team by its id alone; membership of the account selects the workspace")
    @Query("""
        SELECT m.workspaceId FROM ProjectTeamMember m
        JOIN ProjectTeam t ON t.id = m.teamId AND t.workspaceId = m.workspaceId
        WHERE m.accountId = :accountId AND m.teamId = :teamId AND t.removedAt IS NULL
        """)
    Optional<Long> findStandingWorkspaceOf(@Param("accountId") long accountId, @Param("teamId") UUID teamId);

    @Query("""
        SELECT m.accountId FROM ProjectTeamMember m
        JOIN ProjectTeam t ON t.id = m.teamId AND t.workspaceId = m.workspaceId
        WHERE m.workspaceId = :workspaceId AND t.workspaceId = :workspaceId
          AND m.teamId = :teamId AND t.removedAt IS NULL
        ORDER BY m.accountId
        """)
    List<Long> findStandingTeamAccounts(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    /** When the account's membership of the team began. */
    @Query("""
        SELECT m.joinedAt FROM ProjectTeamMember m
        WHERE m.workspaceId = :workspaceId AND m.teamId = :teamId AND m.accountId = :accountId
        """)
    Optional<Instant> findJoinedAt(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("accountId") long accountId);

    /** Holds the team's key until the transaction ends, which a delete of the team waits for. */
    @Query(
            value = "SELECT id FROM project_team WHERE id = :teamId AND workspace_id = :workspaceId FOR KEY SHARE",
            nativeQuery = true)
    List<UUID> holdTeamKey(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    @Query(
            value = "SELECT account_id AS \"accountId\", joined_at AS \"joinedAt\" FROM project_team_member"
                    + " WHERE team_id = :teamId AND workspace_id = :workspaceId ORDER BY id FOR SHARE",
            nativeQuery = true)
    List<LockedMember> lockMembersOfTeam(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    @Query(
            value = "SELECT id FROM project_team_member WHERE team_id = :teamId AND workspace_id = :workspaceId"
                    + " AND account_id = :accountId FOR SHARE",
            nativeQuery = true)
    List<UUID> shareMember(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("accountId") long accountId);

    /** Holds the team unchanged until the transaction ends; empty for a removed one. */
    @Query(
            value = "SELECT id FROM project_team WHERE id = :teamId AND workspace_id = :workspaceId"
                    + " AND removed_at IS NULL FOR SHARE",
            nativeQuery = true)
    List<UUID> holdStandingTeam(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    /** As {@link #holdTeamKey}, but empty rather than waiting while a delete holds the team. */
    @NativeQuery("SELECT id FROM project_team WHERE id = :teamId AND workspace_id = :workspaceId"
            + " FOR KEY SHARE SKIP LOCKED")
    List<UUID> tryHoldTeamKey(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    String TEAM_REMOVED =
            "SELECT removed_at IS NOT NULL FROM project_team WHERE id = :teamId AND workspace_id = :workspaceId";

    /** Holds the team unchanged until the transaction ends; whether it is removed. */
    @NativeQuery(TEAM_REMOVED + " FOR SHARE")
    Optional<Boolean> holdTeam(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    @NativeQuery(TEAM_REMOVED + " FOR SHARE SKIP LOCKED")
    Optional<Boolean> tryHoldTeam(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    interface LockedMember {
        long getAccountId();

        Instant getJoinedAt();
    }

    /** Takes the account out of the team. The database deletes their notes there; what they submitted stays. */
    @Modifying
    @Transactional
    @Query(
            value = "DELETE FROM project_team_member"
                    + " WHERE team_id = :teamId AND workspace_id = :workspaceId AND account_id = :accountId",
            nativeQuery = true)
    void deleteMember(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("accountId") long accountId);

    /**
     * Adds the claimed account to every team of the absorbed one that it is not in yet. A moved membership begins at
     * the claim, so it opens no review that sealed before it (ADR 0167 decision 3).
     */
    @Modifying
    @WorkspaceAgnostic("Account absorption spans workspaces")
    @Query(value = """
        INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)
        SELECT gen_random_uuid(), workspace_id, team_id, :target, clock_timestamp()
        FROM project_team_member WHERE account_id = :source
        ON CONFLICT (team_id, account_id) DO NOTHING
        """, nativeQuery = true)
    void absorbAccount(@Param("target") long target, @Param("source") long source);
}
