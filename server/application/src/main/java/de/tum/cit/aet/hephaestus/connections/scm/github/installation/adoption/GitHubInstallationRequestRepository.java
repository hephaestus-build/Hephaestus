package de.tum.cit.aet.hephaestus.connections.scm.github.installation.adoption;

import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.AccountType;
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

@WorkspaceAgnostic("Instance-level GitHub App installations that an instance admin decides before a workspace exists")
public interface GitHubInstallationRequestRepository extends JpaRepository<GitHubInstallationRequest, Long> {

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
            INSERT INTO github_installation_request AS r
                (installation_id, account_id, account_kind, status, received_at, workspace_id)
            VALUES (:installationId, :accountId, :accountKind, 'ADOPTED', now(), :workspaceId)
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
            @Param("accountKind") String accountKind,
            @Param("workspaceId") long workspaceId);

    /** The account's installations that a workspace uses or used, latest first. */
    @Query("""
            SELECT r FROM GitHubInstallationRequest r
            WHERE r.accountId = :accountId AND r.accountKind = :accountKind AND r.workspaceId IS NOT NULL
            ORDER BY r.receivedAt DESC, r.installationId DESC
            """)
    List<GitHubInstallationRequest> findBoundByAccount(
            @Param("accountId") long accountId, @Param("accountKind") AccountType accountKind, Limit limit);

    /** Records an installation once. A redelivered or replayed installation event changes nothing. */
    @Modifying
    @Query(value = """
            INSERT INTO github_installation_request
                (installation_id, account_id, account_login, account_kind, status, received_at)
            VALUES (:installationId, :accountId, :accountLogin, :accountKind, 'PENDING', now())
            ON CONFLICT (installation_id) DO NOTHING
            """, nativeQuery = true)
    int recordPending(
            @Param("installationId") long installationId,
            @Param("accountId") @Nullable Long accountId,
            @Param("accountLogin") String accountLogin,
            @Param("accountKind") String accountKind);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM GitHubInstallationRequest r WHERE r.installationId = :installationId")
    Optional<GitHubInstallationRequest> findForUpdate(@Param("installationId") long installationId);

    @Query("SELECT r.status FROM GitHubInstallationRequest r WHERE r.installationId = :installationId")
    Optional<GitHubInstallationRequestStatus> findStatus(@Param("installationId") long installationId);

    record Pending(long installationId, @Nullable Long accountId, AccountType accountKind) {}

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.scm.github.installation.adoption.GitHubInstallationRequestRepository$Pending(
                r.installationId, r.accountId, r.accountKind)
            FROM GitHubInstallationRequest r
            WHERE r.status = de.tum.cit.aet.hephaestus.connections.scm.github.installation.adoption.GitHubInstallationRequestStatus.PENDING
            ORDER BY r.receivedAt, r.installationId
            """)
    List<Pending> findPending();

    /**
     * An installation that got a workspace keeps its record. It stops a replayed event from creating a workspace, and
     * it names the account of a workspace that an admin disconnected.
     */
    @Modifying
    @Query("""
            DELETE FROM GitHubInstallationRequest r
            WHERE r.installationId = :installationId
              AND r.status <> de.tum.cit.aet.hephaestus.connections.scm.github.installation.adoption.GitHubInstallationRequestStatus.ADOPTED
            """)
    int deleteUnadopted(@Param("installationId") long installationId);

    /** What the list of an instance admin shows of an installation, with the workspace by its ID. */
    record View(
            long installationId,
            @Nullable String accountLogin,
            AccountType accountKind,
            GitHubInstallationRequestStatus status,
            Instant receivedAt,
            @Nullable Instant decidedAt,
            @Nullable Long workspaceId) {}

    /** The installations that wait for an admin or that an admin decided, not those that a workspace got otherwise. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.scm.github.installation.adoption.GitHubInstallationRequestRepository$View(
                r.installationId, r.accountLogin, r.accountKind, r.status, r.receivedAt, r.decidedAt, r.workspaceId)
            FROM GitHubInstallationRequest r
            WHERE r.decidedAt IS NOT NULL
               OR r.status <> de.tum.cit.aet.hephaestus.connections.scm.github.installation.adoption.GitHubInstallationRequestStatus.ADOPTED
            ORDER BY r.receivedAt DESC, r.installationId DESC
            """)
    List<View> findAllViews();

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.scm.github.installation.adoption.GitHubInstallationRequestRepository$View(
                r.installationId, r.accountLogin, r.accountKind, r.status, r.receivedAt, r.decidedAt, r.workspaceId)
            FROM GitHubInstallationRequest r
            WHERE r.installationId = :installationId
            """)
    Optional<View> findView(@Param("installationId") long installationId);

    /**
     * The workspace purge keeps the workspace row, so its foreign key alone would never clear the pointer. The record
     * still stops a replayed event; for that it needs only its id and status, so a personal account's login and id go.
     */
    @Modifying
    @Query(value = """
            UPDATE github_installation_request
            SET workspace_id = NULL,
                account_login = CASE WHEN account_kind = 'USER' THEN NULL ELSE account_login END,
                account_id = CASE WHEN account_kind = 'USER' THEN NULL ELSE account_id END
            WHERE workspace_id = :workspaceId
            """, nativeQuery = true)
    int clearWorkspace(@Param("workspaceId") long workspaceId);
}
