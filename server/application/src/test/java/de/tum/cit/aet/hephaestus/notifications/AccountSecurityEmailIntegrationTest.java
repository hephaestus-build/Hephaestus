package de.tum.cit.aet.hephaestus.notifications;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.event.AccountSecurityChangedEvent;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.notifications.delivery.AccountSecurityEmailListener;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.CapturingJavaMailSender;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.CapturingMailTestConfiguration;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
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

    @BeforeEach
    void allowDelivery() {
        fixtureRows.update("DELETE FROM emergency_stop WHERE id = 1");
        SilentModeRows.turnOff(fixtureSql);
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
