package de.tum.cit.aet.hephaestus.core.auth;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.audit.AuditAccounts;
import de.tum.cit.aet.hephaestus.core.auth.audit.AccountAuditExport;
import de.tum.cit.aet.hephaestus.core.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.core.auth.audit.AuthEventLogger;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.core.auth.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.core.privacy.ErasureTokens;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredAccounts;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The account facts that an erasure recovery reapplies after a restore: blocks, revocations, withdrawals. */
class AccountRecoveryAdapterIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private RestoredAccounts restored;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IssuedJwtRepository tokens;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldReadAndRevokeOnlyTheSelectedAccountThroughTheRepositoryContracts(
            @Autowired AuditAccounts actors,
            @Autowired AccountAuditExport audit,
            @Autowired AuthEventLogger logger,
            @Autowired ErasureTokens revocations,
            @Autowired PlatformTransactionManager transactions) {
        long owner = account("Export owner");
        long other = account("Other account");
        var selected = token(owner, Instant.now());
        var untouched = token(other, Instant.now());
        assertThat(logger.event(AuthEvent.EventType.LOGIN, AuthEvent.Result.SUCCESS)
                        .account(owner)
                        .record())
                .isTrue();
        assertThat(logger.event(AuthEvent.EventType.LOGOUT, AuthEvent.Result.SUCCESS)
                        .account(other)
                        .record())
                .isTrue();

        var identities = actors.auditIdentities(Set.of(owner));
        assertThat(identities).containsOnlyKeys(owner);
        assertThat(Objects.requireNonNull(identities.get(owner)).displayName()).isEqualTo("Export owner");
        assertThat(audit.portableEvents(owner, Instant.EPOCH))
                .extracting(AccountAuditExport.Entry::eventType)
                .containsExactly("LOGIN");

        new TransactionTemplate(transactions).executeWithoutResult(status -> revocations.revokeForErasure(owner));
        assertThat(tokenRevokedAt(selected)).isNotNull();
        assertThat(tokenRevokedAt(untouched)).isNull();
    }

    @Test
    void shouldBlockTheLastAdminAgainAndLeaveAnAccountThatIsNoLongerActive() {
        var admin = new Account("Restored last admin");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        long deleting = account("Restored deleting account");
        jdbc.update("UPDATE account SET status = 'DELETING' WHERE id = ?", deleting);

        restored.blockAgain(adminId);
        restored.blockAgain(deleting);
        restored.blockAgain(adminId);

        assertThat(status(adminId))
                .as("the restore lost the block, not the decision: no last-admin check")
                .isEqualTo("BLOCKED");
        assertThat(status(deleting)).isEqualTo("DELETING");
    }

    @Test
    void shouldRevokeAgainOnlyWhatTheAccountRevocationEnded() {
        long account = account("Restored session owner");
        Instant through = Instant.now().minus(Duration.ofHours(1)).truncatedTo(ChronoUnit.MICROS);
        UUID before = token(account, through.minus(Duration.ofMinutes(10)));
        UUID kept = token(account, through.minus(Duration.ofMinutes(5)));
        UUID after = token(account, through.plus(Duration.ofMinutes(10)));
        UUID earlierSession = session(account, through.minus(Duration.ofMinutes(10)));
        UUID laterSession = session(account, through.plus(Duration.ofMinutes(10)));

        restored.revokeAgain(account, through, "ACCOUNT", null, kept, null);
        restored.revokeAgain(account, through, "ACCOUNT", null, kept, null);

        assertThat(tokenRevokedAt(before)).isEqualTo(through);
        assertThat(tokenRevokedAt(kept))
                .as("the token that the revocation kept")
                .isNull();
        assertThat(tokenRevokedAt(after))
                .as("a token issued after the revocation, which committed after the recovery point")
                .isNull();
        assertThat(sessionRevokedAt(earlierSession)).isEqualTo(through);
        assertThat(sessionRevokedAt(laterSession)).isNull();
    }

    @Test
    void shouldKeepTheSessionThatAnAccountRevocationKept() {
        long account = account("Restored signed-out-elsewhere owner");
        Instant through = Instant.now().minus(Duration.ofHours(1)).truncatedTo(ChronoUnit.MICROS);
        UUID kept = session(account, through.minus(Duration.ofMinutes(10)));
        UUID other = session(account, through.minus(Duration.ofMinutes(10)));

        restored.revokeAgain(account, through, "ACCOUNT", null, null, kept);

        assertThat(sessionRevokedAt(kept))
                .as("the session that signed out everywhere else")
                .isNull();
        assertThat(sessionRevokedAt(other)).isEqualTo(through);
    }

    @Test
    void shouldRevokeAgainTheOneSessionOrTokenThatTheRevocationNamed() {
        long account = account("Restored device owner");
        Instant through = Instant.now().minus(Duration.ofHours(1)).truncatedTo(ChronoUnit.MICROS);
        UUID token = token(account, through.minus(Duration.ofMinutes(10)));
        UUID otherToken = token(account, through.minus(Duration.ofMinutes(10)));
        UUID session = session(account, through.minus(Duration.ofMinutes(10)));
        UUID otherSession = session(account, through.minus(Duration.ofMinutes(10)));

        restored.revokeAgain(account, through, "TOKEN", token, null, null);
        restored.revokeAgain(account, through, "SESSION", session, null, null);

        assertThat(tokenRevokedAt(token)).isEqualTo(through);
        assertThat(tokenRevokedAt(otherToken)).isNull();
        assertThat(sessionRevokedAt(session)).isEqualTo(through);
        assertThat(sessionRevokedAt(otherSession)).isNull();
    }

    @Test
    void shouldRevokeAgainEveryTokenOfTheBrowserSessionThatTheRevocationNamed() {
        long account = account("Restored browser owner");
        Instant through = Instant.now().minus(Duration.ofHours(1)).truncatedTo(ChronoUnit.MICROS);
        UUID signIn = browserToken(account, through.minus(Duration.ofMinutes(20)), null);
        UUID successor = browserToken(account, through.minus(Duration.ofMinutes(10)), signIn);
        UUID otherBrowser = browserToken(account, through.minus(Duration.ofMinutes(10)), null);

        restored.revokeAgain(account, through, "BROWSER_SESSION", signIn, null, null);

        assertThat(tokenRevokedAt(signIn)).isEqualTo(through);
        assertThat(tokenRevokedAt(successor)).isEqualTo(through);
        assertThat(tokenRevokedAt(otherBrowser)).isNull();
    }

    @Test
    void shouldRevokeAgainABrowserSessionWhoseBackupKeptAnAncestorThatTheLiveCleanupRemoved() {
        long account = account("Restored browser owner with an older backup");
        Instant through = Instant.now().minus(Duration.ofHours(1)).truncatedTo(ChronoUnit.MICROS);
        // Live, the cleanup removed the sign-in before the migration, so the journal names the successor's jti.
        UUID signIn = browserToken(account, through.minus(Duration.ofMinutes(30)), null);
        UUID named = browserToken(account, through.minus(Duration.ofMinutes(20)), signIn);
        UUID latest = browserToken(account, through.minus(Duration.ofMinutes(10)), named);
        // The backup still holds the sign-in, so its backfill gave the whole chain the sign-in's id.
        assertThat(jdbc.queryForObject("SELECT browser_session_id FROM issued_jwt WHERE jti = ?", UUID.class, latest))
                .isEqualTo(signIn);

        restored.revokeAgain(account, through, "BROWSER_SESSION", named, null, null);

        assertThat(tokenRevokedAt(signIn)).isEqualTo(through);
        assertThat(tokenRevokedAt(named)).isEqualTo(through);
        assertThat(tokenRevokedAt(latest)).isEqualTo(through);
    }

    @Test
    void shouldWithdrawResearchParticipationAgainUnlessThePersonGrantedItLater() {
        Instant withdrawnAt = Instant.now().minus(Duration.ofHours(1)).truncatedTo(ChronoUnit.MICROS);
        long withdrawn = account("Restored withdrawn participant");
        grant(withdrawn, withdrawnAt.minus(Duration.ofDays(1)));
        long regranted = account("Restored participant who answered again");
        grant(regranted, withdrawnAt.plus(Duration.ofMinutes(5)));

        restored.withdrawConsentAgain(withdrawn, withdrawnAt);
        restored.withdrawConsentAgain(withdrawn, withdrawnAt);
        restored.withdrawConsentAgain(regranted, withdrawnAt);

        assertThat(decisions(withdrawn)).containsExactly("false", "true");
        assertThat(decisions(regranted))
                .as("a grant after the withdrawal is the person's later answer")
                .containsExactly("true");
    }

    private long account(String name) {
        return Objects.requireNonNull(accounts.saveAndFlush(new Account(name)).getId());
    }

    private String status(long account) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT status FROM account WHERE id = ?", String.class, account));
    }

    private UUID token(long account, Instant issuedAt) {
        UUID jti = UUID.randomUUID();
        tokens.saveAndFlush(new IssuedJwt(jti, account, issuedAt, Instant.now().plus(Duration.ofHours(1))));
        return jti;
    }

    /** A browser token that succeeds {@code predecessor}, or starts a new browser session when it is null. */
    private UUID browserToken(long account, Instant issuedAt, @Nullable UUID predecessor) {
        UUID jti = UUID.randomUUID();
        IssuedJwt row = new IssuedJwt(jti, account, issuedAt, Instant.now().plus(Duration.ofHours(1)));
        row.setPredecessorJti(predecessor);
        tokens.saveAndFlush(row);
        return jti;
    }

    private UUID session(long account, Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO client_session(id,account_id,client_kind,client_id,session_expires_at,auth_time,created_at)
                VALUES (?,?,'BROWSER_EXTENSION','recovery-client',CURRENT_TIMESTAMP+INTERVAL '1 hour',?,?)
                """, id, account, Timestamp.from(createdAt), Timestamp.from(createdAt));
        return id;
    }

    private @Nullable Instant tokenRevokedAt(UUID jti) {
        return revokedAt("SELECT revoked_at FROM issued_jwt WHERE jti = ?", jti);
    }

    private @Nullable Instant sessionRevokedAt(UUID id) {
        return revokedAt("SELECT revoked_at FROM client_session WHERE id = ?", id);
    }

    private @Nullable Instant revokedAt(String query, UUID id) {
        List<@Nullable Timestamp> revoked = jdbc.queryForList(query, Timestamp.class, id);
        Timestamp at = revoked.getFirst();
        return at == null ? null : at.toInstant();
    }

    private void grant(long account, Instant at) {
        jdbc.update("""
                INSERT INTO consent_decision
                    (account_id, purpose, granted, mechanism, notice_version, research_organization, occurred_at)
                VALUES (?, 'RESEARCH_PARTICIPATION', true, 'ACCOUNT_SETTINGS', 'recovery-test', 'Recovery study', ?)
                """, account, Timestamp.from(at));
    }

    private List<@Nullable String> decisions(long account) {
        return jdbc.queryForList("""
                SELECT granted::text FROM consent_decision WHERE account_id = ? AND purpose = 'RESEARCH_PARTICIPATION'
                ORDER BY occurred_at DESC, id DESC
                """, String.class, account);
    }
}
