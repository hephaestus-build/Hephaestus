package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("Instance-level GitHub App installations that an instance admin decides before a workspace exists")
@Transactional(readOnly = true)
public interface GitHubInstallationRepository extends JpaRepository<GitHubInstallation, Long> {

    /**
     * Holds the installation until the transaction ends, also before it has a record. An installation ID is unique on
     * GitHub, so it needs no App ID.
     */
    @Query(
            value =
                    "SELECT count(pg_advisory_xact_lock(hashtextextended('github-installation:' || CAST(:installationId AS text), 0)))",
            nativeQuery = true)
    long lock(@Param("installationId") long installationId);

    /**
     * Records that the workspace uses the installation. An admin's earlier adoption stays as it was. An undecided or
     * declined installation has nothing left to decide.
     */
    @Modifying
    @Query(value = """
            INSERT INTO github.installation AS r
                (installation_id, account_id, account_type, status, received_at, workspace_id)
            VALUES (:installationId, :accountId, :accountType, 'ADOPTED', now(), :workspaceId)
            ON CONFLICT (installation_id) DO UPDATE
            SET status = 'ADOPTED',
                account_id = EXCLUDED.account_id,
                workspace_id = EXCLUDED.workspace_id,
                decided_at = CASE WHEN r.status = 'ADOPTED' THEN r.decided_at END,
                decided_by_account_id = CASE WHEN r.status = 'ADOPTED' THEN r.decided_by_account_id END
            """, nativeQuery = true)
    int recordBound(
            @Param("installationId") long installationId,
            @Param("accountId") long accountId,
            @Param("accountType") String accountType,
            @Param("workspaceId") long workspaceId);

    /** The account's installations that a workspace uses or used, latest first. */
    @Query("""
            SELECT r FROM GitHubInstallation r
            WHERE r.accountId = :accountId AND r.accountType = :accountType AND r.workspaceId IS NOT NULL
            ORDER BY r.receivedAt DESC, r.installationId DESC
            """)
    List<GitHubInstallation> findBoundByAccount(
            @Param("accountId") long accountId, @Param("accountType") GitHubAccountType accountType, Limit limit);

    @Query(value = "SELECT public.github_installation_organization(:installationId)", nativeQuery = true)
    Optional<Long> organization(@Param("installationId") long installationId);

    /** Records an installation once. A redelivered or replayed installation event changes nothing. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            INSERT INTO github.installation
                (installation_id, account_id, account_login, account_type, status, received_at)
            VALUES (:installationId, :accountId, :accountLogin, :accountType, 'PENDING', now())
            ON CONFLICT (installation_id) DO NOTHING
            """, nativeQuery = true)
    int recordPending(
            @Param("installationId") long installationId,
            @Param("accountId") @Nullable Long accountId,
            @Param("accountLogin") @Nullable String accountLogin,
            @Param("accountType") String accountType);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM GitHubInstallation r WHERE r.installationId = :installationId")
    Optional<GitHubInstallation> findForUpdate(@Param("installationId") long installationId);

    @Query("SELECT r.status FROM GitHubInstallation r WHERE r.installationId = :installationId")
    Optional<GitHubInstallationStatus> findStatus(@Param("installationId") long installationId);

    @Query("SELECT r.accountId FROM GitHubInstallation r WHERE r.installationId = :installationId")
    Optional<Long> findAccountId(@Param("installationId") long installationId);

    /** The accounts of the installations that the workspace uses or used. An erased person's account is null. */
    @Query("SELECT DISTINCT r.accountId FROM GitHubInstallation r WHERE r.workspaceId = :workspaceId")
    List<@Nullable Long> findAccountIds(@Param("workspaceId") long workspaceId);

    record Pending(long installationId, @Nullable Long accountId, GitHubAccountType accountType) {}

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubInstallationRepository$Pending(
                r.installationId, r.accountId, r.accountType)
            FROM GitHubInstallation r
            WHERE r.status = de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubInstallationStatus.PENDING
            ORDER BY r.receivedAt, r.installationId
            """)
    List<Pending> findPending();

    /**
     * An installation that got a workspace keeps its record. It stops a replayed event from creating a workspace, and
     * it names the account of a workspace that an admin disconnected.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("""
            DELETE FROM GitHubInstallation r
            WHERE r.installationId = :installationId
              AND r.status <> de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubInstallationStatus.ADOPTED
            """)
    int deleteUnadopted(@Param("installationId") long installationId);

    /** What the list of an instance admin shows of an installation, with the workspace by its ID. */
    record View(
            long installationId,
            @Nullable Long accountId,
            @Nullable String accountLogin,
            GitHubAccountType accountType,
            GitHubInstallationStatus status,
            Instant receivedAt,
            @Nullable Instant decidedAt,
            @Nullable Long workspaceId) {}

    /** The installations that wait for an admin or that an admin decided, not those that a workspace got otherwise. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubInstallationRepository$View(
                r.installationId, r.accountId, r.accountLogin, r.accountType, r.status, r.receivedAt, r.decidedAt, r.workspaceId)
            FROM GitHubInstallation r
            WHERE r.decidedAt IS NOT NULL
               OR r.status <> de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubInstallationStatus.ADOPTED
            ORDER BY r.receivedAt DESC, r.installationId DESC
            """)
    List<View> findAllViews();

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubInstallationRepository$View(
                r.installationId, r.accountId, r.accountLogin, r.accountType, r.status, r.receivedAt, r.decidedAt, r.workspaceId)
            FROM GitHubInstallation r
            WHERE r.installationId = :installationId
            """)
    Optional<View> findView(@Param("installationId") long installationId);

    /**
     * The workspace purge keeps the workspace row, so its foreign key alone would never clear the pointer. The record
     * still stops a replayed event; for that it needs only its id and status, so a personal account's login and id go.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            UPDATE github.installation
            SET workspace_id = NULL,
                account_login = CASE WHEN account_type = 'USER' THEN NULL ELSE account_login END,
                account_id = CASE WHEN account_type = 'USER' THEN NULL ELSE account_id END
            WHERE workspace_id = :workspaceId
            """, nativeQuery = true)
    int clearWorkspace(@Param("workspaceId") long workspaceId);
}
