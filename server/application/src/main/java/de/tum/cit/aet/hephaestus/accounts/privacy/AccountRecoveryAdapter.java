package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpClientGrantRepository;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.LoginProviderService;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.AccountSessionRevocationContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredAccounts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The writes of a block, a deleted login provider, a consent withdrawal and an AI choice, without their journal facts,
 * and the end of every restored session and passkey.
 */
@Service
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("A restore recovery reapplies account-wide facts, which span every workspace")
class AccountRecoveryAdapter implements RestoredAccounts {

    private static final String REASON = IssuedJwt.RevokedReason.ADMIN_REVOKE.name();

    private final JdbcTemplate jdbc;
    private final OwnerScope owners;
    private final TransactionTemplate transactions;
    private final McpClientGrantRepository grants;
    private final List<AccountSessionRevocationContributor> contributors;
    private final LoginProviderService loginProviders;

    @Override
    @Transactional
    public void blockAgain(long accountId) {
        jdbc.update(
                "UPDATE account SET status = 'BLOCKED' WHERE id = ? AND status IN ('ACTIVE', 'UNCLAIMED')", accountId);
    }

    /** One transaction for each account, in every state: a blocked account can be active again later. */
    @Override
    public void signEveryoneOut() {
        Instant now = Instant.now();
        // Only a transaction binds the organization, and the row policy refuses an unbound read.
        var everyone = Objects.requireNonNull(
                transactions.execute(_ -> jdbc.queryForList("SELECT id FROM account ORDER BY id", Long.class)));
        for (long accountId : everyone) transactions.executeWithoutResult(_ -> signOut(accountId, now));
        // A started sign-in with a passkey does not know its account yet.
        transactions.executeWithoutResult(_ -> jdbc.update("DELETE FROM passkey_challenge WHERE account_id IS NULL"));
    }

    private void signOut(long accountId, Instant now) {
        owners.ofJob(accountId);
        Timestamp at = Timestamp.from(now);
        jdbc.update(
                "UPDATE client_sign_in_handoff SET consumed_at = ? WHERE account_id = ? AND consumed_at IS NULL",
                at,
                accountId);
        for (var contributor : contributors) contributor.revokeAll(accountId, now);
        grants.revokeAllForAccount(accountId, now);
        for (String table : List.of("client_session", "issued_jwt"))
            jdbc.update(
                    "UPDATE " + table
                            + " SET revoked_at = ?, revoked_reason = ? WHERE account_id = ? AND revoked_at IS NULL",
                    at,
                    REASON,
                    accountId);
        for (String table : List.of("passkey_challenge", "passkey_recovery_code", "passkey_credential"))
            jdbc.update("DELETE FROM " + table + " WHERE account_id = ?", accountId);
    }

    @Override
    @Transactional
    public void turnOffLoginProviderAgain(long loginProviderId) {
        loginProviders.turnOffAgain(loginProviderId);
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
