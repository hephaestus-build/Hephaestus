package de.tum.cit.aet.hephaestus.operations.settings;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountPurger;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The notice that a restore leaves for the people who existed before it (#4968 case table rows 48, 49 and 51). The
 * rows are the instance's {@code restored_at} and the account's {@code restore_notice_dismissed_at}.
 */
class RestoreNoticeIntegrationTest extends RealAuthIntegrationTest {
    private static final String NOTICE = "/user/restore-notice";

    @Autowired
    private WebTestClient client;

    @Autowired
    private RestoreNotices notices;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private HephaestusJwtIssuer issuer;

    @Autowired
    private AccountPurger purger;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void clearRestore() {
        jdbc.update("""
            INSERT INTO instance_settings (id) VALUES (1)
            ON CONFLICT (id) DO UPDATE SET restored_at = NULL, restore_point = NULL
            """);
    }

    @Test
    void shouldAnswerNoContentWhenTheInstanceWasNeverRestored() {
        client.get()
                .uri(NOTICE)
                .headers(headers -> headers.setBearerAuth(token(signup())))
                .exchange()
                .expectStatus()
                .isNoContent();
    }

    /** Row 48: the person sees the notice until they dismiss it, and the dismissal holds on every device. */
    @Test
    void shouldShowTheNoticeToAPersonWhoExistedBeforeTheRestoreUntilTheyDismissIt() {
        long account = signup();
        Instant restoredAt = restore();
        String phone = token(account);
        String laptop = token(account);

        assertThat(read(phone)).isEqualTo(new RestoreNoticeDTO(restoredAt, restorePoint(), false));
        assertThat(read(laptop).dismissed()).isFalse();

        assertThat(dismiss(phone, restoredAt).dismissed()).isTrue();

        assertThat(read(laptop).dismissed()).isTrue();
        assertThat(read(phone).dismissed()).isTrue();
    }

    @Test
    void shouldKeepTheDismissalWhenItIsSentAgain() {
        long account = signup();
        Instant restoredAt = restore();
        String token = token(account);

        dismiss(token, restoredAt);
        dismiss(token, restoredAt);

        assertThat(read(token).dismissed()).isTrue();
        assertThat(accounts.findById(account).orElseThrow().getRestoreNoticeDismissedAt())
                .isEqualTo(restoredAt);
    }

    /** A client that saw an earlier restore cannot hide the notice of a newer one. */
    @Test
    void shouldNotDismissTheNoticeOfALaterRestoreWithTheTimeOfAnEarlierOne() {
        long account = signup();
        Instant earlier = restore();
        String token = token(account);
        dismiss(token, earlier);
        Instant later = restoreAgain();

        assertThat(read(token)).isEqualTo(new RestoreNoticeDTO(later, restorePoint(), false));
        assertThat(dismiss(token, earlier).dismissed()).isFalse();
        assertThat(dismiss(token, later).dismissed()).isTrue();
        // An old tab sends the earlier time again: the dismissal of the later notice stays.
        assertThat(dismiss(token, earlier).dismissed()).isTrue();
    }

    /** Row 49: an account created after the restore lost nothing to it. */
    @Test
    void shouldShowNoNoticeToAnAccountCreatedAfterTheRestore() {
        restoreAt(Instant.now().minusSeconds(1).truncatedTo(ChronoUnit.MILLIS));
        String token = token(signup());

        client.get()
                .uri(NOTICE)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isNoContent();
    }

    /** Row 51: the purge of an erased account clears the dismissal. */
    @Test
    void shouldClearTheDismissalWhenTheAccountIsErased() {
        long account = signup();
        Instant restoredAt = restore();
        dismiss(token(account), restoredAt);
        assertThat(accounts.findById(account).orElseThrow().getRestoreNoticeDismissedAt())
                .isEqualTo(restoredAt);

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            accounts.findById(account).orElseThrow().startDeletion(Instant.now());
            purger.purgeInCurrentTransaction(account);
        });

        assertThat(accounts.findById(account).orElseThrow().getRestoreNoticeDismissedAt())
                .isNull();
    }

    /** A dismissal that arrives while the account is erased, or after it, leaves nothing in the account. */
    @Test
    void shouldRecordNoDismissalInAnAccountThatIsBeingErasedOrIsErased() {
        long account = signup();
        Instant restoredAt = restore();
        var transaction = new TransactionTemplate(transactions);

        transaction.executeWithoutResult(
                status -> accounts.findById(account).orElseThrow().startDeletion(Instant.now()));
        notices.dismiss(account, restoredAt);
        assertThat(accounts.findById(account).orElseThrow().getRestoreNoticeDismissedAt())
                .isNull();

        transaction.executeWithoutResult(status -> purger.purgeInCurrentTransaction(account));
        notices.dismiss(account, restoredAt);
        assertThat(accounts.findById(account).orElseThrow().getRestoreNoticeDismissedAt())
                .isNull();
    }

    private RestoreNoticeDTO read(String token) {
        return Objects.requireNonNull(client.get()
                .uri(NOTICE)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(RestoreNoticeDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private RestoreNoticeDTO dismiss(String token, Instant restoredAt) {
        return Objects.requireNonNull(client.put()
                .uri(NOTICE)
                .headers(headers -> headers.setBearerAuth(token))
                .bodyValue(new DismissRestoreNoticeRequestDTO(restoredAt))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(RestoreNoticeDTO.class)
                .returnResult()
                .getResponseBody());
    }

    /** A restore after every account that the test created: the next millisecond, as the database stores it. */
    private Instant restore() {
        return restoreAt(Instant.now().plusMillis(1).truncatedTo(ChronoUnit.MILLIS));
    }

    /** What the recovery records: the time of the restore, and the time of the backup. */
    private Instant restoreAt(Instant restoredAt) {
        jdbc.update("""
                INSERT INTO instance_settings(id, restored_at, restore_point) VALUES (1, ?, ?)
                ON CONFLICT (id) DO UPDATE SET restored_at = EXCLUDED.restored_at, restore_point = EXCLUDED.restore_point
                """, Timestamp.from(restoredAt), Timestamp.from(Instant.parse("2026-01-01T00:00:00Z")));
        return restoredAtFromDatabase();
    }

    private Instant restoreAgain() {
        jdbc.update("UPDATE instance_settings SET restored_at = restored_at + interval '1 second' WHERE id = 1");
        return restoredAtFromDatabase();
    }

    private Instant restoredAtFromDatabase() {
        return Objects.requireNonNull(
                        jdbc.queryForObject("SELECT restored_at FROM instance_settings WHERE id = 1", Timestamp.class))
                .toInstant();
    }

    private static Instant restorePoint() {
        return Instant.parse("2026-01-01T00:00:00Z").truncatedTo(ChronoUnit.MICROS);
    }

    private long signup() {
        return Objects.requireNonNull(
                accounts.save(new Account("Restore notice developer")).getId());
    }

    private String token(long account) {
        return issuer.issue(account, TokenConstraints.session(null, Instant.now()), null)
                .value();
    }
}
