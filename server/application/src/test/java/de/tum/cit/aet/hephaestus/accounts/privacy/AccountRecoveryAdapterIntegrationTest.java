package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.signin.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditAccounts;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditExport;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredAccounts;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The account facts that an erasure recovery reapplies after a restore: blocks and withdrawals. */
class AccountRecoveryAdapterIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private RestoredAccounts restored;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Test
    void shouldReadOnlyTheSelectedAccountThroughTheRepositoryContracts(
            @Autowired AuditAccounts actors, @Autowired AuthEventRepository audit, @Autowired AuthEventLogger logger) {
        long owner = account("Export owner");
        long other = account("Other account");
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
                .extracting(AuditExport.Entry::eventType)
                .containsExactly("LOGIN");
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
