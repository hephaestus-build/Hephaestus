package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.notifications.delivery.ProductFeedbackUpdateEmailRequested;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.CapturingJavaMailSender;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.CapturingMailTestConfiguration;
import de.tum.cit.aet.hephaestus.notifications.delivery.reports.ProductFeedbackUpdatedEvent;
import de.tum.cit.aet.hephaestus.notifications.delivery.reports.ProductFeedbackUpdatedEvent.Kind;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.NotificationSubscriptionKind;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.NotificationSubscriptionService;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.UpdateNotificationPreferencesDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FeedbackDTOs.FeedbackRequestDTO;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import java.net.ConnectException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Import(CapturingMailTestConfiguration.class)
@TestPropertySource(properties = "hephaestus.email.from=noreply@hephaestus.test")
class ProductFeedbackUpdateEmailIntegrationTest extends BaseIntegrationTest {
    private static final String ISSUE = "https://github.com/example/feedback/issues/23";

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private FeedbackService feedback;

    @Autowired
    private NotificationSubscriptionService subscriptions;

    @Autowired
    private CapturingJavaMailSender mail;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    /** Another class on this context can leave Silent Mode engaged, and it withholds every email. */
    @BeforeEach
    void releaseSilentMode() {
        SilentModeRows.turnOff(fixtureSql);
    }

    @AfterEach
    void restoreMailTransport() {
        mail.failWith(null);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void shouldNotifyReporterWithoutCopyingReportTextWhenSubscribed(Kind kind) throws Exception {
        Account reporter = reporter();
        UUID id = report(reporter);
        assertThat(subscriptions.get(accountId(reporter)).productFeedbackUpdates())
                .isTrue();

        publish(id, reporter, kind, false);

        MimeMessage message = sentTo(reporter).getFirst();
        String expected = switch (kind) {
            case FILED -> "Your product feedback is now an issue on GitHub";
            case PUBLISHED -> "A maintainer made your report public";
            case COMMENTED -> "A new comment on your issue";
            case CLOSED_COMPLETED -> "Your issue was closed as completed";
            case CLOSED_NOT_PLANNED -> "Your issue was closed as not planned";
            case DUPLICATE -> "Your issue was closed as a duplicate. Hephaestus now follows the original";
            case REOPENED -> "Your issue was reopened";
            case MADE_PRIVATE ->
                "Your issue moved to the private repository. Copies made while it was public can remain.";
        };
        assertThat(sentTo(reporter)).hasSize(1);
        assertThat(message.getSubject()).isEqualTo(expected);
        assertThat(message.getHeader("List-Unsubscribe"))
                .singleElement()
                .asString()
                .contains("/notifications/unsubscribe/");
        var mixed = (MimeMultipart) message.getContent();
        var alternatives = (MimeMultipart) mixed.getBodyPart(0).getContent();
        for (int i = 0; i < alternatives.getCount(); i++) {
            String body = alternatives.getBodyPart(i).getContent().toString();
            // A private issue's address never reaches the reporter's mailbox.
            assertThat(body)
                    .contains(expected, "/product-feedback", "Your product feedback")
                    .doesNotContain(ISSUE, "private-feedback-content", "a maintainer replied", "fixed");
            if (kind == Kind.FILED) assertThat(body).contains("The maintainers can see it");
        }
        assertThat(publications(id)).isEmpty();

        subscriptions.unsubscribe(subscriptions
                .unsubscribeToken(
                        accountId(reporter), NotificationSubscriptionKind.PRODUCT_FEEDBACK_UPDATES, Instant.now())
                .orElseThrow());
        publish(id, reporter, kind, true);

        assertThat(sentTo(reporter)).hasSize(1);
        assertThat(publications(id)).isEmpty();
    }

    @Test
    void shouldOmitThePrivateVisibilityNoteWhenTheIssueIsPublic() throws Exception {
        Account reporter = reporter();
        publish(report(reporter), reporter, Kind.FILED, true);

        assertThat(sentTo(reporter)).hasSize(1);
        var mixed = (MimeMultipart) sentTo(reporter).getFirst().getContent();
        var alternatives = (MimeMultipart) mixed.getBodyPart(0).getContent();
        for (int i = 0; i < alternatives.getCount(); i++) {
            assertThat(alternatives.getBodyPart(i).getContent().toString())
                    .contains(ISSUE)
                    .doesNotContain("The maintainers can see it");
        }
    }

    @Test
    void shouldRollBackDefaultSubscriptionAndDeliveryRequestWhenUpdateRollsBack() {
        Account reporter = reporter();
        UUID id = report(reporter);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            events.publishEvent(event(id, reporter, Kind.COMMENTED, true));
            status.setRollbackOnly();
        });

        assertThat(sentTo(reporter)).isEmpty();
        assertThat(publications(id)).isEmpty();
        assertThat(subscriptions.unsubscribeToken(
                        accountId(reporter), NotificationSubscriptionKind.PRODUCT_FEEDBACK_UPDATES, Instant.now()))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"retry", "unsubscribed", "resubscribed", "suspended", "unverified"})
    void shouldRecheckReporterAndSubscriptionWhenRetrying(String change) {
        Account reporter = reporter();
        UUID id = report(reporter);
        var refused = new MessagingException("connect", new ConnectException("refused"));
        mail.failWith(new MailSendException("Mail server connection failed", refused, Map.of("message", refused)));
        publish(id, reporter, Kind.COMMENTED, true);
        assertThat(sentTo(reporter)).as("the relay is down").isEmpty();
        switch (change) {
            case "retry" -> {}
            case "unsubscribed", "resubscribed" -> {
                subscriptions.unsubscribe(subscriptions
                        .unsubscribeToken(
                                accountId(reporter),
                                NotificationSubscriptionKind.PRODUCT_FEEDBACK_UPDATES,
                                Instant.now())
                        .orElseThrow());
                if (change.equals("resubscribed")) {
                    var current = subscriptions.get(accountId(reporter));
                    subscriptions.update(
                            accountId(reporter),
                            new UpdateNotificationPreferencesDTO(false, false, true),
                            EntityTagPrecondition.parse(current.etag()),
                            false);
                }
            }
            case "suspended" -> {
                reporter.block();
                accounts.save(reporter);
            }
            case "unverified" -> {
                reporter.setPrimaryEmailVerifiedAt(null);
                accounts.save(reporter);
            }
            default -> throw new IllegalArgumentException(change);
        }
        mail.failWith(null);

        assertThat(sentTo(reporter)).hasSize(change.equals("retry") ? 1 : 0);
        assertThat(publications(id)).isEmpty();
    }

    @Test
    void shouldCompleteRequestWithoutSendingWhenExpired() {
        Account reporter = reporter();
        UUID id = report(reporter);
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> events.publishEvent(new ProductFeedbackUpdatedEvent(
                        id, accountId(reporter), Kind.COMMENTED, ISSUE, true, Instant.EPOCH)));

        assertThat(sentTo(reporter)).isEmpty();
        assertThat(publications(id)).isEmpty();
    }

    private Account reporter() {
        Account account = new Account("Reporter");
        account.setPrimaryEmail(UUID.randomUUID() + "@hephaestus.test");
        account.setPrimaryEmailVerifiedAt(Instant.now());
        return accounts.save(account);
    }

    private UUID report(Account reporter) {
        return feedback.add(
                        new FeedbackRequestDTO(
                                ProductFeedback.Kind.BUG, "private-feedback-content", "/private/page", null),
                        accountId(reporter),
                        null,
                        false)
                .id();
    }

    private void publish(UUID id, Account reporter, Kind kind, boolean publicIssue) {
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> events.publishEvent(event(id, reporter, kind, publicIssue)));
    }

    private static ProductFeedbackUpdatedEvent event(UUID id, Account reporter, Kind kind, boolean publicIssue) {
        return new ProductFeedbackUpdatedEvent(id, accountId(reporter), kind, ISSUE, publicIssue, Instant.now());
    }

    /** The messages sent to the reporter once the outbox has carried out every due email. */
    private List<MimeMessage> sentTo(Account reporter) {
        ActionTestSupport.drain(executor, jdbc);
        return mail.sent().stream()
                .filter(message -> {
                    try {
                        return ((InternetAddress) message.getRecipients(Message.RecipientType.TO)[0])
                                .getAddress()
                                .equals(reporter.getPrimaryEmail());
                    } catch (MessagingException exception) {
                        throw new IllegalStateException(exception);
                    }
                })
                .toList();
    }

    private List<UUID> publications(UUID id) {
        return fixtureRows
                .queryForList(
                        "SELECT id FROM event_publication WHERE event_type = ? AND serialized_event LIKE ?",
                        UUID.class,
                        ProductFeedbackUpdateEmailRequested.class.getName(),
                        "%" + id + "%")
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private static long accountId(Account reporter) {
        return Objects.requireNonNull(reporter.getId());
    }
}
