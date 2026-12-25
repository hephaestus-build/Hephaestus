package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.notification.ProductFeedbackEmailRequested;
import de.tum.cit.aet.hephaestus.delivery.notification.ProductFeedbackEmailRequested.Kind;
import de.tum.cit.aet.hephaestus.delivery.notification.email.CapturingJavaMailSender;
import de.tum.cit.aet.hephaestus.delivery.notification.preferences.NotificationSubscriptionService;
import de.tum.cit.aet.hephaestus.delivery.notification.preferences.UpdateNotificationPreferencesDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FeedbackDTOs.FeedbackRequestDTO;
import de.tum.cit.aet.hephaestus.operations.settings.InstanceSettingsService;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayOutputStream;
import java.net.ConnectException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A report emails the administrators while no destination is configured. Each test looks at the mail of its accounts. */
@ResourceLock(ActionTestSupport.INSTANCE)
@ResourceLock(AbstractProductFeedbackFilingIntegrationTest.DESTINATION)
class ProductFeedbackEmailIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private FeedbackService feedbackService;

    @Autowired
    private ProductFeedbackRepository feedback;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private NotificationSubscriptionService subscriptions;

    @Autowired
    private CapturingJavaMailSender mail;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private InstanceSettingsService settings;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEventPublisher events;

    private final List<Account> createdAccounts = new ArrayList<>();

    /**
     * The destination is one row for the whole instance that another class may have saved, so each test starts without
     * one. Another class can also leave Silent Mode engaged, and it withholds every email.
     */
    @BeforeEach
    void startWithoutADestination() {
        jdbc.update("DELETE FROM product_feedback_destination");
        var current = settings.get();
        if (current.isSilentModeEngaged())
            settings.updateSilentMode(
                    false, null, null, EntityTagPrecondition.parse("\"" + current.getVersion() + "\""));
    }

    @AfterEach
    void restoreState() {
        mail.failWith(null);
        for (Account account : createdAccounts) {
            subscribed(account, false);
        }
    }

    @Test
    void shouldNotifyOnlySubscribedActiveVerifiedAdministratorsWithoutCopyingFeedbackContent() throws Exception {
        Account first = account(Account.AppRole.APP_ADMIN, Account.Status.ACTIVE, true, true);
        Account second = account(Account.AppRole.APP_ADMIN, Account.Status.ACTIVE, true, true);
        account(Account.AppRole.USER, Account.Status.ACTIVE, true, true);
        account(Account.AppRole.APP_ADMIN, Account.Status.BLOCKED, true, true);
        account(Account.AppRole.APP_ADMIN, Account.Status.DELETING, true, true);
        account(Account.AppRole.APP_ADMIN, Account.Status.DELETED, true, true);
        account(Account.AppRole.APP_ADMIN, Account.Status.ACTIVE, false, true);
        account(Account.AppRole.APP_ADMIN, Account.Status.ACTIVE, true, false);

        ProductFeedback item = submit(first);
        ActionTestSupport.drain(executor, jdbc, null);

        assertThat(received())
                .extracting(ProductFeedbackEmailIntegrationTest::recipient)
                .containsExactlyInAnyOrder(first.getPrimaryEmail(), second.getPrimaryEmail());
        for (MimeMessage message : received()) {
            assertThat(message.getSubject()).isEqualTo("New bug report in Hephaestus");
            assertThat(message.getHeader("List-Unsubscribe"))
                    .singleElement()
                    .asString()
                    .contains("/notifications/unsubscribe/");
            var bytes = new ByteArrayOutputStream();
            message.writeTo(bytes);
            assertThat(bytes.toString(StandardCharsets.UTF_8))
                    .contains("/admin/feedback")
                    .doesNotContain("private-feedback-content");
        }
        assertThat(publications(item.getId())).isEmpty();
    }

    @Test
    void shouldRollBackFeedbackAndEveryRecipientPublicationTogether() {
        Account admin = account(Account.AppRole.APP_ADMIN, Account.Status.ACTIVE, true, true);
        UUID id = new TransactionTemplate(transactionManager).execute(status -> {
            ProductFeedback item = submit(admin);
            status.setRollbackOnly();
            return item.getId();
        });

        assertThat(id).isNotNull();
        assertThat(feedback.existsById(id)).isFalse();
        assertThat(publications(id)).isEmpty();
        ActionTestSupport.drain(executor, jdbc, null);
        assertThat(received()).isEmpty();
    }

    @Test
    void shouldRetryEachRecipientWithoutResendingOneTheRelayAccepted() {
        Account first = account(Account.AppRole.APP_ADMIN, Account.Status.ACTIVE, true, true);
        Account second = account(Account.AppRole.APP_ADMIN, Account.Status.ACTIVE, true, true);
        mail.failWith(relayDown());
        ProductFeedback item = submit(first);
        ActionTestSupport.drain(executor, jdbc, null);
        assertThat(publications(item.getId())).as("the outbox owns the retry").isEmpty();
        assertThat(received()).isEmpty();
        mail.failWith(null);

        ActionTestSupport.drain(executor, jdbc, null);
        ActionTestSupport.drain(executor, jdbc, null);

        assertThat(received())
                .extracting(ProductFeedbackEmailIntegrationTest::recipient)
                .containsExactlyInAnyOrder(first.getPrimaryEmail(), second.getPrimaryEmail());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "unsubscribed",
                "resubscribed",
                "demoted",
                "suspended",
                "deleting",
                "deleted",
                "unverified",
                "source-erased"
            })
    void shouldRecheckEligibilityBeforeRetrying(String change) {
        Account admin = account(Account.AppRole.APP_ADMIN, Account.Status.ACTIVE, true, true);
        mail.failWith(relayDown());
        ProductFeedback item = submit(admin);
        ActionTestSupport.drain(executor, jdbc, null);
        switch (change) {
            case "unsubscribed" -> subscribed(admin, false);
            case "resubscribed" -> {
                subscribed(admin, false);
                subscribed(admin, true);
            }
            case "demoted" -> admin.setAppRole(Account.AppRole.USER);
            case "suspended" -> admin.block();
            case "deleting" -> admin.startDeletion(Instant.now());
            case "deleted" -> {
                admin.startDeletion(Instant.now());
                admin.markDeleted();
            }
            case "unverified" -> admin.setPrimaryEmailVerifiedAt(null);
            case "source-erased" -> feedback.deleteById(item.getId());
            default -> throw new IllegalArgumentException(change);
        }
        accounts.save(admin);
        mail.failWith(null);

        ActionTestSupport.drain(executor, jdbc, null);

        assertThat(received()).isEmpty();
        assertThat(publications(item.getId())).isEmpty();
    }

    @Test
    void shouldCompleteAnExpiredPublicationWithoutSending() {
        Account admin = account(Account.AppRole.APP_ADMIN, Account.Status.ACTIVE, true, false);
        ProductFeedback item = submit(admin);
        subscribed(admin, true);

        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> events.publishEvent(new ProductFeedbackEmailRequested(
                        item.getId(),
                        Objects.requireNonNull(admin.getId()),
                        Instant.EPOCH,
                        Instant.EPOCH,
                        Kind.BUG,
                        null)));
        ActionTestSupport.drain(executor, jdbc, null);

        assertThat(received()).isEmpty();
        assertThat(publications(item.getId())).isEmpty();
    }

    private ProductFeedback submit(Account author) {
        var receipt = feedbackService.add(
                new FeedbackRequestDTO(ProductFeedback.Kind.BUG, "private-feedback-content", "/private/page", null),
                Objects.requireNonNull(author.getId()),
                null,
                false);
        assertThat(receipt.route()).isEqualTo(FilingDTOs.ReportRoute.ADMINS);
        return feedback.findById(receipt.id()).orElseThrow();
    }

    private Account account(Account.AppRole role, Account.Status status, boolean verified, boolean enabled) {
        Account account = new Account("Notification test");
        account.setPrimaryEmail(UUID.randomUUID() + "@hephaestus.test");
        account.setPrimaryEmailVerifiedAt(Instant.now());
        account.setAppRole(Account.AppRole.APP_ADMIN);
        account = accounts.save(account);
        subscribed(account, enabled);
        account.setPrimaryEmailVerifiedAt(verified ? Instant.now() : null);
        account.setAppRole(role);
        AccountFixtures.moveTo(account, status);
        account = accounts.save(account);
        createdAccounts.add(account);
        return account;
    }

    private void subscribed(Account account, boolean enabled) {
        long id = Objects.requireNonNull(account.getId());
        var current = subscriptions.get(id);
        subscriptions.update(
                id,
                new UpdateNotificationPreferencesDTO(enabled, false, null),
                EntityTagPrecondition.parse(current.etag()),
                true);
    }

    private List<UUID> publications(UUID feedbackId) {
        return jdbc
                .queryForList(
                        "SELECT id FROM event_publication WHERE event_type = ? AND serialized_event LIKE ?",
                        UUID.class,
                        ProductFeedbackEmailRequested.class.getName(),
                        "%" + feedbackId + "%")
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    /** JavaMailSenderImpl's connection failure: the cause, and every message's failure. */
    private static MailSendException relayDown() {
        var refused = new MessagingException("connect", new ConnectException("refused"));
        return new MailSendException("Mail server connection failed", refused, Map.of("message", refused));
    }

    /** The messages to the accounts of the test. */
    private List<MimeMessage> received() {
        var own = createdAccounts.stream().map(Account::getPrimaryEmail).toList();
        return mail.sent().stream()
                .filter(message -> own.contains(recipient(message)))
                .toList();
    }

    private static String recipient(MimeMessage message) {
        try {
            return ((InternetAddress) message.getRecipients(Message.RecipientType.TO)[0]).getAddress();
        } catch (MessagingException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
