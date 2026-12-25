package de.tum.cit.aet.hephaestus.accounts.auth;

import de.tum.cit.aet.hephaestus.accounts.auth.clientsession.ClientSessionRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.clientsession.ClientSignInHandoffRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpClientGrantRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderService;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountSessionRevocationContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredAccounts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The writes of a block, a session revocation, a deleted login provider, a consent withdrawal and an AI choice, without
 * their journal facts.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("A restore recovery reapplies account-wide facts, which span every workspace")
class AccountRecoveryAdapter implements RestoredAccounts {

    private static final IssuedJwt.RevokedReason REASON = IssuedJwt.RevokedReason.ADMIN_REVOKE;

    private final JdbcTemplate jdbc;
    private final IssuedJwtRepository tokens;
    private final ClientSessionRepository sessions;
    private final ClientSignInHandoffRepository handoffs;
    private final McpClientGrantRepository grants;
    private final List<AccountSessionRevocationContributor> contributors;
    private final LoginProviderService loginProviders;

    @Override
    @Transactional
    public void blockAgain(long accountId) {
        jdbc.update(
                "UPDATE account SET status = 'BLOCKED' WHERE id = ? AND status IN ('ACTIVE', 'UNCLAIMED')", accountId);
    }

    @Override
    @Transactional
    public void revokeAgain(
            long accountId,
            Instant through,
            String target,
            @Nullable UUID credential,
            @Nullable UUID keepTokenId,
            @Nullable UUID keepSessionId) {
        switch (target) {
            case "ACCOUNT" -> revokeAccount(accountId, through, keepTokenId, keepSessionId);
            case "TOKEN" -> {
                UUID token = Objects.requireNonNull(credential);
                tokens.revokeOwned(token, accountId, through, REASON);
                tokens.revokeBrowserDescendants(accountId, token, through, REASON.name());
            }
            case "SESSION" -> endSession(Objects.requireNonNull(credential), through);
            case "BROWSER_SESSION" -> {
                UUID session = Objects.requireNonNull(credential);
                tokens.revokeBrowserSession(accountId, session, through, REASON);
                // The id is the jti of one token of the session. A database restored from before the column existed
                // backfills that token from its oldest ancestor in the backup, which the live cleanup could have
                // removed.
                tokens.findBrowserSessionId(accountId, session)
                        .filter(restoredId -> !restoredId.equals(session))
                        .ifPresent(restoredId -> tokens.revokeBrowserSession(accountId, restoredId, through, REASON));
            }
            case "MCP_GRANT" -> {
                UUID grant = Objects.requireNonNull(credential);
                handoffs.consumeForGrant(grant, through);
                grants.revokeIfOpen(grant, through);
                grants.findSessionId(grant).ifPresent(session -> endSession(session, through));
            }
            default -> throw new IllegalArgumentException("Unknown session revocation target");
        }
    }

    /**
     * Only credentials issued at or before the revocation: the restored database can hold one issued after it, when the
     * revocation committed after the recovery point.
     */
    private void revokeAccount(
            long accountId, Instant through, @Nullable UUID keepTokenId, @Nullable UUID keepSessionId) {
        Timestamp at = Timestamp.from(through);
        jdbc.update("""
                UPDATE client_sign_in_handoff SET consumed_at = ?
                WHERE account_id = ? AND consumed_at IS NULL AND created_at <= ?
                """, at, accountId, at);
        for (var contributor : contributors) contributor.revokeAll(accountId, through);
        jdbc.update("""
                UPDATE mcp_client_grant SET status = 'REVOKED', ended_at = ?
                WHERE account_id = ? AND status IN ('PENDING', 'APPROVED', 'ACTIVE') AND created_at <= ?
                  AND (CAST(? AS uuid) IS NULL OR client_session_id IS NULL OR client_session_id <> ?)
                """, at, accountId, at, keepSessionId, keepSessionId);
        jdbc.update("""
                UPDATE client_session SET revoked_at = ?, revoked_reason = ?
                WHERE account_id = ? AND revoked_at IS NULL AND created_at <= ?
                  AND (CAST(? AS uuid) IS NULL OR id <> ?)
                """, at, REASON.name(), accountId, at, keepSessionId, keepSessionId);
        jdbc.update("""
                UPDATE issued_jwt SET revoked_at = ?, revoked_reason = ?
                WHERE account_id = ? AND revoked_at IS NULL AND issued_at <= ?
                  AND (CAST(? AS uuid) IS NULL OR jti <> ?)
                  AND (CAST(? AS uuid) IS NULL OR session_id IS NULL OR session_id <> ?)
                """, at, REASON.name(), accountId, at, keepTokenId, keepTokenId, keepSessionId, keepSessionId);
    }

    private void endSession(UUID session, Instant through) {
        sessions.end(session, through, REASON);
        tokens.revokeSession(session, through, REASON);
        grants.revokeBySession(session, through);
    }

    @Override
    @Transactional
    public void turnOffLoginProviderAgain(long loginProviderId, Instant through) {
        for (long accountId : loginProviders.turnOffAgain(loginProviderId)) {
            revokeAccount(accountId, through, null, null);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasSignInProvider() {
        return loginProviders.canSignSomeoneIn();
    }

    @Override
    @Transactional
    public void withdrawConsentAgain(long accountId, Instant withdrawnAt) {
        Timestamp at = Timestamp.from(withdrawnAt);
        jdbc.update("""
                INSERT INTO consent_decision
                    (account_id, purpose, granted, mechanism, notice_version, occurred_at, research_organization)
                SELECT d.account_id, d.purpose, false, d.mechanism, d.notice_version, ?, d.research_organization
                FROM consent_decision d
                WHERE d.id = (
                    SELECT id FROM consent_decision
                    WHERE account_id = ? AND purpose = 'RESEARCH_PARTICIPATION'
                    ORDER BY occurred_at DESC, id DESC LIMIT 1)
                  AND d.granted AND d.occurred_at <= ?
                """, at, accountId, at);
    }

    @Override
    @Transactional
    public void narrowAiChoiceAgain(
            long accountId, List<Long> reached, String choice, Instant decidedAt, @Nullable String wording) {
        Timestamp at = Timestamp.from(decidedAt);
        var person = new SqlArrayValue("bigint", reached.toArray());
        // Also an unclaimed account: the backup can be older than the person's first sign-in. An erased one keeps none.
        jdbc.update("""
                UPDATE account SET ai_choice = ?, ai_choice_at = ?, ai_choice_wording = ?, ai_personal_scope_at = NULL
                WHERE id = ANY(?) AND status <> 'DELETED' AND (ai_choice_at IS NULL OR ai_choice_at < ?)
                  AND (? = 'NO_AI' OR ai_choice IS NULL OR ai_choice = 'CLOUD')
                  AND (id = ? OR NOT EXISTS (SELECT 1 FROM account later
                      WHERE later.id = ANY(?) AND later.status <> 'DELETED' AND later.ai_choice_at > ?))
                """, choice, at, wording, person, at, choice, accountId, person, at);
    }

    @Override
    @Transactional
    public void withdrawPersonalAiScopes() {
        jdbc.update("UPDATE account SET ai_personal_scope_at = NULL WHERE ai_personal_scope_at IS NOT NULL");
    }
}
