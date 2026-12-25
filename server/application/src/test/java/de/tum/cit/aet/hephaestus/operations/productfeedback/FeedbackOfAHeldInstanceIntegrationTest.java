package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.notification.ProductFeedbackEmailRequested;
import de.tum.cit.aet.hephaestus.delivery.notification.email.CapturingJavaMailSender;
import de.tum.cit.aet.hephaestus.delivery.notification.preferences.NotificationSubscriptionService;
import de.tum.cit.aet.hephaestus.delivery.notification.preferences.UpdateNotificationPreferencesDTO;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FeedbackDTOs.FeedbackRequestDTO;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

/** What a report does while Silent Mode is on or a migration runs. Both hold the work of every workspace. */
@Isolated("Silent Mode and a running migration hold the work of the whole instance")
class FeedbackOfAHeldInstanceIntegrationTest extends AbstractProductFeedbackFilingIntegrationTest {
    private static final ProductFeedbackIssues.Repository PRIVATE_REPOSITORY =
            new ProductFeedbackIssues.Repository(52, "R_private", "acme/feedback-private", 7, true);

    @Autowired
    private RoutingService routing;

    @Autowired
    private FilingService filing;

    @Autowired
    private FeedbackService feedbackService;

    @Autowired
    private MyReportsService reports;

    @Autowired
    private ProductFeedbackDestinationRepository destinationRows;

    @Autowired
    private ProductFeedbackFilingRepository filings;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private NotificationSubscriptionService subscriptions;

    @Autowired
    private CapturingJavaMailSender mail;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM product_feedback");
        jdbc.update("DELETE FROM product_feedback_destination");
        var destination = new ProductFeedbackDestination();
        destination.setPrivateRepository(PRIVATE_REPOSITORY.fullName(), PRIVATE_REPOSITORY.id());
        destinationRows.save(destination);
        when(issues.repository(PRIVATE_REPOSITORY.fullName())).thenReturn(Optional.of(PRIVATE_REPOSITORY));
        when(issues.isPrivate(any())).thenReturn(Optional.of(true));
        when(issues.issueTypes(any())).thenReturn(List.of());
    }

    @AfterEach
    void removeTheDestination() {
        jdbc.update("DELETE FROM product_feedback_destination");
    }

    @Test
    void shouldFileAReportOnceAfterSilentModeEndsHoweverLongItWaited() {
        UUID id = reportDue();
        setSilentMode(true);
        when(issues.create(any(), anyString(), anyString(), any()))
                .thenThrow(new ProductFeedbackIssues.Held("Silent Mode holds product feedback writes."));

        for (int round = 0; round <= FilingService.MAX_ATTEMPTS; round++) {
            fileDueAndDrain();
            ActionTestSupport.due(jdbc, "file_issue:" + id);
        }

        var waiting = filings.findById(id).orElseThrow();
        assertThat(waiting.getState()).isEqualTo(FilingState.QUEUED);
        assertThat(adminItem(id).heldBySilentMode()).isTrue();
        setSilentMode(false);
        doReturn(new ProductFeedbackIssues.Issue(92, "I_92", "https://github.com/acme/feedback-private/issues/92"))
                .when(issues)
                .create(any(), anyString(), anyString(), any());
        fileDueAndDrain();

        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.FILED);
        assertThat(adminItem(id).heldBySilentMode()).isFalse();
        verify(issues, times(1)).create(any(), anyString(), anyString(), any());
    }

    @Test
    void shouldCompleteWithoutSendingOrRetryingUnderSilentMode() {
        // A report emails the administrators only while no destination is configured.
        jdbc.update("DELETE FROM product_feedback_destination");
        Account admin = account(Account.AppRole.APP_ADMIN);
        subscribed(admin, true);
        setSilentMode(true);

        var receipt = feedbackService.add(
                new FeedbackRequestDTO(ProductFeedback.Kind.BUG, "private-feedback-content", "/private/page", null),
                Objects.requireNonNull(admin.getId()),
                null,
                false);
        assertThat(receipt.route()).isEqualTo(FilingDTOs.ReportRoute.ADMINS);
        mail.sent().clear();
        ActionTestSupport.drain(executor, jdbc, null);

        assertThat(mail.sent()).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM event_publication WHERE event_type = ? AND serialized_event LIKE ?",
                        Long.class,
                        ProductFeedbackEmailRequested.class.getName(),
                        "%" + receipt.id() + "%"))
                .isZero();
        subscribed(admin, false);
    }

    @Test
    void shouldStartNoRepositoryLookupWhileAMigrationRunsAndStartItOnceTheMigrationEnds() throws Exception {
        UUID id = reportDue();
        needsALookup(id);
        int attempt = filings.findById(id).orElseThrow().getAttempt();

        try (var _ = RunningMigration.start(dataSource)) {
            filing.fileDue();
            assertThat(filings.findById(id).orElseThrow().getAttempt())
                    .as("no lookup lease is taken while a migration runs")
                    .isEqualTo(attempt);
            verify(issues, never()).repository(any());
        }

        filing.fileDue();
        verify(issues).repository(PRIVATE_REPOSITORY.fullName());
    }

    @Test
    void shouldRefuseALookupLeaseOfAnyStatementShapeWhileAMigrationRunsAndLetAHandOverFinish() throws Exception {
        UUID id = reportDue();
        needsALookup(id);

        try (var _ = RunningMigration.start(dataSource)) {
            // A lookup lease of any length: the attempt rises and the next attempt moves out, in the same state.
            assertThatThrownBy(() -> jdbc.update(
                            "UPDATE product_feedback_filing SET attempt = attempt + 1,"
                                    + " next_attempt_at = now() + interval '45 seconds' WHERE feedback_id = ?",
                            id))
                    .hasMessageContaining("takes no new lease");
            // A new draft run counts the generation and can move the next attempt out.
            assertThat(jdbc.update(
                            "UPDATE product_feedback_filing SET attempt = attempt + 1, drafting_started_at = now(),"
                                    + " next_attempt_at = now() + interval '5 minutes' WHERE feedback_id = ?",
                            id))
                    .as("a hand-over that counts the attempt finishes")
                    .isOne();
        }
    }

    @Test
    void shouldAnswerThatHephaestusIsUpdatingBeforeAMoveReadsTheFilingThatAMigrationHolds() throws Exception {
        Account reporter = account(Account.AppRole.USER);
        UUID report = send(reporter);
        jdbc.update("""
                UPDATE product_feedback_filing
                   SET state = 'FILED', route = 'PUBLIC', repository = 'acme/feedback', repository_id = 40,
                       installation_id = 7, issue_number = 77, issue_node_id = 'I_77',
                       issue_url = 'https://github.com/acme/feedback/issues/77', first_attempt_at = now()
                 WHERE feedback_id = ?
                """, report);
        long actionsBefore = actionsOf(report);
        try (var _ = RunningMigration.start(dataSource);
                Connection ddl = dataSource.getConnection();
                var statement = ddl.createStatement()) {
            // A change set that rewrites the filings holds their table: the refusal must not wait for it.
            ddl.setAutoCommit(false);
            statement.execute("LOCK TABLE product_feedback_filing IN ACCESS EXCLUSIVE MODE");
            try {
                assertThatThrownBy(() -> reports.makePrivate(Objects.requireNonNull(reporter.getId()), report))
                        .isInstanceOf(MaintenanceInProgressException.class);
            } finally {
                ddl.rollback();
            }
        }
        verify(updates, never()).transfer(any(), any());
        assertThat(actionsOf(report)).as("the move adds no action").isEqualTo(actionsBefore);
        assertThat(filings.findById(report).orElseThrow().getRoute()).isEqualTo(FilingRoute.PUBLIC);
    }

    private Account account(Account.AppRole role) {
        var account = new Account("Held instance test");
        account.setPrimaryEmail(UUID.randomUUID() + "@hephaestus.test");
        account.setPrimaryEmailVerifiedAt(Instant.now());
        account.setAppRole(role);
        return accounts.save(account);
    }

    private void subscribed(Account account, boolean enabled) {
        long id = Objects.requireNonNull(account.getId());
        subscriptions.update(
                id,
                new UpdateNotificationPreferencesDTO(enabled, false, null),
                EntityTagPrecondition.parse(subscriptions.get(id).etag()),
                true);
    }

    private UUID send(Account reporter) {
        return feedbackService
                .add(
                        new FeedbackRequestDTO(ProductFeedback.Kind.FEEDBACK, "The list jumps", null, false),
                        Objects.requireNonNull(reporter.getId()),
                        null,
                        false)
                .id();
    }

    /** A report on its way to the private repository, which filing takes next. */
    private UUID reportDue() {
        UUID id = send(account(Account.AppRole.USER));
        routing.routeAnswered();
        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.QUEUED);
        jdbc.update(
                "UPDATE product_feedback_filing SET next_attempt_at = ?, filed_after = ? WHERE feedback_id = ?",
                Timestamp.from(Instant.EPOCH),
                Timestamp.from(Instant.EPOCH),
                id);
        return id;
    }

    /** Filing asks GitHub for the repository of the report before it hands the report over. */
    private void needsALookup(UUID id) {
        var row = filings.findById(id).orElseThrow();
        row.clearRecipient();
        filings.save(row);
        clearInvocations(issues);
        lastWriteWasLongAgo();
    }

    private void lastWriteWasLongAgo() {
        ReflectionTestUtils.setField(
                AopTestUtils.<FilingService>getUltimateTargetObject(filing), "lastWrite", Instant.EPOCH);
    }

    private void fileDueAndDrain() {
        lastWriteWasLongAgo();
        filing.fileDue();
        ActionTestSupport.drain(executor, jdbc, null);
    }

    private FeedbackDTOs.FeedbackItemDTO adminItem(UUID id) {
        return feedbackService.list(FeedbackDTOs.FeedbackFilter.ALL, PageRequest.of(0, 100)).stream()
                .filter(report -> report.id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    private long actionsOf(UUID report) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM agent_action WHERE idempotency_key LIKE ?", Long.class, "%" + report + "%"));
    }
}
