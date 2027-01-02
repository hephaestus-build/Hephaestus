package de.tum.cit.aet.hephaestus.notifications;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.event.AccountSecurityChangedEvent;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.actions.outbox.RestoreBarrierReport;
import de.tum.cit.aet.hephaestus.context.actions.outbox.RestoreCheckStore;
import de.tum.cit.aet.hephaestus.notifications.delivery.AccountSecurityEmailListener;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.CapturingJavaMailSender;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.CapturingMailTestConfiguration;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.RestoreRows;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Import(CapturingMailTestConfiguration.class)
@TestPropertySource(properties = "hephaestus.email.from=noreply@hephaestus.test")
class AccountSecurityEmailIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private AccountRepository repository;

    @Autowired
    private CapturingJavaMailSender sender;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private RestoreBarrierReport report;

    @Autowired
    private RestoreCheckStore checks;

    @Test
    @UnboundEntryPoint
    void shouldReleaseEachQueuedSecurityNoticeOnceEvenAfterADay() throws Exception {
        var caller = fixtureSql.first().bind();
        Account admin = new Account("Recovery admin");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        long actor =
                Objects.requireNonNull(caller.call(() -> repository.save(admin)).getId());
        Account account = caller.call(() -> account(Account.Status.ACTIVE));
        long id = Objects.requireNonNull(account.getId());
        Instant occurred = Instant.parse("2026-01-02T03:04:05Z");
        RestoreRows.turnOn(fixtureSql);
        try {
            var before = caller.call(() -> report.read(actor, null, 1));
            caller.run(() -> {
                commit(new AccountSecurityChangedEvent(id, AccountSecurityChangedEvent.Kind.PASSKEY_CHANGED, occurred));
                commit(new AccountSecurityChangedEvent(id, AccountSecurityChangedEvent.Kind.IDENTITY_LINKED, occurred));
            });
            executor.runDue();
            assertThat(executor.awaitIdle(ActionExecutor.LEASE)).isTrue();
            assertThat(sender.sent()).noneMatch(m -> recipient(m).equals(account.getPrimaryEmail()));
            assertThat(caller.call(() -> report.read(actor, null, 1)).waitingSecurityEmails())
                    .isEqualTo(before.waitingSecurityEmails() + 2);
            assertThat(caller.call(() -> report.read(id, null, 1)).waitingSecurityEmails())
                    .isZero();
            assertThat(caller.call(() -> Objects.requireNonNull(fixtureRows.queryForObject(
                            "SELECT count(*) FROM agent_action WHERE kind='EMAIL' AND subject_account_id=? AND state='ADMITTED' AND lease_epoch=0",
                            Long.class,
                            id))))
                    .isEqualTo(2L);
            assertThat(caller.call(() -> checks.confirm(Objects.requireNonNull(before.heldSince()), () -> {})))
                    .isTrue();
            caller.run(() -> {
                ActionTestSupport.drain(executor, fixtureRows);
                ActionTestSupport.drain(executor, fixtureRows);
            });
            var messages = sender.sent().stream()
                    .filter(m -> recipient(m).equals(account.getPrimaryEmail()))
                    .toList();
            assertThat(messages).hasSize(2);
            for (MimeMessage message : messages) {
                Multipart mixed = (Multipart) message.getContent();
                Multipart bodies = (Multipart) mixed.getBodyPart(0).getContent();
                assertThat((String) bodies.getBodyPart(0).getContent()).contains(occurred.toString());
                assertThat((String) bodies.getBodyPart(1).getContent()).contains(occurred.toString());
            }
        } finally {
            RestoreRows.turnOff(fixtureSql);
        }
    }

    @Autowired
    private AccountSecurityEmailListener listener;

    @Test
    @UnboundEntryPoint
    void erasureCannotLockTheAccountUntilTheSecurityNoticeCommits() {
        // The publisher supplies its organization to the listener and to both transactions.
        fixtureSql.first().bind().run(this::checkAccountLock);
    }

    private void checkAccountLock() {
        long id = Objects.requireNonNull(account(Account.Status.ACTIVE).getId());
        var change =
                new AccountSecurityChangedEvent(id, AccountSecurityChangedEvent.Kind.PASSKEY_CHANGED, Instant.now());
        var erasure = new TransactionTemplate(transactions);
        erasure.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        // Keep the listener transaction open while a second connection tries to lock the same account.
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            AopTestUtils.<AccountSecurityEmailListener>getUltimateTargetObject(listener)
                    .on(change);
            erasure.executeWithoutResult(
                    other -> assertThat(lockableAccounts(id)).isEmpty());
            tx.setRollbackOnly();
        });
        erasure.executeWithoutResult(other -> assertThat(lockableAccounts(id)).containsExactly(id));
    }

    private List<Long> lockableAccounts(long id) {
        return fixtureRows
                .queryForList("SELECT id FROM account WHERE id = ? FOR UPDATE SKIP LOCKED", Long.class, id)
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    @Test
    void shouldNotifyOnceForACommittedChangeEvenWhenItIsPublishedTwice() throws MessagingException {
        Account account = account(Account.Status.ACTIVE);
        long id = Objects.requireNonNull(account.getId());
        var change =
                new AccountSecurityChangedEvent(id, AccountSecurityChangedEvent.Kind.PASSKEY_CHANGED, Instant.now());
        commit(change);
        commit(change);
        ActionTestSupport.drain(executor, fixtureRows);
        var messages = sender.sent().stream()
                .filter(m -> recipient(m).equals(account.getPrimaryEmail()))
                .toList();
        assertThat(messages).hasSize(1);
        assertThat(messages.getFirst().getSubject()).isEqualTo("Your Hephaestus account security settings changed");
        assertThat(messages.getFirst().getHeader("List-Unsubscribe")).isNull();
    }

    @Test
    void shouldSendNothingWhenTheChangeRollsBack() {
        Account account = account(Account.Status.ACTIVE);
        long id = Objects.requireNonNull(account.getId());
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            events.publishEvent(new AccountSecurityChangedEvent(
                    id, AccountSecurityChangedEvent.Kind.PASSKEY_CHANGED, Instant.now()));
            tx.setRollbackOnly();
        });
        ActionTestSupport.drain(executor, fixtureRows);
        assertThat(sender.sent()).noneMatch(m -> recipient(m).equals(account.getPrimaryEmail()));
    }

    @ParameterizedTest
    @EnumSource(
            value = Account.Status.class,
            names = {"BLOCKED", "DELETING", "DELETED"})
    void shouldWithholdSecurityNoticesForInactiveAccounts(Account.Status status) {
        Account account = account(status);
        long id = Objects.requireNonNull(account.getId());
        commit(new AccountSecurityChangedEvent(id, AccountSecurityChangedEvent.Kind.PASSKEY_CHANGED, Instant.now()));
        ActionTestSupport.drain(executor, fixtureRows);
        assertThat(sender.sent()).noneMatch(m -> recipient(m).equals(account.getPrimaryEmail()));
    }

    private void commit(AccountSecurityChangedEvent change) {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> events.publishEvent(change));
    }

    private Account account(Account.Status status) {
        Account account = AccountFixtures.withStatus("Security notice", status);
        account.setPrimaryEmail("security-" + UUID.randomUUID() + "@hephaestus.test");
        account.setPrimaryEmailVerifiedAt(Instant.now());
        return repository.save(account);
    }

    private static String recipient(MimeMessage message) {
        try {
            return ((InternetAddress) message.getRecipients(Message.RecipientType.TO)[0]).getAddress();
        } catch (MessagingException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
