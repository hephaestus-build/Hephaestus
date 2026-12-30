package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.action.IssueActions;
import de.tum.cit.aet.hephaestus.delivery.action.Wanted;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.operations.metrics.ProductFeedbackMetrics;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FeedbackDTOs.FeedbackRequestDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.UpdateProductFeedbackDestinationsDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.adapter.ProductfeedbackPersonDataCatalog;
import de.tum.cit.aet.hephaestus.operations.productfeedback.adapter.ReportDeletion;
import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * What must hold when a destination does not behave: a public destination is proven public, and a report is never
 * stuck. The destination names no model here, so every report routes without a draft
 * ({@link ProductFeedbackDraftIntegrationTest} drafts). Only the GitHub transport is controlled.
 */
class ProductFeedbackTrustGatesIntegrationTest extends AbstractProductFeedbackFilingIntegrationTest {
    private static final ProductFeedbackIssues.Repository PUBLIC_REPOSITORY =
            new ProductFeedbackIssues.Repository(51, "R_public", "acme/feedback-public", 7, false);
    private static final ProductFeedbackIssues.Repository PRIVATE_REPOSITORY =
            new ProductFeedbackIssues.Repository(52, "R_private", "acme/feedback-private", 7, true);
    private static final ProductFeedbackIssues.Issue PUBLISHED =
            new ProductFeedbackIssues.Issue(301, "I_301", "https://github.com/acme/feedback-public/issues/301");

    @Autowired
    private DestinationService destinationService;

    @Autowired
    private DestinationSettings settings;

    @Autowired
    private RoutingService routing;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private FilingService filing;

    @Autowired
    private FeedbackService feedbackService;

    @Autowired
    private MyReportsService reports;

    @Autowired
    private ProductfeedbackPersonDataCatalog personData;

    @Autowired
    private ReportDeletion feedbackErasure;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private ProductFeedbackDestinationRepository destinationRows;

    @Autowired
    private ProductFeedbackFilingRepository filings;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private FollowService follow;

    @Autowired
    private IssueActions actions;

    @Autowired
    private ReportIssues reportIssues;

    @Autowired
    private FileIssueQueue fileIssues;

    @Autowired
    private FileIssueAdapter fileAdapter;

    private @Nullable String previousPublic;
    private @Nullable String previousPrivate;
    private @Nullable String previousSnapshot;
    private boolean previousPaused;
    private Account admin;
    private IssueRows rows;

    @BeforeEach
    void setUp() {
        rows = new IssueRows(jdbc, actions, reportIssues, transactionTemplate);
        // Filing and follow-up scan the whole instance. These tests reuse the same issue IDs.
        transactionTemplate.executeWithoutResult(status -> feedbackErasure.selected(jdbc.query(
                "SELECT id FROM product_feedback", (rs, row) -> Objects.requireNonNull(rs.getObject(1, UUID.class)))));
        ProductFeedbackDestination destination = destination();
        previousPublic = destination.getPublicRepository();
        previousPrivate = destination.getPrivateRepository();
        previousSnapshot = destination.getSnapshot();
        previousPaused = destination.isPaused();
        destination.setPublicRepository(PUBLIC_REPOSITORY.fullName());
        destination.setPrivateRepository(PRIVATE_REPOSITORY.fullName(), PRIVATE_REPOSITORY.id());
        destination.setPaused(false);
        destinationRows.save(destination);
        when(issues.repository(PUBLIC_REPOSITORY.fullName())).thenReturn(Optional.of(PUBLIC_REPOSITORY));
        when(issues.repository(PRIVATE_REPOSITORY.fullName())).thenReturn(Optional.of(PRIVATE_REPOSITORY));
        Account account = new Account("Trust gate test");
        account.setPrimaryEmail(UUID.randomUUID() + "@hephaestus.test");
        account.setPrimaryEmailVerifiedAt(Instant.now());
        account.setAppRole(Account.AppRole.APP_ADMIN);
        admin = accounts.save(account);
    }

    @AfterEach
    void tearDown() {
        // A removal without a confirmed close runs again after its backoff, and the next tests reuse its issue numbers.
        jdbc.update("DELETE FROM agent_action WHERE kind = 'FILE_ISSUE'");
        ProductFeedbackDestination destination = destination();
        destination.setPublicRepository(previousPublic);
        destination.setPrivateRepository(previousPrivate, null);
        destination.setSnapshot(previousSnapshot);
        destination.setPaused(previousPaused);
        destinationRows.save(destination);
    }

    private ProductFeedbackDestination destination() {
        return destinationRows
                .findById(ProductFeedbackDestination.SINGLETON)
                .orElseGet(ProductFeedbackDestination::new);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldAllowErasureDuringTheRepositoryLookup(boolean whileFiling) {
        Account reporter = newReporter();
        UUID id = send(reporter, false);
        if (whileFiling) routing.routeAnswered();
        dueForLookup(id, whileFiling);
        var erased = new AtomicBoolean();
        when(issues.repository(PRIVATE_REPOSITORY.fullName())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            if (erased.compareAndSet(false, true))
                competingWriter(() -> feedbackErasure.eraseAccount(Objects.requireNonNull(reporter.getId())));
            return Optional.of(PRIVATE_REPOSITORY);
        });

        if (whileFiling) filing.fileDue();
        else routing.routeAnswered();

        assertThat(erased).isTrue();
        assertThat(filings.findById(id)).isEmpty();
        assertThat(fileActions(id)).isZero();
    }

    @Test
    void shouldKeepAReportPrivateWhenConsentIsWithdrawnDuringTheRoutingLookup() {
        Account reporter = newReporter();
        UUID id = send(reporter, true);
        transactionTemplate.executeWithoutResult(status -> filings.lock(id)
                .orElseThrow()
                .setAnswer(routing.write(new Draft(
                        Draft.Disposition.ISSUE,
                        Draft.Type.BUG,
                        "The list jumps",
                        "The list jumps when it loads",
                        "The list stays in place",
                        List.of("Open the list"),
                        "",
                        "",
                        List.of(),
                        "",
                        null,
                        false,
                        false,
                        true,
                        Draft.Confidence.HIGH))));
        dueForLookup(id, false);
        var withdrawn = new AtomicBoolean();
        when(issues.repository(PUBLIC_REPOSITORY.fullName())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            if (withdrawn.compareAndSet(false, true))
                competingWriter(() -> reports.keepPrivate(Objects.requireNonNull(reporter.getId()), id));
            return Optional.of(PUBLIC_REPOSITORY);
        });

        routing.routeAnswered();

        var row = filings.findById(id).orElseThrow();
        assertThat(withdrawn).isTrue();
        assertThat(row.getState()).isEqualTo(FilingState.QUEUED);
        assertThat(row.getRoute()).isEqualTo(FilingRoute.PRIVATE);
        assertThat(row.isAllowPublic()).isFalse();
        assertThat(row.getRepositoryId()).isEqualTo(PRIVATE_REPOSITORY.id());
        assertThat(row.getRepository()).isEqualTo(PRIVATE_REPOSITORY.fullName());
        assertThat(fileActions(id)).isZero();
        filings.deleteById(id);
    }

    @Test
    void shouldStartNoRepositoryLookupWhileAMigrationRunsAndStartItOnceTheMigrationEnds() throws Exception {
        UUID id = privateReportDue();
        dueForLookup(id, true);
        int attempt = filings.findById(id).orElseThrow().getAttempt();
        when(issues.repository(PRIVATE_REPOSITORY.fullName())).thenReturn(Optional.of(PRIVATE_REPOSITORY));

        try (var _ = RunningMigration.start(dataSource)) {
            filing.fileDue();
            assertThat(filings.findById(id).orElseThrow().getAttempt())
                    .as("no lookup lease is taken while a migration runs")
                    .isEqualTo(attempt);
            verify(issues, never()).repository(any());
        }

        filing.fileDue();
        verify(issues).repository(PRIVATE_REPOSITORY.fullName());
        filings.deleteById(id);
    }

    @Test
    void shouldRefuseALookupLeaseOfAnyStatementShapeWhileAMigrationRunsAndLetAHandOverFinish() throws Exception {
        UUID id = privateReportDue();
        dueForLookup(id, true);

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
        filings.deleteById(id);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldApplyAnAdminDestinationChangeDuringTheFilingLookup(boolean pause) {
        UUID id = privateReportDue();
        dueForLookup(id, true);
        var replacement = new ProductFeedbackIssues.Repository(99, "R_replacement", "acme/replacement", 7, true);
        when(issues.repository(replacement.fullName())).thenReturn(Optional.of(replacement));
        var changed = new AtomicBoolean();
        when(issues.repository(PRIVATE_REPOSITORY.fullName())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            if (changed.compareAndSet(false, true))
                competingWriter(() -> destinationService.update(
                        new UpdateProductFeedbackDestinationsDTO(
                                PUBLIC_REPOSITORY.fullName(),
                                pause ? PRIVATE_REPOSITORY.fullName() : replacement.fullName(),
                                null,
                                50,
                                pause,
                                false,
                                false),
                        Objects.requireNonNull(admin.getId())));
            return Optional.of(PRIVATE_REPOSITORY);
        });

        filing.fileDue();

        assertThat(changed).isTrue();
        var row = filings.findById(id).orElseThrow();
        assertThat(row.getState()).isEqualTo(pause ? FilingState.SAVED : FilingState.QUEUED);
        assertThat(row.getRepositoryId()).isNull();
        assertThat(fileActions(id)).isZero();
        filings.deleteById(id);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRecoverAnExpiredLookupAndIgnoreItsLateAnswer(boolean whileFiling) throws Exception {
        UUID id = whileFiling ? privateReportDue() : report();
        dueForLookup(id, whileFiling);
        Object service = AopTestUtils.getUltimateTargetObject(whileFiling ? filing : routing);
        Clock previous = (Clock) Objects.requireNonNull(ReflectionTestUtils.getField(service, "clock"));
        Instant now = previous.instant();
        ReflectionTestUtils.setField(service, "clock", Clock.fixed(now, ZoneOffset.UTC));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var first = new AtomicBoolean(true);
        var second = new ProductFeedbackIssues.Repository(
                PRIVATE_REPOSITORY.id(), "R_second_answer", PRIVATE_REPOSITORY.fullName(), 7, true);
        when(issues.repository(PRIVATE_REPOSITORY.fullName())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            if (first.compareAndSet(true, false)) {
                entered.countDown();
                if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Lookup was not released");
                return Optional.of(PRIVATE_REPOSITORY);
            }
            return Optional.of(second);
        });
        Runnable run = whileFiling ? filing::fileDue : routing::routeAnswered;
        var pending = CompletableFuture.runAsync(run);
        try {
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            competingWriter(run);
            assertThat(filings.findById(id).orElseThrow().getRepositoryId()).isNull();
            ReflectionTestUtils.setField(service, "clock", Clock.fixed(now.plusSeconds(180), ZoneOffset.UTC));
            competingWriter(run);
            assertThat(filings.findById(id).orElseThrow().getRepositoryNodeId()).isEqualTo(second.nodeId());
        } finally {
            release.countDown();
            ReflectionTestUtils.setField(service, "clock", previous);
            pending.get(10, TimeUnit.SECONDS);
        }
        var row = filings.findById(id).orElseThrow();
        assertThat(row.getState()).isEqualTo(whileFiling ? FilingState.HANDED_OVER : FilingState.QUEUED);
        assertThat(row.getRepositoryNodeId()).isEqualTo(second.nodeId());
        assertThat(fileActions(id)).isEqualTo(whileFiling ? 1 : 0);
        filings.deleteById(id);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldSendNoPrivateReportToAnotherRepositoryThatTookTheName(boolean whileFiling) {
        UUID id = whileFiling ? privateReportDue() : report();
        dueForLookup(id, whileFiling);
        when(issues.repository(PRIVATE_REPOSITORY.fullName()))
                .thenReturn(Optional.of(
                        new ProductFeedbackIssues.Repository(99, "R_another", PRIVATE_REPOSITORY.fullName(), 7, true)));

        if (whileFiling) filing.fileDue();
        else routing.routeAnswered();

        assertThat(filings.findById(id).orElseThrow().getRepositoryId()).isNull();
        assertThat(fileActions(id)).isZero();
        filings.deleteById(id);
    }

    @Test
    void shouldKeepAReportForAdminsWhenItsRepositoryLostTheNameToAnAcceptedOne() {
        UUID id = privateReportDue();
        routedToThePrivateRepository(id);
        when(issues.repository(PRIVATE_REPOSITORY.fullName()))
                .thenReturn(Optional.of(
                        new ProductFeedbackIssues.Repository(99, "R_another", PRIVATE_REPOSITORY.fullName(), 7, true)));
        destinationService.update(
                new UpdateProductFeedbackDestinationsDTO(
                        PUBLIC_REPOSITORY.fullName(), PRIVATE_REPOSITORY.fullName(), null, 50, false, false, true),
                Objects.requireNonNull(admin.getId()));
        ReflectionTestUtils.setField(
                AopTestUtils.<FilingService>getUltimateTargetObject(filing), "lastWrite", Instant.EPOCH);

        filing.fileDue();

        var row = filings.findById(id).orElseThrow();
        assertThat(row.getState()).isEqualTo(FilingState.SAVED);
        assertThat(row.getReason()).isEqualTo(FilingReason.DESTINATION_CHANGED);
        assertThat(fileActions(id)).isZero();
        filings.deleteById(id);
    }

    @Test
    void shouldFileAWaitingReportThroughTheNewInstallationWhenItsRepositoryMovedToAnotherOwner() {
        UUID id = privateReportDue();
        routedToThePrivateRepository(id);
        var moved = new ProductFeedbackIssues.Repository(
                PRIVATE_REPOSITORY.id(), PRIVATE_REPOSITORY.nodeId(), "new-owner/feedback-private", 20, true);
        when(issues.repository(moved.fullName())).thenReturn(Optional.of(moved));
        when(issues.create(any(), anyString(), anyString(), any()))
                .thenReturn(new ProductFeedbackIssues.Issue(
                        92, "I_92", "https://github.com/new-owner/feedback-private/issues/92"));
        destinationService.update(
                new UpdateProductFeedbackDestinationsDTO(
                        PUBLIC_REPOSITORY.fullName(), moved.fullName(), null, 50, false, false, false),
                Objects.requireNonNull(admin.getId()));

        fileDueAndDrain();

        var row = filings.findById(id).orElseThrow();
        assertThat(row.getState()).isEqualTo(FilingState.HANDED_OVER);
        assertThat(row.getRepository()).isEqualTo(moved.fullName());
        assertThat(row.getInstallationId()).isEqualTo(moved.installationId());
        verify(issues).create(eq(moved), anyString(), anyString(), any());
        filings.deleteById(id);
    }

    @Test
    void shouldKeepAnAdminsSaveThatCommitsWhileAFiledIssueIsRecorded() {
        transactionTemplate.executeWithoutResult(status -> {
            settings.recordPublicIssue(12, "The list jumps");
            CompletableFuture.runAsync(() -> jdbc.update("UPDATE product_feedback_destination"
                            + " SET private_repository = 'acme/renamed', private_repository_native_id = 99"))
                    .join();
        });

        var destination = destination();
        assertThat(destination.getPrivateRepository()).isEqualTo("acme/renamed");
        assertThat(destination.getPrivateRepositoryNativeId()).isEqualTo(99L);
        assertThat(destination.getSnapshot()).contains("The list jumps");
    }

    private void routedToThePrivateRepository(UUID id) {
        transactionTemplate.executeWithoutResult(status -> {
            var row = filings.lock(id).orElseThrow();
            row.setRepository(PRIVATE_REPOSITORY.fullName());
            row.setRepositoryId(PRIVATE_REPOSITORY.id());
            row.setRepositoryNodeId(PRIVATE_REPOSITORY.nodeId());
            row.setInstallationId(PRIVATE_REPOSITORY.installationId());
        });
    }

    private void dueForLookup(UUID id, boolean whileFiling) {
        transactionTemplate.executeWithoutResult(status -> {
            var row = filings.lock(id).orElseThrow();
            row.clearRecipient();
            row.setNextAttemptAt(Instant.EPOCH.minusSeconds(1));
            row.setFiledAfter(Instant.EPOCH);
        });
        if (whileFiling)
            ReflectionTestUtils.setField(
                    AopTestUtils.<FilingService>getUltimateTargetObject(filing), "lastWrite", Instant.EPOCH);
    }

    private long fileActions(UUID id) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM agent_action WHERE lane_key=? AND kind='FILE_ISSUE'",
                Long.class,
                IssueActionKeys.lane(id)));
    }

    private static void competingWriter(Runnable writer) throws Exception {
        CompletableFuture.runAsync(writer).get(5, TimeUnit.SECONDS);
    }

    @Test
    void shouldRefuseAPrivateRepositoryWhenItIsNamedAsThePublicDestination() {
        var secret = new ProductFeedbackIssues.Repository(53, "R_secret", "acme/secret", 7, true);
        when(issues.repository(secret.fullName())).thenReturn(Optional.of(secret));

        assertThatThrownBy(() -> destinationService.update(
                        new UpdateProductFeedbackDestinationsDTO(
                                secret.fullName(), PRIVATE_REPOSITORY.fullName(), null, 50, false, false, false),
                        Objects.requireNonNull(admin.getId())))
                .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(refused.getReason())
                            .isEqualTo("acme/secret is private. The public repository must be public.");
                });
        assertThat(destination().getPublicRepository()).isEqualTo(PUBLIC_REPOSITORY.fullName());
    }

    @Test
    void shouldCountBothNoticeVersionsWhenTwoAdminChangesOverlap() throws Exception {
        int before = destination().getNoticeVersion();
        var holding = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        Thread first = Thread.ofVirtual()
                .start(() -> transactionTemplate.executeWithoutResult(status -> {
                    ProductFeedbackDestination held = destinationRows
                            .findForUpdate(ProductFeedbackDestination.SINGLETON)
                            .orElseThrow();
                    holding.countDown();
                    awaitQuietly(release);
                    held.setNoticeVersion(held.getNoticeVersion() + 1);
                }));
        holding.await();

        var second = CompletableFuture.runAsync(() -> destinationService.update(
                new UpdateProductFeedbackDestinationsDTO(
                        PUBLIC_REPOSITORY.fullName(), PRIVATE_REPOSITORY.fullName(), null, 50, false, true, false),
                Objects.requireNonNull(admin.getId())));
        // The second change waits for the first instead of reading the version the first is about to replace.
        assertThatThrownBy(() -> second.get(500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
        release.countDown();
        first.join();
        second.get(30, TimeUnit.SECONDS);

        assertThat(destination().getNoticeVersion()).isEqualTo(before + 2);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test
    void shouldDropTheIssueTitlesWhenThePublicRepositoryTurnsPrivate() {
        ProductFeedbackDestination destination = destination();
        destination.setSnapshot("7\tA title from when it was public\n");
        destination.setSnapshotAt(Instant.now());
        destinationRows.save(destination);
        when(issues.repository(PUBLIC_REPOSITORY.fullName()))
                .thenReturn(Optional.of(new ProductFeedbackIssues.Repository(
                        PUBLIC_REPOSITORY.id(),
                        PUBLIC_REPOSITORY.nodeId(),
                        PUBLIC_REPOSITORY.fullName(),
                        PUBLIC_REPOSITORY.installationId(),
                        true)));

        ScheduledLocks.free(jdbc, DestinationService.class, "refreshSnapshot");
        destinationService.refreshSnapshot();

        assertThat(destination().getSnapshot()).isNull();
        assertThat(destination().getSnapshotAt()).isNull();
        verify(issues, never()).openIssues(any(), anyInt());
    }

    @Test
    void shouldRouteAReportWithoutADraftWhenNoModelIsChosen() {
        UUID id = report();

        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.ANSWERED);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_run WHERE concurrency_key = ? AND kind = 'DRAFT_REPORT'",
                        Long.class,
                        "draft:" + id + ":1"))
                .isZero();
        routing.routeAnswered();

        ProductFeedbackFiling routed = filings.findById(id).orElseThrow();
        assertThat(routed.getState()).isEqualTo(FilingState.QUEUED);
        assertThat(routed.getRoute()).isEqualTo(FilingRoute.PRIVATE);
        assertThat(routed.getReason()).isEqualTo(FilingReason.NO_DRAFT);
        assertThat(routed.getDraft()).isNotNull();
    }

    @Test
    void shouldKeepAnUndraftedReportForTheAdminsWhileFilingIsPaused() {
        UUID id = report();
        routing.routeAnswered();
        ProductFeedbackDestination destination = destination();
        destination.setPaused(true);
        destinationRows.save(destination);
        jdbc.update(
                "UPDATE product_feedback_filing SET next_attempt_at = ? WHERE feedback_id = ?",
                Timestamp.from(Instant.EPOCH),
                id);
        FilingService target = AopTestUtils.getUltimateTargetObject(filing);
        ReflectionTestUtils.setField(target, "lastWrite", Instant.EPOCH);

        target.fileDue();
        ActionTestSupport.drain(executor, jdbc);

        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.SAVED);
        verify(issues, never()).create(any(), anyString(), anyString(), any());
    }

    @Test
    void shouldLinkARelatedIssueInThePublicRepositoryWhenTheIssueIsPrivate() {
        UUID id = report();
        when(issues.isPrivate(any())).thenReturn(Optional.of(true));
        when(issues.issueTypes(any())).thenReturn(List.of());
        when(issues.create(any(), anyString(), anyString(), isNull()))
                .thenReturn(new ProductFeedbackIssues.Issue(
                        90, "I_90", "https://github.com/acme/feedback-private/issues/90"));
        ProductFeedbackFiling queued = filings.findById(id).orElseThrow();
        ReflectionTestUtils.setField(queued, "state", FilingState.QUEUED);
        queued.setRoute(FilingRoute.PRIVATE);
        queued.setReason(FilingReason.OPTED_OUT);
        queued.setDraft(routing.write(new Draft(
                Draft.Disposition.ISSUE,
                Draft.Type.BUG,
                "The list jumps while it loads",
                "The list jumps.",
                "",
                List.of(),
                "",
                "",
                List.of(),
                "",
                17L,
                false,
                false,
                true,
                Draft.Confidence.HIGH)));
        // The oldest row is claimed first, so rows of earlier tests cannot take this claim.
        queued.setNextAttemptAt(Instant.EPOCH);
        filings.save(queued);
        FilingService target = AopTestUtils.getUltimateTargetObject(filing);
        ReflectionTestUtils.setField(target, "lastWrite", Instant.EPOCH);

        target.fileDue();
        ActionTestSupport.drain(executor, jdbc);

        var body = ArgumentCaptor.forClass(String.class);
        verify(issues).create(eq(PRIVATE_REPOSITORY), anyString(), body.capture(), isNull());
        assertThat(body.getValue())
                .contains("https://github.com/acme/feedback-public/issues/17")
                .doesNotContain("acme/feedback-private/issues/17");
    }

    private UUID send(Account reporter, boolean share) {
        return feedbackService
                .add(
                        new FeedbackRequestDTO(ProductFeedback.Kind.FEEDBACK, "The list jumps", null, share),
                        Objects.requireNonNull(reporter.getId()),
                        null,
                        false)
                .id();
    }

    /** A report saved for the admins, as it is after a time with no destination. */
    private UUID savedReport(boolean allowPublic) {
        UUID id = report();
        jdbc.update(
                "UPDATE product_feedback_filing SET state = 'SAVED', route = 'ADMINS', allow_public = ?,"
                        + " prompt_input = NULL WHERE feedback_id = ?",
                allowPublic,
                id);
        return id;
    }

    @Test
    void shouldStartASavedReportOverAndRecordWhoSentItWhenAnAdminFilesIt() {
        UUID id = savedReport(false);
        long admin = Objects.requireNonNull(this.admin.getId());

        assertThat(filing.fileSaved(id, admin)).isTrue();

        // It starts over from drafting; with no model chosen, it goes on without a draft.
        ProductFeedbackFiling started = filings.findById(id).orElseThrow();
        assertThat(started.getState()).isEqualTo(FilingState.ANSWERED);
        assertThat(started.getRoute()).isNull();
        assertThat(started.getPromptInput()).isNotBlank();
        assertThat(started.isAllowPublic()).isFalse();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM auth_event WHERE event_type = 'PRODUCT_FEEDBACK_FILED_BY_ADMIN'"
                                + " AND acting_account_id = ? AND details::text LIKE ?",
                        Long.class,
                        admin,
                        "%" + id + "%"))
                .isEqualTo(1);
    }

    @Test
    void shouldNotMakeAFiledReportPublicWithoutTheReportersChoice() {
        UUID id = savedReport(false);
        filing.fileSaved(id, Objects.requireNonNull(admin.getId()));

        routing.routeAnswered();

        assertThat(filings.findById(id).orElseThrow().getRoute()).isEqualTo(FilingRoute.PRIVATE);
    }

    @Test
    void shouldRefuseToFileWhenNoRepositoryCanTakeAPrivateReport() {
        UUID id = savedReport(false);
        ProductFeedbackDestination destination = destination();
        destination.setPrivateRepository(null, null);
        destinationRows.save(destination);
        long admin = Objects.requireNonNull(this.admin.getId());

        assertThat(filing.fileSaved(id, admin)).isFalse();

        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.SAVED);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM auth_event WHERE event_type = 'PRODUCT_FEEDBACK_FILED_BY_ADMIN'"
                                + " AND details::text LIKE ?",
                        Long.class,
                        "%" + id + "%"))
                .isZero();
    }

    @Test
    void shouldNeverPublishByAnAdminsAction() {
        UUID id = savedReport(true);

        assertThat(filing.fileSaved(id, Objects.requireNonNull(admin.getId()))).isTrue();
        routing.routeAnswered();

        ProductFeedbackFiling routed = filings.findById(id).orElseThrow();
        assertThat(routed.isAllowPublic()).isFalse();
        assertThat(routed.getRoute()).isEqualTo(FilingRoute.PRIVATE);
    }

    @Test
    void shouldKeepTheReportersEditWhenAnAdminFilesTheReport() {
        UUID id = savedReport(true);
        jdbc.update("UPDATE product_feedback_filing SET prompt_input = 'The edited text' WHERE feedback_id = ?", id);

        filing.fileSaved(id, Objects.requireNonNull(admin.getId()));

        assertThat(filings.findById(id).orElseThrow().getPromptInput()).isEqualTo("The edited text");
    }

    @Test
    void shouldFileAPrivateIssueWhenTheReporterKeepsAHeldReportPrivate() {
        Account reporter = newReporter();
        UUID id = send(reporter, true);
        heldForPublic(id);

        reports.keepPrivate(Objects.requireNonNull(reporter.getId()), id);
        when(issues.isPrivate(any())).thenReturn(Optional.of(true));
        when(issues.issueTypes(any())).thenReturn(List.of());
        when(issues.create(any(), anyString(), anyString(), any()))
                .thenReturn(new ProductFeedbackIssues.Issue(
                        91, "I_91", "https://github.com/acme/feedback-private/issues/91"));
        jdbc.update(
                "UPDATE product_feedback_filing SET next_attempt_at = ? WHERE feedback_id = ?",
                Timestamp.from(Instant.EPOCH),
                id);
        FilingService target = AopTestUtils.getUltimateTargetObject(filing);
        ReflectionTestUtils.setField(target, "lastWrite", Instant.EPOCH);
        target.fileDue();
        ActionTestSupport.drain(executor, jdbc);

        verify(issues).create(eq(PRIVATE_REPOSITORY), anyString(), anyString(), any());
        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.HANDED_OVER);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldMentionTheReporterOfAHeldReportOnlyWhileTheirChoiceIsOn(boolean mention) {
        Account reporter = newReporter();
        UUID id = send(reporter, true);
        heldForPublic(id);
        storeMention(id, "synthetic-reporter");
        UUID other = send(newReporter(), true);
        storeMention(other, "other-reporter");

        reports.updateSharing(
                Objects.requireNonNull(reporter.getId()),
                new FilingDTOs.UpdateProductFeedbackSharingDTO(true, mention));
        when(issues.isPrivate(any())).thenReturn(Optional.of(false));
        when(issues.issueTypes(any())).thenReturn(List.of());
        when(issues.create(any(), anyString(), anyString(), any()))
                .thenReturn(new ProductFeedbackIssues.Issue(
                        93, "I_93", "https://github.com/acme/feedback-public/issues/93"));
        fileWhatIsDue(id);

        var body = ArgumentCaptor.forClass(String.class);
        verify(issues).create(eq(PUBLIC_REPOSITORY), anyString(), body.capture(), any());
        if (mention) assertThat(body.getValue()).contains("Reported by @synthetic-reporter.");
        else assertThat(body.getValue()).doesNotContain("synthetic-reporter", "Reported by");
        assertThat(filings.findById(other).orElseThrow().getMentionLogin()).isEqualTo("other-reporter");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRenderAHandedOverReportAgainWhenTheMentionIsTurnedOffBeforeItsWrite(boolean turnedOnAgain) {
        Account reporter = newReporter();
        UUID id = send(reporter, true);
        heldForPublic(id);
        storeMention(id, "synthetic-reporter");
        reports.updateSharing(
                Objects.requireNonNull(reporter.getId()), new FilingDTOs.UpdateProductFeedbackSharingDTO(true, true));
        when(issues.isPrivate(any())).thenReturn(Optional.of(false));
        when(issues.issueTypes(any())).thenReturn(List.of());
        when(issues.create(any(), anyString(), anyString(), any()))
                .thenReturn(new ProductFeedbackIssues.Issue(
                        94, "I_94", "https://github.com/acme/feedback-public/issues/94"));
        jdbc.update(
                "UPDATE product_feedback_filing SET next_attempt_at = ?, filed_after = ? WHERE feedback_id = ?",
                Timestamp.from(Instant.EPOCH),
                Timestamp.from(Instant.EPOCH),
                id);
        FilingService target = AopTestUtils.getUltimateTargetObject(filing);
        ReflectionTestUtils.setField(target, "lastWrite", Instant.EPOCH);
        target.fileDue();
        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.HANDED_OVER);

        reports.updateSharing(
                Objects.requireNonNull(reporter.getId()), new FilingDTOs.UpdateProductFeedbackSharingDTO(true, false));
        if (turnedOnAgain)
            reports.updateSharing(
                    Objects.requireNonNull(reporter.getId()),
                    new FilingDTOs.UpdateProductFeedbackSharingDTO(true, true));
        // The write is still queued, so the row keeps the record until the report is rendered again.
        assertThat(filings.findById(id).orElseThrow().getMentionLogin()).isEqualTo("synthetic-reporter");
        ActionTestSupport.drain(executor, jdbc);
        verify(issues, never()).create(any(), anyString(), anyString(), any());
        fileWhatIsDue(id);

        var body = ArgumentCaptor.forClass(String.class);
        verify(issues, times(1)).create(eq(PUBLIC_REPOSITORY), anyString(), body.capture(), any());
        assertThat(body.getValue()).doesNotContain("synthetic-reporter", "Reported by");
        assertThat(filings.findById(id).orElseThrow().getMentionLogin()).isNull();
    }

    @Test
    void shouldFileAHandedOverReportPrivatelyWhenPublicIssuesAreTurnedOffBeforeItsWrite() {
        Account reporter = newReporter();
        UUID id = send(reporter, true);
        heldForPublic(id);
        when(issues.isPrivate(any())).thenReturn(Optional.of(true));
        when(issues.issueTypes(any())).thenReturn(List.of());
        when(issues.create(any(), anyString(), anyString(), any()))
                .thenReturn(new ProductFeedbackIssues.Issue(
                        95, "I_95", "https://github.com/acme/feedback-private/issues/95"));
        jdbc.update(
                "UPDATE product_feedback_filing SET next_attempt_at = ?, filed_after = ? WHERE feedback_id = ?",
                Timestamp.from(Instant.EPOCH),
                Timestamp.from(Instant.EPOCH),
                id);
        FilingService target = AopTestUtils.getUltimateTargetObject(filing);
        ReflectionTestUtils.setField(target, "lastWrite", Instant.EPOCH);
        target.fileDue();
        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.HANDED_OVER);

        reports.updateSharing(
                Objects.requireNonNull(reporter.getId()), new FilingDTOs.UpdateProductFeedbackSharingDTO(false, false));
        ActionTestSupport.drain(executor, jdbc);
        verify(issues, never()).create(any(), anyString(), anyString(), any());
        // One pass routes the report private; the next one hands it over.
        fileWhatIsDue(id);
        fileWhatIsDue(id);

        verify(issues, never()).create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any());
        verify(issues, times(1)).create(eq(PRIVATE_REPOSITORY), anyString(), anyString(), any());
        assertThat(filings.findById(id).orElseThrow().getRoute()).isEqualTo(FilingRoute.PRIVATE);
    }

    @Test
    void shouldKeepTheRecordedMentionOfAReportThatAlreadyHasAnIssue() {
        Account reporter = newReporter();
        UUID id = send(reporter, true);
        filedPrivately(id);
        storeMention(id, "synthetic-reporter");

        reports.updateSharing(
                Objects.requireNonNull(reporter.getId()), new FilingDTOs.UpdateProductFeedbackSharingDTO(true, false));

        assertThat(filings.findById(id).orElseThrow().getMentionLogin()).isEqualTo("synthetic-reporter");
    }

    @Test
    void shouldSaveAReportForAdminsWhenThePublicRepositoryIsGone() {
        UUID id = report();
        heldForPublic(id);
        destinationIs(false, false);

        fileWhatIsDue(id);

        var saved = filings.findById(id).orElseThrow();
        assertThat(saved.getState()).isEqualTo(FilingState.SAVED);
        assertThat(saved.getReason()).isEqualTo(FilingReason.DESTINATION_CHANGED);
        assertThat(saved.isAllowPublic()).isTrue();
        verify(issues, never()).create(any(), anyString(), anyString(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepTheRiskReasonAndTheReportersChoiceWhenTheDraftChangesBeforeTheWrite(boolean security) {
        UUID id = report();
        heldForPublic(id);
        when(issues.issueTypes(PUBLIC_REPOSITORY)).thenAnswer(call -> {
            jdbc.update(
                    "UPDATE product_feedback_filing SET draft = ?, risk_latch = ? WHERE feedback_id = ?",
                    security ? publicDraft().replace("ISSUE", "SECURITY") : publicDraft(),
                    !security,
                    id);
            return List.of();
        });

        fileWhatIsDue(id);

        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.QUEUED);
        fileWhatIsDue(id);
        var privateReport = filings.findById(id).orElseThrow();
        assertThat(privateReport.getRoute()).isEqualTo(FilingRoute.PRIVATE);
        assertThat(privateReport.getReason()).isEqualTo(security ? FilingReason.SECURITY : FilingReason.REDACTION);
        assertThat(privateReport.isAllowPublic()).isTrue();
        assertThat(privateReport.isRiskLatch()).isTrue();
        verify(issues, never()).create(any(), anyString(), anyString(), any());
    }

    @Test
    void shouldWithdrawPermissionWhenTheReporterReachesTheDailyPublicLimit() {
        UUID id = report();
        heldForPublic(id);
        jdbc.update("""
                WITH earlier AS (
                    INSERT INTO product_feedback (id, account_id, kind, message, created_at, submission_minute)
                    SELECT gen_random_uuid(), ?, 'BUG', 'Earlier report', now(), now() - n * interval '1 minute'
                      FROM generate_series(1, ?) n RETURNING id
                )
                INSERT INTO product_feedback_filing (feedback_id, state, route, allow_public, risk_latch, attempt,
                        next_attempt_at, input_tokens, output_tokens, created_at, updated_at, file_disclosed, first_attempt_at)
                SELECT id, 'HANDED_OVER', 'PUBLIC', true, false, 1, now(), 0, 0, now(), now(), true, now() FROM earlier
                """, reporterOf(id), FilingService.PUBLIC_PER_ACCOUNT_DAILY);

        fileWhatIsDue(id);

        var rerouted = filings.findById(id).orElseThrow();
        assertThat(rerouted.getRoute()).isEqualTo(FilingRoute.PRIVATE);
        assertThat(rerouted.getReason()).isEqualTo(FilingReason.OPTED_OUT);
        assertThat(rerouted.isAllowPublic()).isFalse();
    }

    @Test
    void shouldRequireTheDraftAtThePublicWrite() {
        UUID id = report();
        heldForPublic(id);
        when(issues.issueTypes(PUBLIC_REPOSITORY)).thenAnswer(call -> {
            jdbc.update("UPDATE product_feedback_filing SET drafted_at = NULL WHERE feedback_id = ?", id);
            return List.of();
        });

        fileWhatIsDue(id);

        verify(issues).issueTypes(PUBLIC_REPOSITORY);
        verify(issues, never()).create(any(), anyString(), anyString(), any());
        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.QUEUED);
    }

    /** The reporter's last change commits after every read of the attempt and before its write starts. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldNotFilePublicWhenTheChoiceChangesJustBeforeTheWriteStarts(boolean staysPublic) {
        Account reporter = newReporter();
        UUID id = send(reporter, true);
        heldForPublic(id);
        storeMention(id, "synthetic-reporter");
        when(issues.isPrivate(any())).thenReturn(Optional.of(true));
        when(issues.issueTypes(any())).thenReturn(List.of());
        jdbc.update(
                "UPDATE product_feedback_filing SET next_attempt_at = ?, filed_after = ? WHERE feedback_id = ?",
                Timestamp.from(Instant.EPOCH),
                Timestamp.from(Instant.EPOCH),
                id);
        FilingService target = AopTestUtils.getUltimateTargetObject(filing);
        ReflectionTestUtils.setField(target, "lastWrite", Instant.EPOCH);
        target.fileDue();
        String lane = "file_issue:" + id;
        var late = changesBeforeItsWrite(
                fileAdapter,
                () -> reports.updateSharing(
                        Objects.requireNonNull(reporter.getId()),
                        new FilingDTOs.UpdateProductFeedbackSharingDTO(staysPublic, false)));

        var result = ActionTestSupport.runLane(executor, jdbc, lane, late).orElseThrow();

        verify(issues, never()).create(any(), anyString(), anyString(), any());
        assertThat(result).isEqualTo(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
        assertThat(reports.mine(Objects.requireNonNull(reporter.getId()), false)
                        .getFirst()
                        .issueUrl())
                .isNull();
        doReturn(new ProductFeedbackIssues.Issue(97, "I_97", "https://github.com/acme/feedback/issues/97"))
                .when(issues)
                .create(any(), anyString(), anyString(), any());
        // The report is routed again. A private route takes one pass more than a public one.
        fileWhatIsDue(id);
        fileWhatIsDue(id);

        var body = ArgumentCaptor.forClass(String.class);
        verify(issues, times(1))
                .create(eq(staysPublic ? PUBLIC_REPOSITORY : PRIVATE_REPOSITORY), anyString(), body.capture(), any());
        assertThat(body.getValue()).doesNotContain("synthetic-reporter", "Reported by");
        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.HANDED_OVER);
    }

    /** The adapter itself, with a change that another request commits just before its write starts. */
    private static ActionAdapter changesBeforeItsWrite(ActionAdapter adapter, Runnable change) {
        var late = mock(ActionAdapter.class, delegatesTo(adapter));
        doAnswer(call -> {
                    ActionAttempt attempt = call.getArgument(0);
                    return adapter.execute(new ActionAttempt(
                            attempt.id(),
                            attempt.workspaceId(),
                            attempt.kind(),
                            attempt.idempotencyKey(),
                            attempt.deliveryKey(),
                            attempt.payload(),
                            attempt.attempt(),
                            attempt.epoch(),
                            attempt.writeStarted(),
                            attempt.lookFirst(),
                            attempt.readbackRef(),
                            proof -> {
                                change.run();
                                return attempt.fence().beginWrite(proof);
                            },
                            attempt.nativeRecipient()));
                })
                .when(late)
                .execute(any());
        return late;
    }

    private void storeMention(UUID id, String login) {
        jdbc.update("UPDATE product_feedback_filing SET mention_login = ? WHERE feedback_id = ?", login, id);
    }

    @Test
    void shouldEndAnExpandedFallbackTitleWithoutBlockingTheNextReport() {
        UUID oversized = privateReportDue();
        String message = "#1 ".repeat(60).strip();
        jdbc.update("UPDATE product_feedback SET message = ? WHERE id = ?", message, oversized);
        jdbc.update(
                "UPDATE product_feedback_filing SET draft = ? WHERE feedback_id = ?",
                routing.write(Fallback.of(ProductFeedback.Kind.BUG, message)),
                oversized);
        when(issues.create(any(), anyString(), anyString(), any()))
                .thenThrow(new ProductFeedbackIssues.Refused("422 title too long"));
        fileDueAndDrain();
        var stopped = filings.findById(oversized).orElseThrow();
        assertThat(stopped.getState()).isEqualTo(FilingState.STOPPED);
        assertThat(stopped.getReason()).isEqualTo(FilingReason.GITHUB_REFUSED);
        assertThat(stopped.getIssueTitle())
                .isEqualTo("issue 1 ".repeat(60).strip())
                .hasSizeGreaterThan(300);

        UUID next = privateReportDue();
        doReturn(new ProductFeedbackIssues.Issue(93, "I_93", "https://github.com/acme/feedback-private/issues/93"))
                .when(issues)
                .create(any(), anyString(), anyString(), any());
        fileDueAndDrain();
        assertThat(filings.findById(next).orElseThrow().getState()).isEqualTo(FilingState.HANDED_OVER);
    }

    @Test
    void shouldFileAReportOnceAfterSilentModeEndsHoweverLongItWaited() {
        UUID id = privateReportDue();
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

        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.HANDED_OVER);
        assertThat(adminItem(id).heldBySilentMode()).isFalse();
        verify(issues, times(1)).create(any(), anyString(), anyString(), any());
    }

    @Test
    void shouldKeepAHandedOverReportWaitingWithoutSpendingItsAttemptsWhenSilentModeHoldsTheWrite() {
        UUID id = privateReportDue();
        when(issues.create(any(), anyString(), anyString(), any()))
                .thenThrow(new ProductFeedbackIssues.Held("Silent Mode holds product feedback writes."));
        fileDueAndDrain();

        for (int round = 0; round <= FilingService.MAX_ATTEMPTS; round++) {
            ActionTestSupport.due(jdbc, "file_issue:" + id);
            ActionTestSupport.drain(executor, jdbc);
        }

        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.HANDED_OVER);
        doReturn(new ProductFeedbackIssues.Issue(92, "I_92", "https://github.com/acme/feedback-private/issues/92"))
                .when(issues)
                .create(any(), anyString(), anyString(), any());
        ActionTestSupport.drain(executor, jdbc);

        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.HANDED_OVER);
    }

    @Test
    void shouldFileNoSecondIssueWhenALookAfterALostAnswerFindsNothingYet() {
        UUID id = privateReportDue();
        when(issues.create(any(), anyString(), anyString(), any()))
                .thenThrow(new ProductFeedbackIssues.Unknown("read timed out", null));
        fileDueAndDrain();
        ActionTestSupport.due(jdbc, "file_issue:" + id);
        executor.runDue();
        executor.awaitIdle(ActionExecutor.LEASE);
        verify(issues, times(1)).create(any(), anyString(), anyString(), any());
        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.HANDED_OVER);

        when(issues.findByMarker(eq(PRIVATE_REPOSITORY), eq(id.toString()), any()))
                .thenReturn(Optional.of(new ProductFeedbackIssues.Issue(
                        92, "I_92", "https://github.com/acme/feedback-private/issues/92")));
        ActionTestSupport.due(jdbc, "file_issue:" + id);
        ActionTestSupport.drain(executor, jdbc);

        assertThat(issueNumber(id)).isEqualTo(92L);
        verify(issues, times(1)).create(any(), anyString(), anyString(), any());
    }

    @Test
    void shouldLookOnceMoreAndThenFileOnceWhenAnAdminRetriesAReportWhoseIssueNeverShowedUp() {
        UUID id = privateReportDue();
        when(issues.create(any(), anyString(), anyString(), any()))
                .thenThrow(new ProductFeedbackIssues.Unknown("read timed out", null));
        fileDueAndDrain();
        jdbc.update(
                "UPDATE agent_action SET attempts = max_attempts - 1 WHERE lane_key = ? AND state = 'EXECUTING'",
                "file_issue:" + id);
        ActionTestSupport.due(jdbc, "file_issue:" + id);
        ActionTestSupport.drain(executor, jdbc);
        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.STOPPED);
        clearInvocations(issues);
        doReturn(new ProductFeedbackIssues.Issue(92, "I_92", "https://github.com/acme/feedback-private/issues/92"))
                .when(issues)
                .create(any(), anyString(), anyString(), any());

        assertThat(filing.retry(id)).isTrue();
        ActionTestSupport.drain(executor, jdbc);
        verify(issues, times(1)).findByMarker(eq(PRIVATE_REPOSITORY), eq(id.toString()), any());
        verify(issues, never()).create(any(), anyString(), anyString(), any());
        // The report is routed again, and a private route takes one pass more.
        fileWhatIsDue(id);
        fileWhatIsDue(id);

        assertThat(issueNumber(id)).isEqualTo(92L);
        verify(issues, times(1)).create(any(), anyString(), anyString(), any());
    }

    @Test
    void shouldFileAReportAfterALimitOnTheCreateEnds() {
        UUID id = privateReportDue();
        when(issues.create(any(), anyString(), anyString(), any()))
                .thenThrow(limited())
                .thenReturn(new ProductFeedbackIssues.Issue(
                        92, "I_92", "https://github.com/acme/feedback-private/issues/92"));
        fileDueAndDrain();
        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.HANDED_OVER);

        ActionTestSupport.due(jdbc, "file_issue:" + id);
        ActionTestSupport.drain(executor, jdbc);

        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.HANDED_OVER);
        verify(issues, times(2)).create(any(), anyString(), anyString(), any());
    }

    private static ProductFeedbackIssues.Limited limited() {
        return new ProductFeedbackIssues.Limited(
                "limited", new ProviderReply.ThrottleException(Instant.now().plusSeconds(600)));
    }

    @Test
    void shouldPublishAReportAfterSilentModeHeldTheCommand() {
        shouldPublishAfter(new ProductFeedbackIssues.Held("Silent Mode holds product feedback writes."));
    }

    @Test
    void shouldPublishAReportAfterALimitOnTheCreateEnds() {
        shouldPublishAfter(limited());
    }

    /** GitHub did not get the create, so the next attempt creates the public issue. */
    private void shouldPublishAfter(RuntimeException notWritten) {
        UUID id = publishable();
        String lane = "file_issue:" + id;
        when(issues.create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any()))
                .thenThrow(notWritten);
        publishCommented(id);

        assertThat(ActionTestSupport.runLane(executor, jdbc, lane, fileAdapter).orElseThrow())
                .isInstanceOf(ActionResult.NotWritten.class);

        doReturn(new ProductFeedbackIssues.Issue(301, "I_301", "https://github.com/acme/feedback-public/issues/301"))
                .when(issues)
                .create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any());
        ActionTestSupport.due(jdbc, lane);
        assertThat(ActionTestSupport.runLane(executor, jdbc, lane, fileAdapter).orElseThrow())
                .isInstanceOf(ActionResult.Done.class);
        assertThat(filings.findById(id).orElseThrow().getRoute()).isEqualTo(FilingRoute.PUBLIC);
    }

    /** The waiting age drives an alert, and a report that silent mode holds is not stuck. */
    @Test
    void shouldNotCountAReportHeldBySilentModeAsWaiting() {
        UUID id = privateReportDue();
        jdbc.update(
                "UPDATE product_feedback_filing SET created_at = ? WHERE feedback_id = ?",
                Timestamp.from(Instant.EPOCH),
                id);

        assertThat(filings.oldestWaiting(true).orElseThrow().getFeedbackId()).isEqualTo(id);
        assertThat(filings.oldestWaiting(false).map(ProductFeedbackFiling::getFeedbackId))
                .isNotEqualTo(Optional.of(id));
    }

    private FeedbackDTOs.FeedbackItemDTO adminItem(UUID id) {
        return feedbackService.list(FeedbackDTOs.FeedbackFilter.ALL, PageRequest.of(0, 100)).stream()
                .filter(report -> report.id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void shouldFindTheIssueByItsMarkerInsteadOfFilingItAgainWhenGitHubsAnswerWasLost() {
        UUID id = privateReportDue();
        when(issues.create(any(), anyString(), anyString(), any()))
                .thenThrow(new ProductFeedbackIssues.Unknown("read timed out", null));
        fileDueAndDrain();
        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.HANDED_OVER);
        String claimedTitle = filings.findById(id).orElseThrow().getIssueTitle();
        String claimedText = filings.findById(id).orElseThrow().getIssueText();
        assertThat(claimedTitle).isNotBlank();
        assertThat(claimedText).isNotBlank();

        when(issues.findByMarker(eq(PRIVATE_REPOSITORY), eq(id.toString()), any()))
                .thenReturn(Optional.of(new ProductFeedbackIssues.Issue(
                        92, "I_92", "https://github.com/acme/feedback-private/issues/92")));
        jdbc.update(
                "UPDATE agent_action SET leased_until = now() - interval '1 second'"
                        + " WHERE lane_key = ? AND state = 'EXECUTING'",
                "file_issue:" + id);
        ActionTestSupport.drain(executor, jdbc);
        executor.runDue();

        verify(issues, times(1)).create(any(), anyString(), anyString(), any());
        var filed = filings.findById(id).orElseThrow();
        assertThat(filed.getState()).isEqualTo(FilingState.HANDED_OVER);
        assertThat(issueNumber(id)).isEqualTo(92L);
        assertThat(filed.getIssueTitle()).isEqualTo(claimedTitle);
        assertThat(filed.getIssueText()).isEqualTo(claimedText);
    }

    @Test
    void shouldAnswerEachPublishOfAReportTheReporterKeptPrivateOnceAndForgetTheCommand() {
        UUID id = filedPrivately();
        publishCommented(id);

        ActionTestSupport.drain(executor, jdbc);
        ActionTestSupport.drain(executor, jdbc);

        var answer = ArgumentCaptor.forClass(String.class);
        verify(updates, times(1)).comment(eq(PRIVATE_REPOSITORY), eq(92L), answer.capture());
        assertThat(answer.getValue()).contains("The reporter did not allow public");
        assertThat(filings.findById(id).orElseThrow().getPublishRequestedBy()).isNull();

        publishCommented(
                id, 1_002L, new ProductFeedbackIssues.Comment(1_001L, "app", true, answer.getValue(), Instant.now()));
        ActionTestSupport.drain(executor, jdbc);

        verify(updates, times(2))
                .comment(eq(PRIVATE_REPOSITORY), eq(92L), contains("The reporter did not allow public"));
        verify(issues, never()).create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any());
    }

    @Test
    void shouldHoldAPublishWhileFilingIsPausedAndAnswerItAfterTheResume() {
        UUID id = filedPrivately();
        publishCommented(id);
        ProductFeedbackDestination paused = destination();
        paused.setPaused(true);
        destinationRows.save(paused);

        ActionTestSupport.drain(executor, jdbc);

        verify(updates, never()).comment(any(), anyLong(), anyString());
        paused.setPaused(false);
        destinationRows.save(paused);
        ActionTestSupport.drain(executor, jdbc);

        verify(updates, times(1)).comment(eq(PRIVATE_REPOSITORY), eq(92L), anyString());
    }

    @Test
    void shouldFinishAPublicationDuringPause() {
        UUID id = publishable();
        publishWithAnUnclearComment(id);
        destinationIs(true, true);

        // The comment did reach GitHub.
        var body = ArgumentCaptor.forClass(String.class);
        verify(updates).comment(eq(PRIVATE_REPOSITORY), eq(92L), body.capture());
        when(updates.states(anyList()))
                .thenReturn(List.of(new ProductFeedbackIssues.IssueState(
                        "I_92",
                        true,
                        null,
                        List.of(new ProductFeedbackIssues.Comment(1_001L, "app", true, body.getValue(), Instant.now())),
                        null)));
        ActionTestSupport.due(jdbc, "file_issue:" + id);
        assertThat(ActionTestSupport.runLane(executor, jdbc, "file_issue:" + id, fileAdapter)
                        .orElseThrow())
                .isInstanceOf(ActionResult.Done.class);

        verify(updates, times(1)).comment(any(), eq(92L), anyString());
        verify(updates, times(1)).close(any(), eq(92L), eq("completed"));
        verify(issues, times(1)).create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any());
        assertThat(filings.findById(id).orElseThrow().getRoute()).isEqualTo(FilingRoute.PUBLIC);
    }

    /** The wish waits for the write that may still run, and Pause does not hold it. */
    @Test
    void shouldKeepTheReportersWishForAPrivateIssueWhileAPublicationMayStillWrite() {
        UUID id = publishable();
        long reporter = reporterOf(id);
        when(updates.transfer(any(), eq(PRIVATE_REPOSITORY)))
                .thenReturn(new ProductFeedbackIssues.Issue(
                        88, "I_88", "https://github.com/acme/feedback-private/issues/88"));
        publishWithAnUnclearComment(id);
        destinationIs(true, true);

        assertThatThrownBy(() -> reports.makePrivate(reporter, id))
                .isInstanceOfSatisfying(ResponseStatusException.class, kept -> {
                    assertThat(kept.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(kept.getReason()).contains("has not confirmed the move yet");
                });
        assertThat(filings.findById(id).orElseThrow().getPublishRequestedBy()).isNull();
        verify(updates, never()).transfer(any(), any());

        ActionTestSupport.drain(executor, jdbc);

        var moved = filings.findById(id).orElseThrow();
        assertThat(moved.getRoute()).isEqualTo(FilingRoute.PRIVATE);
        assertThat(moved.isAllowPublic()).isFalse();
        assertThat(issueNumber(id)).isEqualTo(88L);
        verify(updates, times(1)).transfer(PUBLISHED, PRIVATE_REPOSITORY);
        verify(updates, times(1)).comment(any(), eq(92L), anyString());
        verify(updates, never()).close(any(), anyLong(), anyString());
        verify(issues, times(1)).create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any());
    }

    /** The publication records its public issue, but not whether its comment reached GitHub. */
    private void publishWithAnUnclearComment(UUID id) {
        when(issues.create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any()))
                .thenReturn(PUBLISHED);
        doThrow(new ProductFeedbackIssues.Unknown("comment timed out", null))
                .when(updates)
                .comment(any(), eq(92L), anyString());
        publishCommented(id);
        assertThat(ActionTestSupport.runLane(executor, jdbc, "file_issue:" + id, fileAdapter)
                        .orElseThrow())
                .isInstanceOf(ActionResult.Reread.class);
        var known = filings.findById(id).orElseThrow();
        assertThat(known.getRoute()).as("known before the comment").isEqualTo(FilingRoute.PUBLIC);
        assertThat(issueNumber(id)).isEqualTo(301L);
        assertThat(known.getPublishRequestedBy()).isEqualTo("maintainer");
    }

    @Test
    void shouldHoldBackANewPublicationUntilPauseEnds() {
        UUID id = publishable();
        String lane = "file_issue:" + id;
        when(issues.create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any()))
                .thenReturn(PUBLISHED);
        publishCommented(id);
        destinationIs(true, true);

        assertThat(ActionTestSupport.runLane(executor, jdbc, lane, fileAdapter).orElseThrow())
                .isInstanceOf(ActionResult.Defer.class);
        verify(issues, never()).create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any());

        destinationIs(false, true);
        ActionTestSupport.due(jdbc, lane);
        ActionTestSupport.drain(executor, jdbc);

        assertThat(filings.findById(id).orElseThrow().getRoute()).isEqualTo(FilingRoute.PUBLIC);
    }

    /** Each command has the action of the issue that it publishes, so a move cannot take the command that follows it. */
    @Test
    void shouldAnswerAPublishThatComesAfterAMoveWithItsOwnAction() {
        UUID id = publishable();
        long reporter = reporterOf(id);
        when(updates.transfer(any(), eq(PRIVATE_REPOSITORY)))
                .thenReturn(new ProductFeedbackIssues.Issue(
                        88, "I_88", "https://github.com/acme/feedback-private/issues/88"));
        publishWithAnUnclearComment(id);
        assertThat(adminItem(id).visibility()).isEqualTo(FilingDTOs.ReportVisibility.PUBLIC);
        assertThatThrownBy(() -> reports.makePrivate(reporter, id)).isInstanceOf(ResponseStatusException.class);
        assertThat(adminItem(id).visibility()).isEqualTo(FilingDTOs.ReportVisibility.PUBLIC);

        followComment(id, "I_301", 1_001L);
        assertThat(filings.findById(id).orElseThrow().getPublishRequestedBy())
                .as("the issue is still public")
                .isNull();
        ActionTestSupport.drain(executor, jdbc);
        assertThat(issueNumber(id)).isEqualTo(88L);

        reports.allowPublic(reporter, id, true);
        when(issues.create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any()))
                .thenReturn(new ProductFeedbackIssues.Issue(
                        302, "I_302", "https://github.com/acme/feedback-public/issues/302"));
        followComment(id, "I_88", 1_002L);
        assertThat(filings.findById(id).orElseThrow().getPublishRequestedBy()).isEqualTo("maintainer");
        ActionTestSupport.drain(executor, jdbc);

        assertThat(issueNumber(id)).isEqualTo(302L);
        assertThat(filings.findById(id).orElseThrow().getRoute()).isEqualTo(FilingRoute.PUBLIC);
        verify(updates).comment(any(), eq(88L), contains("Published as acme/feedback-public#302"));
        assertThat(rows.of(id))
                .extracting(action -> rows.place(action).number())
                .containsExactly(92L, 88L, 302L);
    }

    @Test
    void shouldPublishAReportTheReporterAllowedAsOnePublicIssueAndCloseThePrivateOne() {
        UUID id = publishable();
        when(issues.create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any()))
                .thenReturn(new ProductFeedbackIssues.Issue(
                        301, "I_301", "https://github.com/acme/feedback-public/issues/301"));
        publishCommented(id);

        ActionTestSupport.drain(executor, jdbc);

        verify(issues, times(1)).create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any());
        verify(updates, times(1))
                .comment(eq(PRIVATE_REPOSITORY), eq(92L), contains("Published as acme/feedback-public#301"));
        verify(updates, times(1)).close(PRIVATE_REPOSITORY, 92L, "completed");
        var published = filings.findById(id).orElseThrow();
        assertThat(published.getRoute()).isEqualTo(FilingRoute.PUBLIC);
        assertThat(issueNumber(id)).isEqualTo(301L);
        assertThat(adminItem(id).visibility()).isEqualTo(FilingDTOs.ReportVisibility.PUBLIC);
        assertThat(published.getIssueTitle()).isEqualTo("The list jumps");
        assertThat(published.getIssueText()).contains("The list jumps when it loads", "The list stays in place");
        assertThat(published.getPublishRequestedBy()).isNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKnowThePublicIssueWhenGitHubRefusesToChangeThePrivateOne(boolean comment) {
        UUID id = publishable();
        when(issues.create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any()))
                .thenReturn(new ProductFeedbackIssues.Issue(
                        301, "I_301", "https://github.com/acme/feedback-public/issues/301"));
        var refused = doThrow(new ProductFeedbackIssues.Refused("410 gone")).when(updates);
        if (comment) refused.comment(any(), anyLong(), anyString());
        else refused.close(any(), anyLong(), anyString());
        publishCommented(id);

        ActionTestSupport.drain(executor, jdbc);

        var published = filings.findById(id).orElseThrow();
        assertThat(published.getRoute()).isEqualTo(FilingRoute.PUBLIC);
        assertThat(issueNumber(id)).isEqualTo(301L);
        assertThat(rows.of(id))
                .extracting(action -> rows.place(action).number())
                .containsExactly(92L, 301L);
        assertThat(published.getPublishRequestedBy()).isNull();
        verify(updates, times(1)).comment(any(), eq(92L), anyString());
        verify(updates, times(1)).close(any(), eq(92L), eq("completed"));
    }

    @Test
    void shouldEndAPublishAfterOneAttemptWhenGitHubRefusesThePublicIssue() {
        UUID id = publishable();
        when(issues.create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any()))
                .thenThrow(new ProductFeedbackIssues.Refused("422 validation failed"));
        publishCommented(id);

        ActionTestSupport.drain(executor, jdbc);
        ActionTestSupport.drain(executor, jdbc);

        verify(issues, times(1)).create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any());
        assertThat(jdbc.queryForMap(
                        "SELECT state, stop_reason, attempts FROM agent_action WHERE idempotency_key = ?",
                        publication(id)))
                .containsEntry("state", "FAILED")
                .containsEntry("stop_reason", "REJECTED")
                .containsEntry("attempts", 1);
        var kept = filings.findById(id).orElseThrow();
        assertThat(kept.getRoute()).isEqualTo(FilingRoute.PRIVATE);
        assertThat(kept.getPublishRequestedBy())
                .as("a maintainer can publish again")
                .isNull();
    }

    @Test
    void shouldAnswerInsteadOfPublishingWhenTheReporterKeepsTheReportPrivateDuringTheCommand() {
        UUID id = publishable();
        when(issues.issueTypes(PUBLIC_REPOSITORY)).thenAnswer(call -> {
            reports.allowPublic(reporterOf(id), id, false);
            return List.of();
        });
        publishCommented(id);

        ActionTestSupport.drain(executor, jdbc);

        verify(issues, never()).create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any());
        verify(updates, times(1))
                .comment(eq(PRIVATE_REPOSITORY), eq(92L), contains("The reporter did not allow public"));
        verify(updates, never()).close(any(), anyLong(), anyString());
        var kept = filings.findById(id).orElseThrow();
        assertThat(kept.getRoute()).isEqualTo(FilingRoute.PRIVATE);
        assertThat(kept.getPublishRequestedBy()).isNull();
    }

    @Test
    void shouldFindThePublicIssueByItsMarkerInsteadOfPublishingItAgainWhenGitHubsAnswerWasLost() {
        UUID id = publishable();
        when(issues.create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any()))
                .thenThrow(new ProductFeedbackIssues.Unknown("read timed out", null));
        publishCommented(id);
        ActionTestSupport.drain(executor, jdbc);

        when(issues.findByMarker(
                        eq(PUBLIC_REPOSITORY),
                        eq(IssueRenderer.promotionMarker(id, "I_92").toString()),
                        any()))
                .thenReturn(Optional.of(new ProductFeedbackIssues.Issue(
                        301, "I_301", "https://github.com/acme/feedback-public/issues/301")));
        jdbc.update(
                "UPDATE agent_action SET leased_until = now() - interval '1 second'"
                        + " WHERE lane_key = ? AND state = 'EXECUTING'",
                "file_issue:" + id);
        executor.runDue();

        verify(issues, times(1)).create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any());
        var recovered = filings.findById(id).orElseThrow();
        assertThat(issueNumber(id)).isEqualTo(301L);
        assertThat(recovered.getIssueTitle()).isNull();
        assertThat(recovered.getIssueText()).isNull();
    }

    @Test
    void shouldShowAnUnconfirmedFirstPublicWriteWhileTheRestoreHasNoPlace() {
        UUID id = report();
        heldForPublic(id);
        jdbc.update("UPDATE product_feedback_filing SET state = 'HANDED_OVER' WHERE feedback_id = ?", id);
        rows.heldByRestore(id, IssueActionKeys.key(id), null, reporterOf(id));
        assertThat(adminItem(id).visibility()).isEqualTo(FilingDTOs.ReportVisibility.UNKNOWN);
        assertThat(reports.mine(reporterOf(id), false).getFirst().visibility())
                .isEqualTo(FilingDTOs.ReportVisibility.UNKNOWN);
    }

    @Test
    void shouldAllowOnlyWithdrawalWhenARestoreHoldsAPublicationWithoutAPlace() {
        UUID id = publishable();
        long reporter = reporterOf(id);
        UUID action =
                rows.heldByRestore(id, IssueActionKeys.key(IssueRenderer.promotionMarker(id, "I_92")), null, reporter);

        var shown = reports.mine(reporter, false).getFirst();
        assertThat(shown.visibility()).isEqualTo(FilingDTOs.ReportVisibility.UNKNOWN);
        assertThat(shown.canAllowPublic()).isTrue();
        assertThat(adminItem(id).visibility()).isEqualTo(shown.visibility());
        var withdrawn = reports.allowPublic(reporter, id, false);
        assertThat(withdrawn.allowPublic()).isFalse();
        assertThat(withdrawn.canAllowPublic()).isFalse();
        assertThatThrownBy(() -> reports.allowPublic(reporter, id, true)).isInstanceOf(ResponseStatusException.class);

        jdbc.update("""
                UPDATE agent_action SET state = 'UNCERTAIN', stop_reason = 'RESTORE_UNPROVEN', seen = 'UNKNOWN',
                       restore_outcome = 'UNPROVEN', payload = NULL, ended_at = now() WHERE id = ?
                """, action);
        var stopped = reports.mine(reporter, false).getFirst();
        assertThat(stopped.visibility()).isEqualTo(FilingDTOs.ReportVisibility.UNKNOWN);
        assertThat(stopped.canAllowPublic()).isFalse();
        assertThat(adminItem(id).visibility()).isEqualTo(stopped.visibility());
        assertThatThrownBy(() -> reports.allowPublic(reporter, id, true)).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void shouldKeepTheReportPrivateWhenGitHubDidNotConfirmTheRefusalComment() {
        UUID id = publishable();
        long reporter = reporterOf(id);
        rows.unclearComment(id, IssueActionKeys.key(IssueRenderer.promotionMarker(id, "I_92")), reporter);

        assertThat(reports.mine(reporter, false).getFirst().visibility())
                .isEqualTo(FilingDTOs.ReportVisibility.PRIVATE);
        assertThat(adminItem(id).visibility()).isEqualTo(FilingDTOs.ReportVisibility.PRIVATE);
    }

    @Test
    void shouldLookForAnUncertainPublishSinceTheFirstFilingAttemptWhenAMaintainerAsksAgain() {
        UUID id = publishable();
        when(issues.create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any()))
                .thenThrow(new ProductFeedbackIssues.Unknown("read timed out", null));
        publishCommented(id, 1_000L);
        var requested = adminItem(id);
        assertThat(requested.visibility()).isEqualTo(FilingDTOs.ReportVisibility.PRIVATE);
        assertThat(requested.issueNumber()).isEqualTo(92L);
        assertThat(reports.mine(reporterOf(id), false).getFirst().visibility()).isEqualTo(requested.visibility());

        ActionTestSupport.drain(executor, jdbc);
        var pending = reports.mine(reporterOf(id), false).getFirst();
        assertThat(pending.visibility()).isEqualTo(FilingDTOs.ReportVisibility.UNKNOWN);
        assertThat(adminItem(id).issueNumber()).isNull();
        assertThat(pending.state()).isEqualTo(FilingDTOs.ReportState.FILING);
        assertThat(pending.route()).isEqualTo(FilingDTOs.ReportRoute.PUBLIC);
        assertThat(pending.issueUrl()).isNull();
        // Before every command: a restore can lose a command and its date, but not the filing's first attempt.
        Instant first =
                Objects.requireNonNull(filings.findById(id).orElseThrow().getFirstAttemptAt());
        jdbc.update(
                "UPDATE agent_action SET attempts = max_attempts - 1 WHERE lane_key = ? AND state = 'EXECUTING'",
                "file_issue:" + id);
        ActionTestSupport.due(jdbc, "file_issue:" + id);
        ActionTestSupport.drain(executor, jdbc);
        assertThat(filings.findById(id).orElseThrow().getPublishRequestedBy())
                .as("the uncertain command is released")
                .isNull();
        var unknown = reports.mine(reporterOf(id), false).getFirst();
        assertThat(unknown.state()).isEqualTo(FilingDTOs.ReportState.STOPPED);
        assertThat(unknown.visibility()).isEqualTo(FilingDTOs.ReportVisibility.UNKNOWN);
        assertThat(unknown.route()).isEqualTo(FilingDTOs.ReportRoute.PUBLIC);
        assertThat(unknown.issueUrl()).isNull();

        publishCommented(id, 1_001L);
        ActionTestSupport.drain(executor, jdbc);

        verify(issues, atLeastOnce())
                .findByMarker(
                        eq(PUBLIC_REPOSITORY),
                        eq(IssueRenderer.promotionMarker(id, "I_92").toString()),
                        eq(first));
    }

    /** The reporter's choice ends the command, also when they allow public again before its next attempt. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEndAPublishWhenTheReporterMakesTheIssuePrivateBeforeItsCommentAndClose(boolean allowedAgain) {
        UUID id = publishable();
        String lane = "file_issue:" + id;
        long reporter = reporterOf(id);
        when(issues.findByMarker(
                        eq(PUBLIC_REPOSITORY),
                        eq(IssueRenderer.promotionMarker(id, "I_92").toString()),
                        any()))
                .thenReturn(Optional.of(PUBLISHED));
        when(updates.transfer(any(), eq(PRIVATE_REPOSITORY)))
                .thenReturn(new ProductFeedbackIssues.Issue(
                        88, "I_88", "https://github.com/acme/feedback-private/issues/88"));
        publishCommented(id);
        // The attempt records the public issue that it finds and stops before the comment.
        var stopped = changesBeforeItsWrite(fileAdapter, () -> {
            throw new IllegalStateException("the database is away");
        });
        assertThat(ActionTestSupport.runLane(executor, jdbc, lane, stopped).orElseThrow())
                .isInstanceOf(ActionResult.Retry.class);
        assertThat(filings.findById(id).orElseThrow().getRoute()).isEqualTo(FilingRoute.PUBLIC);

        reports.makePrivate(reporter, id);
        if (allowedAgain) reports.allowPublic(reporter, id, true);
        ActionTestSupport.drain(executor, jdbc);

        verify(issues, never()).create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any());
        verify(updates, never()).comment(any(), anyLong(), anyString());
        verify(updates, never()).close(any(), anyLong(), anyString());
        var kept = filings.findById(id).orElseThrow();
        assertThat(kept.getRoute()).isEqualTo(FilingRoute.PRIVATE);
        assertThat(issueNumber(id)).isEqualTo(88L);
        assertThat(kept.getPublishRequestedBy()).isNull();
        assertThat(publishAction(id)).containsEntry("state", "DONE").containsEntry("stop_reason", "COMPLETED");
    }

    @Test
    void shouldReleaseThePublishThatCannotConfirmTheCloseOfThePrivateIssue() {
        UUID id = publishable();
        when(issues.create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any()))
                .thenReturn(PUBLISHED);
        doThrow(new ProductFeedbackIssues.Unknown("close timed out", null))
                .when(updates)
                .close(any(), anyLong(), anyString());
        publishCommented(id);
        jdbc.update(
                "UPDATE agent_action SET attempts = max_attempts - 1 WHERE lane_key = ? AND state = 'ADMITTED'",
                "file_issue:" + id);

        ActionTestSupport.drain(executor, jdbc);

        assertThat(publishAction(id)).containsEntry("state", "UNCERTAIN");
        var shown = reports.mine(reporterOf(id), false).getFirst();
        assertThat(shown.visibility()).isEqualTo(FilingDTOs.ReportVisibility.PUBLIC);
        assertThat(shown.canMakePrivate()).isTrue();
        assertThat(shown.issueUrl()).isEqualTo(PUBLISHED.url());
        assertThat(adminItem(id).visibility()).isEqualTo(shown.visibility());
        var published = filings.findById(id).orElseThrow();
        assertThat(published.getRoute()).isEqualTo(FilingRoute.PUBLIC);
        assertThat(issueNumber(id)).isEqualTo(301L);
        assertThat(published.getPublishRequestedBy()).isNull();
        when(updates.transfer(PUBLISHED, PRIVATE_REPOSITORY))
                .thenThrow(new ProductFeedbackIssues.Unknown("move timed out", null));
        long reporter = reporterOf(id);
        assertThatThrownBy(() -> reports.makePrivate(reporter, id)).isInstanceOf(ResponseStatusException.class);
        jdbc.update(
                "UPDATE agent_action SET attempts = max_attempts - 1 WHERE lane_key = ? AND state = 'EXECUTING'",
                IssueActionKeys.lane(id));
        ActionTestSupport.due(jdbc, IssueActionKeys.lane(id));
        ActionTestSupport.drain(executor, jdbc);

        var moved = reports.mine(reporter, false).getFirst();
        assertThat(moved.state()).isEqualTo(FilingDTOs.ReportState.STOPPED);
        assertThat(moved.visibility()).isEqualTo(FilingDTOs.ReportVisibility.UNKNOWN);
        assertThat(moved.issueUrl()).isNull();
        assertThat(adminItem(id).issueUrl()).isEqualTo(PUBLISHED.url());
        assertThat(adminItem(id).issueNumber()).isEqualTo(301L);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepBothIssuesWithinReachWhenTheAccountIsErasedDuringAPublish(boolean recorded) {
        UUID id = publishable();
        long reporter = reporterOf(id);
        if (recorded) {
            when(issues.create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any()))
                    .thenReturn(PUBLISHED);
            doAnswer(comment -> {
                        competingWriter(() -> feedbackErasure.eraseAccount(reporter));
                        return null;
                    })
                    .when(updates)
                    .comment(any(), eq(92L), anyString());
        } else {
            when(issues.create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any()))
                    .thenAnswer(create -> {
                        competingWriter(() -> feedbackErasure.eraseAccount(reporter));
                        return PUBLISHED;
                    });
        }
        publishCommented(id);

        assertThat(ActionTestSupport.runLane(executor, jdbc, "file_issue:" + id, fileAdapter)
                        .orElseThrow())
                .isInstanceOf(ActionResult.Done.class);

        assertThat(filings.findById(id)).isEmpty();
        var first = rows.get(id, rows.id(IssueActionKeys.key(id)));
        assertThat(first.wanted()).isEqualTo(Wanted.GONE);
        assertThat(rows.place(first).number()).isEqualTo(92L);
        // Erased before its number was recorded, the public issue is found by the marker of its publication.
        var second = rows.get(id, rows.id(publication(id)));
        assertThat(second.wanted()).isEqualTo(Wanted.GONE);
        assertThat(rows.place(second).repositoryId()).isEqualTo(PUBLIC_REPOSITORY.id());
        assertThat(rows.place(second).number()).isEqualTo(recorded ? 301L : null);
    }

    @Test
    void shouldOpenNoRequestWhenAMaintainerCommentsPublishOnAPublicIssue() {
        UUID id = publishable();
        when(issues.create(eq(PUBLIC_REPOSITORY), anyString(), anyString(), any()))
                .thenReturn(PUBLISHED);
        publishCommented(id);
        ActionTestSupport.drain(executor, jdbc);
        assertThat(filings.findById(id).orElseThrow().getRoute()).isEqualTo(FilingRoute.PUBLIC);

        followComment(id, "I_301", 1_001L);

        var published = filings.findById(id).orElseThrow();
        assertThat(published.getLastCommentId()).as("the comment was read").isEqualTo(1_001L);
        assertThat(published.getPublishRequestedBy()).isNull();
        assertThat(publishAction(id)).as("the first command is the only one").containsEntry("state", "DONE");
    }

    /** The action of the publication of the private issue #92. */
    private Map<String, @Nullable Object> publishAction(UUID id) {
        return jdbc.queryForMap(
                "SELECT state, stop_reason, attempts FROM agent_action WHERE idempotency_key = ?", publication(id));
    }

    private long reporterOf(UUID id) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT account_id FROM product_feedback WHERE id = ?", Long.class, id));
    }

    /** A private issue whose reporter allows public, with a current consent and a draft. */
    private UUID publishable() {
        UUID id = filedPrivately();
        jdbc.update(
                "UPDATE product_feedback_filing SET allow_public = true, drafted_at = now(), draft = ? WHERE feedback_id = ?",
                publicDraft(),
                id);
        when(updates.permission(any(), eq("maintainer"))).thenReturn("write");
        return id;
    }

    /** The 26 December migration reconstructs #22 from the filing after retention removed the action. */
    @Test
    void shouldShowTheIssuesOfThePreviousReleaseOnBothPages() throws Exception {
        var old = PostgreSQLTestContainer.createDatabase(
                "report_pages_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(old, "prod", "-feat-one-action-per-issue-of-a-report.xml");
        var source = new JdbcTemplate(new DriverManagerDataSource(old.jdbcUrl(), old.username(), old.password()));
        source.execute(new ClassPathResource("db/cutover-seeds/report-issues.seed.sql")
                .getContentAsString(StandardCharsets.UTF_8));
        String prefix = "00000000-0000-4000-8000-0000009832";
        UUID closed = UUID.fromString(prefix + "01");
        UUID published = UUID.fromString(prefix + "02");
        UUID filing = UUID.fromString(prefix + "03");
        source.update(
                "UPDATE product_feedback_filing SET issue_open = false, issue_state_reason = 'completed' WHERE feedback_id = ?",
                closed);
        source.update("UPDATE product_feedback_filing SET issue_open = NULL WHERE feedback_id = ?", published);
        assertThat(source.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE lane_key = ?",
                        Long.class,
                        IssueActionKeys.lane(published)))
                .isZero();
        PostgreSQLTestContainer.migrateDatabase(old, "prod");

        // Read the upgraded records with both services, without replacing the test server's schema.
        transactionTemplate.executeWithoutResult(status -> {
            status.setRollbackOnly();
            for (String table : List.of("account", "product_feedback", "product_feedback_filing", "agent_action")) {
                String records = source.queryForObject("SELECT jsonb_agg(r)::text FROM " + table + " r", String.class);
                jdbc.update(
                        "INSERT INTO " + table + " SELECT * FROM jsonb_populate_recordset(NULL::" + table
                                + ", ?::jsonb)",
                        records);
            }
            var mine = reports.mine(983200, false);
            var own = mine.stream()
                    .filter(item -> item.id().equals(published))
                    .findFirst()
                    .orElseThrow();
            var admin = adminItem(published);
            assertThat(own.state()).isEqualTo(FilingDTOs.ReportState.FILED);
            assertThat(own.visibility()).isEqualTo(FilingDTOs.ReportVisibility.PUBLIC);
            assertThat(own.issueNumber()).isEqualTo(22L);
            assertThat(own.issueUrl()).isEqualTo("https://github.com/upgrade/public/issues/22");
            assertThat(admin.state()).isEqualTo(own.state());
            assertThat(admin.visibility()).isEqualTo(own.visibility());
            assertThat(admin.issueUrl()).isEqualTo(own.issueUrl());
            assertThat(admin.issueNumber()).isEqualTo(own.issueNumber());
            var done = reportIssues.currentAction(published).orElseThrow();
            assertThat(done.state()).isEqualTo(ActionState.DONE);
            assertThat(fileIssues.move(
                            done.key(),
                            new FileIssueAdapter.Move(published, PRIVATE_REPOSITORY, Instant.now()),
                            983200L,
                            done.createdAt()))
                    .isPresent();
            assertThat(reportIssues.currentAction(published).orElseThrow().state())
                    .isEqualTo(ActionState.ADMITTED);
            assertPublicIssueOnBothPages(published, 22);
            assertPublicIssueOnBothPages(UUID.fromString(prefix + "08"), 28);
            assertPublicIssueOnBothPages(UUID.fromString(prefix + "09"), 29);
            // A live publication without an answer, an unclear move and an ended publication without an answer.
            for (String suffix : List.of("07", "10", "11")) {
                UUID unclear = UUID.fromString(prefix + suffix);
                var item = mine.stream()
                        .filter(report -> report.id().equals(unclear))
                        .findFirst()
                        .orElseThrow();
                assertThat(item.visibility()).as("report %s", suffix).isEqualTo(FilingDTOs.ReportVisibility.UNKNOWN);
                assertThat(item.issueUrl()).isNull();
                assertThat(adminItem(unclear).visibility()).isEqualTo(item.visibility());
            }
            var privateReport = mine.stream()
                    .filter(item -> item.id().equals(closed))
                    .findFirst()
                    .orElseThrow();
            assertThat(privateReport.state()).isEqualTo(FilingDTOs.ReportState.FILED);
            assertThat(privateReport.visibility()).isEqualTo(FilingDTOs.ReportVisibility.PRIVATE);
            assertThat(privateReport.issueUrl()).isNull();
            assertThat(privateReport.issueClosedAs()).isEqualTo("completed");
            assertThat(adminItem(closed).issueUrl()).isEqualTo("https://github.com/upgrade/private/issues/11");
            assertThat(adminItem(closed).issueClosedAs()).isEqualTo("completed");
            var waiting = mine.stream()
                    .filter(item -> item.id().equals(filing))
                    .findFirst()
                    .orElseThrow();
            assertThat(waiting.state()).isEqualTo(FilingDTOs.ReportState.FILING);
            assertThat(waiting.visibility()).isEqualTo(FilingDTOs.ReportVisibility.PRIVATE);
            assertThat(adminItem(filing).state()).isEqualTo(waiting.state());
            assertThat(adminItem(filing).visibility()).isEqualTo(waiting.visibility());
        });
    }

    private void assertPublicIssueOnBothPages(UUID id, long number) {
        var mine = reports.mine(983200, false).stream()
                .filter(item -> item.id().equals(id))
                .findFirst()
                .orElseThrow();
        assertThat(mine.visibility()).isEqualTo(FilingDTOs.ReportVisibility.PUBLIC);
        assertThat(mine.issueUrl()).isEqualTo("https://github.com/upgrade/public/issues/" + number);
        var admin = adminItem(id);
        assertThat(admin.visibility()).isEqualTo(mine.visibility());
        assertThat(admin.issueUrl()).isEqualTo(mine.issueUrl());
    }

    @Test
    void shouldListFiledClosedAndCapacityWaitingReportsInTheirAdminSlices() {
        UUID filed = filedPrivately();
        assertThat(feedbackService.list(FeedbackDTOs.FeedbackFilter.ON_GITHUB, PageRequest.of(0, 500)))
                .anyMatch(report -> report.id().equals(filed));
        assertThat(feedbackService.list(FeedbackDTOs.FeedbackFilter.OPEN, PageRequest.of(0, 500)))
                .noneMatch(report -> report.id().equals(filed));
        jdbc.update(
                "UPDATE product_feedback_filing SET issue_open = false, issue_state_reason = 'completed'"
                        + " WHERE feedback_id = ?",
                filed);
        assertThat(feedbackService.list(FeedbackDTOs.FeedbackFilter.RESOLVED, PageRequest.of(0, 500)))
                .anyMatch(report -> report.id().equals(filed));
        assertThat(feedbackService.list(FeedbackDTOs.FeedbackFilter.ON_GITHUB, PageRequest.of(0, 500)))
                .noneMatch(report -> report.id().equals(filed));

        UUID waiting = privateReportDue();
        jdbc.update("UPDATE product_feedback_filing SET state = 'DRAFT_WAITING' WHERE feedback_id = ?", waiting);
        var waitingItem = feedbackService.list(FeedbackDTOs.FeedbackFilter.IN_FLIGHT, PageRequest.of(0, 500)).stream()
                .filter(report -> report.id().equals(waiting))
                .findFirst()
                .orElseThrow();
        assertThat(waitingItem.state()).isEqualTo(FilingDTOs.ReportState.DRAFTING);
        assertThat(waitingItem.canTriage()).isFalse();
        assertThat(feedbackService.list(FeedbackDTOs.FeedbackFilter.OPEN, PageRequest.of(0, 500)))
                .noneMatch(report -> report.id().equals(waiting));
    }

    @Test
    void shouldShowAPublicRouteAsPrivateUntilTheWriteCanReachGitHub() {
        UUID id = report();
        long reporter = reporterOf(id);
        heldForPublic(id);
        jdbc.update("UPDATE product_feedback_filing SET state = 'QUEUED' WHERE feedback_id = ?", id);
        dueForLookup(id, true);
        assertThat(reports.mine(reporter, false).getFirst().visibility())
                .isEqualTo(FilingDTOs.ReportVisibility.CAN_BECOME_PUBLIC);

        setSilentMode(true);
        filing.fileDue();
        var held = adminItem(id);
        assertThat(held.heldBySilentMode()).isTrue();
        assertThat(held.visibility()).isEqualTo(FilingDTOs.ReportVisibility.CAN_BECOME_PUBLIC);

        setSilentMode(false);
        dueForLookup(id, true);
        filing.fileDue();
        assertThat(fileActions(id)).isOne();
        assertThat(reports.mine(reporter, false).getFirst().visibility())
                .isEqualTo(FilingDTOs.ReportVisibility.CAN_BECOME_PUBLIC);

        when(issues.issueTypes(PUBLIC_REPOSITORY)).thenThrow(new ProductFeedbackIssues.Refused("No access"));
        ActionTestSupport.drain(executor, jdbc);

        var stopped = adminItem(id);
        assertThat(stopped.state()).isEqualTo(FilingDTOs.ReportState.STOPPED);
        assertThat(stopped.visibility()).isEqualTo(FilingDTOs.ReportVisibility.CAN_BECOME_PUBLIC);
        verify(issues, never()).create(any(), anyString(), anyString(), any());
    }

    @Test
    void shouldShowTheWholeReportAndItsFiledCopyOnlyToItsReporterAndAdmins() {
        UUID id = filedPrivately();
        long reporter = reporterOf(id);
        String original = "The list jumps while loading. ".repeat(12).strip();
        jdbc.update("UPDATE product_feedback SET message = ? WHERE id = ?", original, id);

        var own = reports.mine(reporter, false).stream()
                .filter(report -> report.id().equals(id))
                .findFirst()
                .orElseThrow();
        assertThat(own.message()).isEqualTo(original);
        assertThat(own.state()).isEqualTo(FilingDTOs.ReportState.FILED);
        assertThat(own.route()).isEqualTo(FilingDTOs.ReportRoute.PRIVATE);
        assertThat(own.visibility()).isEqualTo(FilingDTOs.ReportVisibility.PRIVATE);
        assertThat(own.issueUrl()).isNull();
        assertThat(own.issueTitle()).isEqualTo("The list jumps");
        assertThat(own.issueText())
                .contains("The list jumps")
                .doesNotContain("Private because:", "Report " + id, "hephaestus-product-feedback:");
        assertThat(reports.mine(Objects.requireNonNull(newReporter().getId()), false))
                .noneMatch(report -> report.id().equals(id));

        var adminItem = feedbackService.list(FeedbackDTOs.FeedbackFilter.ALL, PageRequest.of(0, 100)).stream()
                .filter(report -> report.id().equals(id))
                .findFirst()
                .orElseThrow();
        assertThat(adminItem.state()).isEqualTo(FilingDTOs.ReportState.FILED);
        assertThat(adminItem.route()).isEqualTo(FilingDTOs.ReportRoute.PRIVATE);
        assertThat(adminItem.visibility()).isEqualTo(own.visibility());
        assertThat(adminItem.issueUrl()).isEqualTo("https://github.com/acme/feedback-private/issues/92");
        assertThat(adminItem.issueText()).isEqualTo(own.issueText());

        var store = personData.contributors().stream()
                .filter(contributor -> contributor.store().equals("product_feedback_filing"))
                .findFirst()
                .orElseThrow();
        var scope = new PersonScope(reporter, List.of(), List.of());
        var selected = store.select(scope);
        var exported = PersonDataBundles.records(store, selected, scope).stream()
                .filter(row -> row.path("feedback_id").asString().equals(id.toString()))
                .findFirst()
                .orElseThrow();
        assertThat(exported.path("issue_title").asString()).isEqualTo(own.issueTitle());
        assertThat(exported.path("issue_text").asString()).isEqualTo(own.issueText());
        assertThat(exported.path("issues"))
                .singleElement()
                .satisfies(issue -> assertThat(issue.path("url").asString()).isEqualTo(adminItem.issueUrl()));
        var other = new PersonScope(Objects.requireNonNull(newReporter().getId()), List.of(), List.of());
        assertThat(PersonDataBundles.records(store, store.select(other), other)).isEmpty();
        transactionTemplate.executeWithoutResult(status -> store.erase(selected, scope));
        assertThat(filings.findById(id)).isEmpty();
    }

    /** The number of the issue that the report has now. */
    private @Nullable Long issueNumber(UUID id) {
        return reportIssues.current(id).map(IssuePlace::number).orElse(null);
    }

    /** The key of the publication of the private issue #92. */
    private static String publication(UUID id) {
        return IssueActionKeys.key(IssueRenderer.promotionMarker(id, "I_92"));
    }

    /** A private issue, filed for a report whose reporter kept it private. */
    private UUID filedPrivately() {
        UUID id = privateReportDue();
        when(issues.create(any(), anyString(), anyString(), any()))
                .thenReturn(new ProductFeedbackIssues.Issue(
                        92, "I_92", "https://github.com/acme/feedback-private/issues/92"));
        fileDueAndDrain();
        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.HANDED_OVER);
        return id;
    }

    private void publishCommented(UUID id) {
        publishCommented(id, 1_000L);
    }

    /** A maintainer comments {@code /publish} on the private issue, which opens a request. */
    private void publishCommented(UUID id, long commentId, ProductFeedbackIssues.Comment... earlier) {
        followComment(id, "I_92", commentId, earlier);
        assertThat(filings.findById(id).orElseThrow().getPublishRequestedBy()).isEqualTo("maintainer");
    }

    /** A maintainer comments {@code /publish} on this issue, and the follow-up reads it. */
    private void followComment(UUID id, String issueNode, long commentId, ProductFeedbackIssues.Comment... earlier) {
        jdbc.update("UPDATE product_feedback_filing SET followed_at = NULL WHERE feedback_id = ?", id);
        when(updates.states(anyList()))
                .thenReturn(List.of(new ProductFeedbackIssues.IssueState(
                        issueNode,
                        true,
                        null,
                        Stream.concat(
                                        Stream.of(earlier),
                                        Stream.of(new ProductFeedbackIssues.Comment(
                                                commentId, "maintainer", false, "/publish", Instant.now())))
                                .toList(),
                        null)));
        ScheduledLocks.free(jdbc, FollowService.class, "followDue");
        follow.followDue();
    }

    @Test
    void shouldStopWhenGitHubRefusesTheIssue() {
        UUID id = privateReportDue();
        when(issues.create(any(), anyString(), anyString(), any()))
                .thenThrow(new ProductFeedbackIssues.Refused("422 validation failed"));

        fileDueAndDrain();

        var stopped = filings.findById(id).orElseThrow();
        assertThat(stopped.getState()).isEqualTo(FilingState.STOPPED);
        assertThat(stopped.getReason()).isEqualTo(FilingReason.GITHUB_REFUSED);
    }

    @Test
    void shouldRouteARetriedReportAgainWhenNoEarlierIssueIsOnGitHub() {
        UUID id = privateReportDue();
        when(issues.create(any(), anyString(), anyString(), any()))
                .thenThrow(new ProductFeedbackIssues.Refused("422 validation failed"));
        fileDueAndDrain();
        when(issues.findByMarker(any(), eq(id.toString()), any())).thenReturn(Optional.empty());

        assertThat(filing.retry(id)).isTrue();
        ActionTestSupport.drain(executor, jdbc);

        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.QUEUED);
    }

    @Test
    void shouldSearchThroughTheNewInstallationWhenTheRepositoryOfAStoppedReportMovedToAnotherOwner() {
        UUID id = privateReportDue();
        when(issues.create(any(), anyString(), anyString(), any()))
                .thenThrow(new ProductFeedbackIssues.Refused("404 not found"));
        fileDueAndDrain();
        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.STOPPED);
        var moved = new ProductFeedbackIssues.Repository(
                PRIVATE_REPOSITORY.id(), PRIVATE_REPOSITORY.nodeId(), "new-owner/feedback-private", 20, true);
        when(issues.repository(moved.fullName())).thenReturn(Optional.of(moved));
        when(issues.findByMarker(eq(PRIVATE_REPOSITORY), any(), any()))
                .thenThrow(new ProductFeedbackIssues.Refused("404 not found"));
        when(issues.findByMarker(eq(moved), eq(id.toString()), any()))
                .thenReturn(Optional.of(new ProductFeedbackIssues.Issue(
                        93, "I_93", "https://github.com/new-owner/feedback-private/issues/93")));
        destinationService.update(
                new UpdateProductFeedbackDestinationsDTO(
                        PUBLIC_REPOSITORY.fullName(), moved.fullName(), null, 50, false, false, false),
                Objects.requireNonNull(admin.getId()));

        assertThat(filing.retry(id)).isTrue();
        ActionTestSupport.drain(executor, jdbc);

        var row = filings.findById(id).orElseThrow();
        assertThat(row.getState()).isEqualTo(FilingState.HANDED_OVER);
        assertThat(issueNumber(id)).isEqualTo(93L);
        assertThat(row.getRepository()).isEqualTo(moved.fullName());
        assertThat(row.getInstallationId()).isEqualTo(moved.installationId());
        filings.deleteById(id);
    }

    @Test
    void shouldSearchTheRepositoryOfAStoppedReportAfterAnAdminChoseAnotherOne() {
        UUID id = privateReportDue();
        when(issues.create(any(), anyString(), anyString(), any()))
                .thenThrow(new ProductFeedbackIssues.Refused("404 not found"));
        fileDueAndDrain();
        var other = new ProductFeedbackIssues.Repository(9_402, "R_9402", "example/other-private", 21, true);
        when(issues.repository(other.fullName())).thenReturn(Optional.of(other));
        when(issues.findByMarker(eq(PRIVATE_REPOSITORY), eq(id.toString()), any()))
                .thenReturn(Optional.of(new ProductFeedbackIssues.Issue(
                        94, "I_94", "https://github.com/example/feedback-private/issues/94")));
        destinationService.update(
                new UpdateProductFeedbackDestinationsDTO(
                        PUBLIC_REPOSITORY.fullName(), other.fullName(), null, 50, false, false, false),
                Objects.requireNonNull(admin.getId()));

        assertThat(filing.retry(id)).isTrue();
        ActionTestSupport.drain(executor, jdbc);

        var row = filings.findById(id).orElseThrow();
        assertThat(row.getState()).isEqualTo(FilingState.HANDED_OVER);
        assertThat(issueNumber(id)).isEqualTo(94L);
        assertThat(row.recipient()).isEqualTo(PRIVATE_REPOSITORY);
        filings.deleteById(id);
    }

    @Test
    void shouldNotFileAReportThatWasErasedWhileItsIssueWaitedInTheOutbox() {
        Account reporter = newReporter();
        UUID id = send(reporter, true);
        heldForPublic(id);
        reports.keepPrivate(Objects.requireNonNull(reporter.getId()), id);
        when(issues.isPrivate(any())).thenReturn(Optional.of(true));
        when(issues.issueTypes(any())).thenReturn(List.of());
        jdbc.update(
                "UPDATE product_feedback_filing SET next_attempt_at = ? WHERE feedback_id = ?",
                Timestamp.from(Instant.EPOCH),
                id);
        FilingService target = AopTestUtils.getUltimateTargetObject(filing);
        ReflectionTestUtils.setField(target, "lastWrite", Instant.EPOCH);
        target.fileDue();

        feedbackErasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
        ActionTestSupport.drain(executor, jdbc);

        verify(issues, never()).create(any(), anyString(), anyString(), any());
        assertThat(rows.of(id)).singleElement().satisfies(search -> {
            assertThat(search.wanted()).isEqualTo(Wanted.GONE);
            assertThat(search.reason()).as("nothing is left for an admin").isEqualTo(ActionStopReason.ABSENT);
        });
    }

    /** A private report that filing takes next. */
    private UUID privateReportDue() {
        Account reporter = newReporter();
        UUID id = send(reporter, true);
        heldForPublic(id);
        reports.keepPrivate(Objects.requireNonNull(reporter.getId()), id);
        when(issues.isPrivate(any())).thenReturn(Optional.of(true));
        when(issues.issueTypes(any())).thenReturn(List.of());
        jdbc.update(
                "UPDATE product_feedback_filing SET next_attempt_at = ? WHERE feedback_id = ?",
                Timestamp.from(Instant.EPOCH),
                id);
        return id;
    }

    private void fileDueAndDrain() {
        FilingService target = AopTestUtils.getUltimateTargetObject(filing);
        ReflectionTestUtils.setField(target, "lastWrite", Instant.EPOCH);
        target.fileDue();
        ActionTestSupport.drain(executor, jdbc);
    }

    /** A report from before the composer named the model. */
    private UUID olderReport() {
        UUID id = savedReport(false);
        jdbc.update("UPDATE product_feedback_filing SET file_disclosed = false WHERE feedback_id = ?", id);
        return id;
    }

    private long filedAudits(UUID id) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM auth_event WHERE event_type = 'PRODUCT_FEEDBACK_FILED_BY_ADMIN'"
                        + " AND details::text LIKE ?",
                Long.class,
                "%" + id + "%"));
    }

    @Test
    void shouldMoveAnOlderReportToThePrivateRepositoryWithNoModelCall() {
        UUID id = olderReport();

        assertThat(filing.fileSaved(id, Objects.requireNonNull(admin.getId()))).isTrue();

        // ANSWERED never reaches a model. A draft run is queued when the filing enters DRAFT_QUEUED.
        ProductFeedbackFiling moved = filings.findById(id).orElseThrow();
        assertThat(moved.getState()).isEqualTo(FilingState.ANSWERED);
        assertThat(moved.getPromptInput()).isNull();

        routing.routeAnswered();

        ProductFeedbackFiling routed = filings.findById(id).orElseThrow();
        assertThat(routed.getRoute()).isEqualTo(FilingRoute.PRIVATE);
        assertThat(routed.getRepository()).isEqualTo(PRIVATE_REPOSITORY.fullName());
        assertThat(routed.getDraftedAt()).isNull();
        assertThat(routed.isAllowPublic()).isFalse();
    }

    @Test
    void shouldFileTheReportersEditWhenNoDraftComes() throws Exception {
        UUID id = olderReport();
        jdbc.update("UPDATE product_feedback_filing SET prompt_input = 'The edited text' WHERE feedback_id = ?", id);
        filing.fileSaved(id, Objects.requireNonNull(admin.getId()));

        routing.routeAnswered();

        assertThat(filings.findById(id).orElseThrow().getDraft()).contains("The edited text");
    }

    @Test
    void shouldMoveTheListedReports() {
        UUID listed = savedReport(false);
        UUID resolved = savedReport(false);
        jdbc.update("UPDATE product_feedback SET resolved_at = now() WHERE id = ?", resolved);
        webTestClient
                .get()
                .uri("/admin/product-feedback/destinations")
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + admin.getId()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.reportsToMove")
                .isEqualTo(1)
                .jsonPath("$.reportIdsToMove")
                .isEqualTo(List.of(listed.toString()));

        UUID other = savedReport(false);
        webTestClient
                .post()
                .uri("/admin/product-feedback/file-saved")
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + admin.getId()))
                .bodyValue(Map.of("reportIds", Collections.nCopies(500, listed)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.moved")
                .isEqualTo(1);

        assertThat(filings.findById(listed).orElseThrow().getState()).isEqualTo(FilingState.ANSWERED);
        assertThat(filings.findById(other).orElseThrow().getState()).isEqualTo(FilingState.SAVED);
        assertThat(filedAudits(listed)).isEqualTo(1);
    }

    @Test
    void shouldMoveEverythingOnceWhenAMoveRunsTwice() {
        UUID first = olderReport();
        UUID second = savedReport(false);
        long admin = Objects.requireNonNull(this.admin.getId());

        List<UUID> ids = List.of(first, second, first, UUID.randomUUID());
        assertThat(filing.fileAllSaved(ids, admin)).isEqualTo(2);
        assertThat(filing.fileAllSaved(ids, admin)).isZero();

        assertThat(filings.findById(first).orElseThrow().getState()).isEqualTo(FilingState.ANSWERED);
        assertThat(filings.findById(second).orElseThrow().getState()).isEqualTo(FilingState.ANSWERED);
        assertThat(filedAudits(first)).isEqualTo(1);
    }

    @Test
    void shouldResumeAnInterruptedMoveWithWhatIsLeft() {
        UUID done = savedReport(false);
        UUID left = savedReport(false);
        long admin = Objects.requireNonNull(this.admin.getId());
        filing.fileSaved(done, admin);

        assertThat(filing.fileAllSaved(List.of(done, left), admin)).isOne();

        assertThat(filings.findById(left).orElseThrow().getState()).isEqualTo(FilingState.ANSWERED);
        assertThat(filedAudits(done)).isEqualTo(1);
    }

    @Test
    void shouldMoveNothingWhilePaused() {
        UUID id = savedReport(false);
        ProductFeedbackDestination destination = destination();
        destination.setPaused(true);
        destinationRows.save(destination);

        webTestClient
                .get()
                .uri("/admin/product-feedback/destinations")
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + admin.getId()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.reportsToMove")
                .isEqualTo(0)
                .jsonPath("$.reportIdsToMove")
                .isEqualTo(List.of());

        assertThat(filing.fileAllSaved(List.of(id), Objects.requireNonNull(admin.getId())))
                .isZero();
    }

    @Test
    void shouldMarkANewReportAsDisclosed() {
        assertThat(filings.findById(report()).orElseThrow().isFileDisclosed()).isTrue();
    }

    @Test
    void shouldRefuseToFileAResolvedReport() {
        UUID id = savedReport(false);
        jdbc.update("UPDATE product_feedback SET resolved_at = now() WHERE id = ?", id);

        assertThat(filing.fileSaved(id, Objects.requireNonNull(admin.getId()))).isFalse();
    }

    @Test
    void shouldFileOnceWhenAnAdminCallsTwice() {
        UUID id = savedReport(false);
        long admin = Objects.requireNonNull(this.admin.getId());

        assertThat(filing.fileSaved(id, admin)).isTrue();
        assertThat(filing.fileSaved(id, admin)).isFalse();

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM auth_event WHERE event_type = 'PRODUCT_FEEDBACK_FILED_BY_ADMIN'"
                                + " AND details::text LIKE ?",
                        Long.class,
                        "%" + id + "%"))
                .isEqualTo(1);
    }

    @Test
    void shouldRefuseToFileWhileFilingIsPaused() {
        UUID id = savedReport(false);
        ProductFeedbackDestination destination = destination();
        destination.setPaused(true);
        destinationRows.save(destination);

        assertThat(filing.fileSaved(id, Objects.requireNonNull(admin.getId()))).isFalse();
        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.SAVED);
    }

    @Test
    void shouldRefuseToFileAReportThatIsNotSavedForTheAdmins() {
        UUID id = report();

        assertThat(filing.fileSaved(id, Objects.requireNonNull(admin.getId()))).isFalse();
        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.ANSWERED);
    }

    @Test
    void shouldOfferFilingOnlyForASavedReportWhileADestinationTakesIt() {
        UUID saved = savedReport(false);
        UUID stopped = savedReport(false);
        jdbc.update("UPDATE product_feedback_filing SET state = 'STOPPED' WHERE feedback_id = ?", stopped);

        var page = feedbackService
                .list(FeedbackDTOs.FeedbackFilter.OPEN, PageRequest.of(0, 500))
                .getContent();

        assertThat(page.stream()
                        .filter(item -> item.id().equals(saved))
                        .findFirst()
                        .orElseThrow()
                        .canFile())
                .isTrue();
        assertThat(page.stream()
                        .filter(item -> item.id().equals(stopped))
                        .findFirst()
                        .orElseThrow()
                        .canFile())
                .isFalse();
    }

    private UUID send(Account reporter, @Nullable Boolean share, @Nullable String page) {
        return feedbackService
                .add(
                        new FeedbackRequestDTO(ProductFeedback.Kind.FEEDBACK, "The list jumps", page, share),
                        Objects.requireNonNull(reporter.getId()),
                        null,
                        false)
                .id();
    }

    private long consentsOf(Account reporter) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM product_feedback_consent WHERE account_id = ?", Long.class, reporter.getId()));
    }

    @Test
    void shouldKeepAFirstReportPrivateAndRecordNoChoiceWhenNothingWasTicked() {
        Account reporter = newReporter();

        UUID id = send(reporter, false, null);

        assertThat(filings.findById(id).orElseThrow().isAllowPublic()).isFalse();
        assertThat(consentsOf(reporter)).isZero();
    }

    @Test
    void shouldTakeAFirstReportWithoutAnyAnswerAsPrivate() {
        Account reporter = newReporter();

        UUID id = send(reporter, null, null);

        assertThat(filings.findById(id).orElseThrow().isAllowPublic()).isFalse();
        assertThat(consentsOf(reporter)).isZero();
    }

    @Test
    void shouldRecordTheChoiceWhenTheBoxIsTicked() {
        Account reporter = newReporter();

        UUID id = send(reporter, true, null);

        ProductFeedbackFiling filing = filings.findById(id).orElseThrow();
        assertThat(filing.isAllowPublic()).isTrue();
        assertThat(filing.getConsentId()).isNotNull();
        assertThat(consentsOf(reporter)).isEqualTo(1);
    }

    @Test
    void shouldLeaveTheRememberedChoiceAloneWhenOneReportIsUnticked() {
        Account reporter = newReporter();
        send(reporter, true, null);
        jdbc.update(
                "UPDATE product_feedback SET submission_minute = submission_minute - interval '1 hour'"
                        + " WHERE account_id = ?",
                reporter.getId());

        UUID id = send(reporter, false, null);

        assertThat(filings.findById(id).orElseThrow().isAllowPublic()).isFalse();
        assertThat(consentsOf(reporter)).isEqualTo(1);
        assertThat(reports.sharing(Objects.requireNonNull(reporter.getId())).allowPublic())
                .isTrue();
    }

    @Test
    void shouldNotReverseAWithdrawalWithoutANewTick() {
        Account reporter = newReporter();
        reports.updateSharing(
                Objects.requireNonNull(reporter.getId()), new FilingDTOs.UpdateProductFeedbackSharingDTO(false, false));

        UUID id = send(reporter, null, null);

        assertThat(filings.findById(id).orElseThrow().isAllowPublic()).isFalse();
        assertThat(consentsOf(reporter)).isEqualTo(1);
    }

    private void filedPrivately(UUID id) {
        jdbc.update(
                "UPDATE product_feedback_filing SET state = 'HANDED_OVER', issue_open = true, route = 'PRIVATE' WHERE feedback_id = ?",
                id);
        var issue = new ProductFeedbackIssues.Issue(12, "I_12", "https://github.com/acme/feedback-private/issues/12");
        rows.filed(
                id,
                IssueActionKeys.key(id),
                IssuePlace.in(PRIVATE_REPOSITORY, Instant.now()).at(issue),
                null);
    }

    private void withNewNotice(Runnable body) {
        jdbc.update("UPDATE product_feedback_destination SET notice_version = notice_version + 1");
        try {
            body.run();
        } finally {
            jdbc.update("UPDATE product_feedback_destination SET notice_version = notice_version - 1");
        }
    }

    private int consentNotice(UUID id) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT c.notice_version FROM product_feedback_consent c"
                        + " JOIN product_feedback_filing f ON f.consent_id = c.id WHERE f.feedback_id = ?",
                Integer.class,
                id));
    }

    @Test
    void shouldRecordTheChoiceWhenAReportSentUntickedIsAllowedLater() {
        Account reporter = newReporter();
        UUID id = send(reporter, false, null);
        filedPrivately(id);

        reports.allowPublic(Objects.requireNonNull(reporter.getId()), id, true);

        ProductFeedbackFiling filing = filings.findById(id).orElseThrow();
        assertThat(filing.isAllowPublic()).isTrue();
        assertThat(filing.getConsentId()).isNotNull();
        assertThat(consentNotice(id)).isEqualTo(destination().getNoticeVersion());
        assertThat(consentsOf(reporter)).isEqualTo(1);
    }

    @Test
    void shouldRecordANewChoiceWhenAReportIsAllowedUnderANewerNotice() {
        Account reporter = newReporter();
        UUID id = send(reporter, true, null);
        filedPrivately(id);

        withNewNotice(() -> {
            reports.allowPublic(Objects.requireNonNull(reporter.getId()), id, true);

            assertThat(consentNotice(id)).isEqualTo(destination().getNoticeVersion());
            assertThat(consentsOf(reporter)).isEqualTo(2);
        });
    }

    @Test
    void shouldReuseTheCurrentChoiceWhenAReportIsAllowedAgain() {
        Account reporter = newReporter();
        UUID id = send(reporter, true, null);
        filedPrivately(id);
        long account = Objects.requireNonNull(reporter.getId());
        UUID consent = filings.findById(id).orElseThrow().getConsentId();

        reports.allowPublic(account, id, false);
        reports.allowPublic(account, id, true);

        assertThat(filings.findById(id).orElseThrow().getConsentId()).isEqualTo(consent);
        assertThat(consentsOf(reporter)).isEqualTo(1);
    }

    @Test
    void shouldRecordANewChoiceWhenAReportIsAllowedAfterAWithdrawal() {
        Account reporter = newReporter();
        UUID id = send(reporter, true, null);
        filedPrivately(id);
        long account = Objects.requireNonNull(reporter.getId());
        UUID consent = filings.findById(id).orElseThrow().getConsentId();
        reports.updateSharing(account, new FilingDTOs.UpdateProductFeedbackSharingDTO(false, false));

        reports.allowPublic(account, id, true);

        assertThat(filings.findById(id).orElseThrow().getConsentId()).isNotEqualTo(consent);
        assertThat(consentsOf(reporter)).isEqualTo(3);
    }

    @Test
    void shouldRefuseToAllowAReportWhenThereIsNoPublicRepository() {
        Account reporter = newReporter();
        UUID id = send(reporter, false, null);
        filedPrivately(id);
        ProductFeedbackDestination destination = destination();
        destination.setPublicRepository(null);
        destinationRows.save(destination);

        assertThatThrownBy(() -> reports.allowPublic(Objects.requireNonNull(reporter.getId()), id, true))
                .isInstanceOf(ResponseStatusException.class);

        assertThat(filings.findById(id).orElseThrow().isAllowPublic()).isFalse();
        assertThat(consentsOf(reporter)).isZero();
    }

    @Test
    void shouldKeepARememberedChoiceWhenAReportArrivesWithoutAnAnswer() {
        Account reporter = newReporter();
        send(reporter, true, null);
        jdbc.update(
                "UPDATE product_feedback SET submission_minute = submission_minute - interval '1 hour'"
                        + " WHERE account_id = ?",
                reporter.getId());

        UUID id = send(reporter, null, null);

        ProductFeedbackFiling filing = filings.findById(id).orElseThrow();
        assertThat(filing.isAllowPublic()).isTrue();
        assertThat(filing.getConsentId()).isNotNull();
        assertThat(consentsOf(reporter)).isEqualTo(1);
    }

    @Test
    void shouldNotCarryARememberedChoiceOverToANewerNotice() {
        Account reporter = newReporter();
        send(reporter, true, null);
        jdbc.update(
                "UPDATE product_feedback SET submission_minute = submission_minute - interval '1 hour'"
                        + " WHERE account_id = ?",
                reporter.getId());

        withNewNotice(() -> {
            UUID id = send(reporter, null, null);

            assertThat(filings.findById(id).orElseThrow().isAllowPublic()).isFalse();
            assertThat(consentsOf(reporter)).isEqualTo(1);
        });
    }

    @Test
    void shouldKeepAReportForTheAdminsEvenWhenTheHourlyGitHubLimitIsFull() {
        for (int i = 0; i < FilingService.HOURLY_LIMIT; i++)
            jdbc.update(
                    "UPDATE product_feedback_filing SET state = 'HANDED_OVER', issue_open = true, first_attempt_at = now() WHERE feedback_id = ?",
                    report());
        UUID id = report();
        jdbc.update("UPDATE product_feedback_filing SET state = 'QUEUED', route = 'ADMINS' WHERE feedback_id = ?", id);

        fileWhatIsDue(id);

        assertThat(filings.findById(id).orElseThrow().getState()).isEqualTo(FilingState.SAVED);
    }

    @Test
    void shouldKeepThePageOffEveryPublicRouteWhenNothingWasTicked() {
        UUID id = send(newReporter(), false, "/w/$workspaceSlug/activity");

        routing.routeAnswered();

        ProductFeedbackFiling routed = filings.findById(id).orElseThrow();
        assertThat(routed.getRoute()).isEqualTo(FilingRoute.PRIVATE);
        assertThat(routed.getRepository()).isEqualTo(PRIVATE_REPOSITORY.fullName());
    }

    @Test
    void shouldShowAPrivateIssueOnlyToAnInstanceAdmin() {
        Account reporter = newReporter();
        UUID id = send(reporter, false, null);
        filedPrivately(id);
        long account = Objects.requireNonNull(reporter.getId());

        assertThat(reports.mine(account, false).getFirst().issueUrl()).isNull();
        assertThat(reports.mine(account, true).getFirst().issueUrl())
                .isEqualTo("https://github.com/acme/feedback-private/issues/12");
    }

    private String publicDraft() {
        return routing.write(new Draft(
                Draft.Disposition.ISSUE,
                Draft.Type.BUG,
                "The list jumps",
                "The list jumps when it loads",
                "The list stays in place",
                List.of("Open the list"),
                "",
                "",
                List.of(),
                "",
                null,
                false,
                false,
                true,
                Draft.Confidence.HIGH));
    }

    private void heldForPublic(UUID id) {
        jdbc.update(
                "UPDATE product_feedback_filing SET state = 'HELD', route = 'PUBLIC', reason = 'NONE', drafted_at = now(), draft = ?,"
                        + " repository = ?, repository_id = ?, repository_node_id = ?, installation_id = ?"
                        + " WHERE feedback_id = ?",
                publicDraft(),
                PUBLIC_REPOSITORY.fullName(),
                PUBLIC_REPOSITORY.id(),
                PUBLIC_REPOSITORY.nodeId(),
                PUBLIC_REPOSITORY.installationId(),
                id);
    }

    private void fileWhatIsDue(UUID id) {
        jdbc.update(
                "UPDATE product_feedback_filing SET next_attempt_at = ?, filed_after = ? WHERE feedback_id = ?",
                Timestamp.from(Instant.EPOCH),
                Timestamp.from(Instant.EPOCH),
                id);
        FilingService target = AopTestUtils.getUltimateTargetObject(filing);
        ReflectionTestUtils.setField(target, "lastWrite", Instant.EPOCH);
        target.fileDue();
        ActionTestSupport.drain(executor, jdbc);
    }

    private double refusedMoves() {
        var counter = meters.find(ProductFeedbackMetrics.STEPS)
                .tags("step", "transition", "outcome", "refused")
                .counter();
        return counter == null ? 0 : counter.count();
    }

    private void destinationIs(boolean paused, boolean hasPublic) {
        ProductFeedbackDestination destination = destination();
        destination.setPaused(paused);
        destination.setPublicRepository(hasPublic ? PUBLIC_REPOSITORY.fullName() : null);
        destinationRows.save(destination);
    }

    /** A person's action that does not fit the state is refused: the row must simply stay as it was. */
    private static boolean done(Runnable action) {
        try {
            action.run();
            return true;
        } catch (ResponseStatusException refused) {
            return false;
        }
    }

    /** Real services, a seeded GitHub that refuses and loses answers, and the promises {@code FilingLifecycle} makes. */
    @Test
    void shouldKeepEveryPromiseThroughRandomEventSequences() {
        var random = new Random(20261107L);
        var written = new ArrayList<ProductFeedbackIssues.Repository>();
        var found = new ArrayList<ProductFeedbackIssues.Issue>();
        when(issues.isPrivate(any()))
                .thenAnswer(call -> Optional.of(
                        call.<ProductFeedbackIssues.Repository>getArgument(0).isPrivate()));
        when(issues.issueTypes(any())).thenReturn(List.of());
        when(issues.create(any(), anyString(), anyString(), any())).thenAnswer(call -> {
            int outcome = random.nextInt(4);
            if (outcome == 0) throw new ProductFeedbackIssues.Refused("refused");
            ProductFeedbackIssues.Repository repository = call.getArgument(0);
            var issue = new ProductFeedbackIssues.Issue(
                    written.size() + 1L,
                    "I_" + written.size(),
                    "https://github.com/" + repository.fullName() + "/issues/1");
            written.add(repository);
            found.add(issue);
            if (outcome == 1) throw new ProductFeedbackIssues.Unknown("answer lost", null);
            return issue;
        });
        when(issues.findByMarker(any(), anyString(), any()))
                .thenAnswer(call -> found.stream().findFirst());
        var statesSeen = EnumSet.noneOf(FilingState.class);
        double refusedBefore = refusedMoves();
        for (int sequence = 0; sequence < 40; sequence++) {
            written.clear();
            found.clear();
            destinationIs(false, true);
            Account reporter = newReporter();
            long account = Objects.requireNonNull(reporter.getId());
            boolean ticked = random.nextBoolean();
            UUID id = send(reporter, ticked, null);
            if (ticked) heldForPublic(id);
            boolean mayBePublic = ticked;
            boolean paused = false;
            boolean hasPublic = true;
            for (int step = 0; step < 14; step++) {
                switch (random.nextInt(8)) {
                    case 0 -> routing.routeAnswered();
                    case 1 -> fileWhatIsDue(id);
                    case 2 -> {
                        // Once kept private, a report gets no public issue unless the person allows it again.
                        if (done(() -> reports.keepPrivate(account, id)) && written.isEmpty()) mayBePublic = false;
                    }
                    case 3 -> {
                        boolean allow = random.nextBoolean();
                        try {
                            reports.allowPublic(account, id, allow);
                            mayBePublic |= allow;
                        } catch (ResponseStatusException refused) {
                            assertThat(filings.findById(id)).isPresent();
                        }
                    }
                    case 4 -> {
                        paused = !paused;
                        destinationIs(paused, hasPublic);
                    }
                    case 5 -> {
                        hasPublic = !hasPublic;
                        destinationIs(paused, hasPublic);
                    }
                    case 6 -> filing.retry(id);
                    default -> done(() -> filing.fileSaved(id, Objects.requireNonNull(admin.getId())));
                }
                ProductFeedbackFiling row = filings.findById(id).orElseThrow();
                statesSeen.add(row.getState());
                String at = "sequence " + sequence + ", step " + step + ", state " + row.getState();
                assertThat(written).as("No report has two issues: %s", at).hasSizeLessThanOrEqualTo(1);
                if (!mayBePublic)
                    assertThat(written)
                            .as("No private report is public: %s", at)
                            .allMatch(ProductFeedbackIssues.Repository::isPrivate);
                if (row.getState() == FilingState.HANDED_OVER && row.getIssueOpen() != null) {
                    assertThat(issueNumber(id)).as(at).isNotNull();
                    assertThat(written).as(at).hasSize(1);
                }
            }
            feedbackErasure.eraseAccount(account);
            assertThat(filings.findById(id)).as("Erasure wins from any state").isEmpty();
        }
        assertThat(statesSeen)
                .as("The sequences reached every place a report can wait")
                .contains(
                        FilingState.HELD,
                        FilingState.QUEUED,
                        FilingState.HANDED_OVER,
                        FilingState.SAVED,
                        FilingState.STOPPED);
        verify(issues, atLeastOnce()).findByMarker(any(), anyString(), any());
        assertThat(refusedMoves()).as("No sweeper hit a move the table refuses").isEqualTo(refusedBefore);
    }

    /** A saved report that may go public, waiting for its draft. */
    private UUID report() {
        return feedbackService
                .add(
                        new FeedbackRequestDTO(ProductFeedback.Kind.FEEDBACK, "The list jumps", null, true),
                        // A new account for each report: an account can send one report per minute.
                        Objects.requireNonNull(newReporter().getId()),
                        null,
                        false)
                .id();
    }

    private Account newReporter() {
        Account account = new Account("Trust gate reporter");
        account.setPrimaryEmail(UUID.randomUUID() + "@hephaestus.test");
        account.setPrimaryEmailVerifiedAt(Instant.now());
        return accounts.save(account);
    }
}
