package de.tum.cit.aet.hephaestus.accounts.clients.authorization;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(readOnly = true)
public interface McpClientGrantRepository extends JpaRepository<McpClientGrant, UUID> {

    /** Takes the grant's row lock, last in the order account, session, grant. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT g FROM McpClientGrant g WHERE g.id = :id")
    @WorkspaceAgnostic("Locked by grant id: a consent answer of the account that owns the request, the exchange of the"
            + " grant's own code, or a revoke whose workspace was checked first")
    Optional<McpClientGrant> lockById(@Param("id") UUID id);

    /** The grant that a client session holds, read on every MCP request and every refresh. */
    @Query("SELECT g FROM McpClientGrant g WHERE g.clientSessionId = :sessionId AND g.status = 'ACTIVE'")
    @WorkspaceAgnostic("A token names its session, and the grant behind it decides the workspace")
    Optional<McpClientGrant> findActiveBySession(@Param("sessionId") UUID sessionId);

    /** An active grant as the workspace console lists it, with the deadline of the client session it holds. */
    record ActiveGrant(
            UUID id,
            String clientId,
            String clientName,
            Long accountId,
            String scopes,
            @Nullable Instant approvedAt,
            @Nullable Instant passkeyVerifiedAt,
            @Nullable Instant lastUsedAt,
            Instant sessionExpiresAt) {}

    /** The live grants of a workspace: a grant whose session reached its deadline has lapsed and is not listed. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpClientGrantRepository$ActiveGrant(
               g.id, g.clientId, g.clientName, g.accountId, g.scopes, g.approvedAt, g.passkeyVerifiedAt,
               g.lastUsedAt, s.sessionExpiresAt)
          FROM McpClientGrant g JOIN ClientSession s ON s.id = g.clientSessionId
         WHERE g.workspaceId = :workspaceId AND g.status = 'ACTIVE' AND s.sessionExpiresAt > :now
         ORDER BY g.approvedAt DESC
        """)
    List<ActiveGrant> findActiveByWorkspace(@Param("workspaceId") Long workspaceId, @Param("now") Instant now);

    /** Compare the same account, client metadata URL and resource across its live sessions on the consent page. */
    @Query("""
        SELECT DISTINCT g.scopes FROM McpClientGrant g JOIN ClientSession s ON s.id = g.clientSessionId
         WHERE g.workspaceId = :workspaceId AND g.accountId = :accountId AND g.clientId = :clientId
           AND g.resource = :resource AND g.status = 'ACTIVE'
           AND s.revokedAt IS NULL AND s.sessionExpiresAt > :now
           AND (:passkeyRequired = false OR g.passkeyVerifiedAt IS NOT NULL)
        """)
    List<String> activeScopes(
            @Param("workspaceId") Long workspaceId,
            @Param("accountId") Long accountId,
            @Param("clientId") String clientId,
            @Param("resource") String resource,
            @Param("passkeyRequired") boolean passkeyRequired,
            @Param("now") Instant now);

    /** Records a call of an active grant, at most once in each {@link McpClientGrant#LAST_USED_PRECISION}. */
    @Modifying
    @Transactional
    @Query("""
        UPDATE McpClientGrant g
           SET g.lastUsedAt = :now
         WHERE g.id = :id AND g.workspaceId = :workspaceId AND g.status = 'ACTIVE'
           AND (g.lastUsedAt IS NULL OR g.lastUsedAt < :since)
        """)
    int markUsed(
            @Param("workspaceId") Long workspaceId,
            @Param("id") UUID id,
            @Param("now") Instant now,
            @Param("since") Instant since);

    @Query("SELECT g FROM McpClientGrant g WHERE g.workspaceId = :workspaceId AND g.id = :id")
    Optional<McpClientGrant> findInWorkspace(@Param("workspaceId") Long workspaceId, @Param("id") UUID id);

    /** The owner of a workspace's grant, read as a scalar so the locked read is the first load of the row. */
    @Query("SELECT g.accountId FROM McpClientGrant g WHERE g.workspaceId = :workspaceId AND g.id = :id")
    Optional<Long> findAccountIdInWorkspace(@Param("workspaceId") Long workspaceId, @Param("id") UUID id);

    /** What a grant is for, read as a projection so the exchange's locked read stays the first load of the row. */
    record Target(String resource, String scopes) {}

    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpClientGrantRepository$Target(g.resource, g.scopes)"
                    + " FROM McpClientGrant g WHERE g.id = :id")
    @WorkspaceAgnostic("The token endpoint reads a code's grant by id before a workspace context exists")
    Optional<Target> findTarget(@Param("id") UUID id);

    /** The grant's current session link, read again under the grant lock to detect a racing exchange. */
    @Query("SELECT g.clientSessionId FROM McpClientGrant g WHERE g.id = :id")
    @WorkspaceAgnostic(
            "Read by grant id, within a revoke whose workspace was checked first or the exchange of the grant's"
                    + " own code")
    Optional<UUID> findSessionId(@Param("id") UUID id);

    /** Revokes an open grant by id; 1 when it was open. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("""
        UPDATE McpClientGrant g
           SET g.status = 'REVOKED', g.endedAt = :now
         WHERE g.id = :id
           AND g.status IN ('PENDING', 'APPROVED', 'ACTIVE')
        """)
    @WorkspaceAgnostic("Revoked by grant id, within a revoke whose workspace was checked first or when the grant's own"
            + " code returns")
    int revokeIfOpen(@Param("id") UUID id, @Param("now") Instant now);

    /** Account-wide revocation ends every grant of the account, so no workspace lists a grant whose session is gone. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("""
        UPDATE McpClientGrant g
           SET g.status = 'REVOKED', g.endedAt = :now
         WHERE g.accountId = :accountId
           AND g.status IN ('PENDING', 'APPROVED', 'ACTIVE')
        """)
    @WorkspaceAgnostic("Signing out everywhere ends the account's grants in every workspace")
    int revokeAllForAccount(@Param("accountId") Long accountId, @Param("now") Instant now);

    /** As {@link #revokeAllForAccount}, keeping the grant of the session that the caller keeps. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("""
        UPDATE McpClientGrant g
           SET g.status = 'REVOKED', g.endedAt = :now
         WHERE g.accountId = :accountId
           AND g.status IN ('PENDING', 'APPROVED', 'ACTIVE')
           AND (g.clientSessionId IS NULL OR g.clientSessionId <> :exceptSessionId)
        """)
    @WorkspaceAgnostic("Signing out everywhere else ends the account's other grants in every workspace")
    int revokeAllForAccountExceptSession(
            @Param("accountId") Long accountId,
            @Param("exceptSessionId") UUID exceptSessionId,
            @Param("now") Instant now);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE mcp_client_grant SET status = 'REVOKED', ended_at = :through
        WHERE account_id = :accountId AND status IN ('PENDING', 'APPROVED', 'ACTIVE') AND created_at <= :through
          AND (CAST(:keep AS uuid) IS NULL OR client_session_id IS NULL OR client_session_id <> :keep)
        """, nativeQuery = true)
    @WorkspaceAgnostic("Restore the account's revocation in every workspace up to its original cutoff")
    void revokeForRecovery(
            @Param("accountId") long accountId, @Param("through") Instant through, @Param("keep") @Nullable UUID keep);

    /** An ended client session revokes its grant in the same transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("""
        UPDATE McpClientGrant g
           SET g.status = 'REVOKED', g.endedAt = :now
         WHERE g.clientSessionId = :sessionId
           AND g.status = 'ACTIVE'
        """)
    @WorkspaceAgnostic("A session ends without a workspace context, from the session list or a refresh")
    int revokeBySession(@Param("sessionId") UUID sessionId, @Param("now") Instant now);

    /**
     * Grants whose consent request, code or session ran out, so the console and the data map see their real state. A
     * grant unused for {@link McpClientGrant#IDLE_LAPSE} lapses here. The session pruner may delete the session row
     * first, so an active grant without a live session expires too.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("""
        UPDATE McpClientGrant g
           SET g.status = 'EXPIRED', g.endedAt = :now
         WHERE (g.status = 'PENDING' AND g.expiresAt < :now)
            OR (g.status = 'APPROVED' AND g.approvedAt < :codeCutoff)
            OR (g.status = 'ACTIVE' AND NOT EXISTS (
                    SELECT 1 FROM ClientSession s WHERE s.id = g.clientSessionId AND s.sessionExpiresAt >= :now))
        """)
    @WorkspaceAgnostic("Retention expires MCP client grant rows across all workspaces")
    int expireStale(@Param("now") Instant now, @Param("codeCutoff") Instant codeCutoff);

    /** Ends every grant of a removed workspace; the configuration history then no longer names the client. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM McpClientGrant g WHERE g.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);

    /** Ended grants keep their row for the retention period, so the config history can still name the client. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM McpClientGrant g WHERE g.endedAt < :cutoff")
    @WorkspaceAgnostic("Retention removes ended MCP client grant rows across all workspaces")
    int deleteEndedBefore(@Param("cutoff") Instant cutoff);
}
