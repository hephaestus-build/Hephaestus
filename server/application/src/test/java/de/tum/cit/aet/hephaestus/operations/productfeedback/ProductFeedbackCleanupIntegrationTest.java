package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.auth.AccountPurger;
import de.tum.cit.aet.hephaestus.ai.usage.contract.ReportDraftCleanup;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.commands.action.IssueActions;
import de.tum.cit.aet.hephaestus.context.commands.action.IssueActions.IssueAction;
import de.tum.cit.aet.hephaestus.context.commands.action.IssueRemovals;
import de.tum.cit.aet.hephaestus.context.commands.action.Wanted;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.CapturingJavaMailSender;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.CapturingMailTestConfiguration;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.NotificationSubscriptionService;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.UpdateNotificationPreferencesDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FeedbackDTOs.FeedbackRequestDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.ProductFeedbackCleanupActionDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.UpdateProductFeedbackDestinationsDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.adapter.ReportDeletion;
import de.tum.cit.aet.hephaestus.operations.productfeedback.adapter.ReportDeletionRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/**
 * An erased report's GitHub issues: Hephaestus scrubs what it can, then hands the rest to a maintainer with an email and
 * a Needs action entry that stays until an admin confirms the step. Only the GitHub transport is controlled.
 */
@Import(CapturingMailTestConfiguration.class)
@TestPropertySource(properties = "hephaestus.email.from=noreply@hephaestus.test")
class ProductFeedbackCleanupIntegrationTest extends AbstractProductFeedbackFilingIntegrationTest {
    private static final ProductFeedbackIssues.Repository PRIVATE_REPOSITORY =
            new ProductFeedbackIssues.Repository(41, "", "acme/feedback-private", 7, true);
    private static final ProductFeedbackIssues.Repository PUBLIC_REPOSITORY =
            new ProductFeedbackIssues.Repository(40, "R_public", "acme/feedback", 7, false);

    @Autowired
    private IssueRemoval removal;

    @Autowired
    private IssueActions actions;

    @Autowired
    private IssueRemovals removals;

    @Autowired
    private ReportIssues reportIssues;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ProductFeedbackFilingRepository filings;

    @Autowired
    private FeedbackService feedbackService;

    @Autowired
    private ReportDeletion erasure;

    @Autowired
    private FeedbackWorkspacePurgeAdapter workspacePurge;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private AccountPurger purger;

    @Autowired
    private NotificationSubscriptionService subscriptions;

    @Autowired
    private CapturingJavaMailSender mail;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private MyReportsService myReports;

    @Autowired
    private DestinationService destinationService;

    @Autowired
    private ProductFeedbackDestinationRepository destinationRows;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private ApplicationContext context;

    /** The reports whose actions the test removes again. */
    private final Set<UUID> created = new HashSet<>();
    /** The issues of the private repository by the marker in their body, which an edit removes. */
    private final Map<String, ProductFeedbackIssues.Issue> privateIssues = Collections.synchronizedMap(new HashMap<>());

    private IssueRows rows;
    private Account admin;
    private @Nullable String previousPublic;
    private @Nullable String previousPrivate;

    @BeforeEach
    void setUp() {
        mail.failWith(null);
        mail.sent().clear();
        callServicesAsTheirCaller();
        rows = new IssueRows(jdbc, actions, reportIssues, transactions);
        var organization = fixtureSql.first().bind();
        admin = organization.call(() -> account(Account.AppRole.APP_ADMIN));
        organization.run(this::prepareReports);
    }

    /** The sweeps select their own organization. A direct call takes the place of a request, which brings one. */
    private void callServicesAsTheirCaller() {
        removal = fixtureSql.asCaller(removal);
        actions = fixtureSql.asCaller(actions);
        removals = fixtureSql.asCaller(removals);
        reportIssues = fixtureSql.asCaller(reportIssues);
        transactions = fixtureSql.asCaller(transactions);
        filings = fixtureSql.asCaller(filings);
        feedbackService = fixtureSql.asCaller(feedbackService);
        erasure = fixtureSql.asCaller(erasure);
        workspacePurge = fixtureSql.asCaller(workspacePurge);
        workspaces = fixtureSql.asCaller(workspaces);
        accounts = fixtureSql.asCaller(accounts);
        subscriptions = fixtureSql.asCaller(subscriptions);
        myReports = fixtureSql.asCaller(myReports);
        destinationRows = fixtureSql.asCaller(destinationRows);
    }

    private void prepareReports() {
        var before = destinationRows.findById(ProductFeedbackDestination.SINGLETON);
        previousPublic =
                before.map(ProductFeedbackDestination::getPublicRepository).orElse(null);
        previousPrivate =
                before.map(ProductFeedbackDestination::getPrivateRepository).orElse(null);
        when(updates.states(any()))
                .thenAnswer(call -> call.<List<String>>getArgument(0).stream()
                        .map(node -> new ProductFeedbackIssues.IssueState(node, false, "not_planned", List.of(), null))
                        .toList());
        destinations(null, null);
        when(issues.findByMarker(eq(PRIVATE_REPOSITORY), anyString(), any()))
                .thenAnswer(read -> Optional.ofNullable(privateIssues.get(read.<String>getArgument(1))));
        doAnswer(edit -> {
                    long number = edit.getArgument(1);
                    privateIssues.values().removeIf(issue -> issue.number() == number);
                    return null;
                })
                .when(updates)
                .edit(eq(PRIVATE_REPOSITORY), anyLong(), anyString(), anyString());
    }

    @AfterEach
    void tearDown() {
        fixtureSql.first().bind().run(this::clearReports);
    }

    private void clearReports() {
        rows.delete(created);
        destinations(previousPublic, previousPrivate);
        subscribed(admin, false);
        mail.sent().clear();
    }

    /**
     * Runs every due removal, then one announcement. The lock's 30-second floor would skip every announcement after the
     * first, so the sweep frees the lock first; the replica test covers the lock itself.
     */
    private void sweep() {
        ActionTestSupport.drain(executor, jdbc);
        ScheduledLocks.free(jdbc, IssueRemoval.class, "announceDue");
        removal.announceDue();
    }

    /** Runs the next attempt of a removal whose last answer was unclear. A drain does not count such an action. */
    private void runAgain(UUID report, UUID marker) {
        ActionTestSupport.due(jdbc, IssueActionKeys.removalLane(report, IssueActionKeys.key(marker)));
        executor.runDue();
        executor.awaitIdle(ActionExecutor.LEASE);
    }

    @UnboundEntryPoint
    @Test
    void shouldLeaveTheEditHistoryToAMaintainerWhenAPrivateIssueIsScrubbed() throws Exception {
        UUID report = removalOf(false, 12L);

        sweep();

        verify(updates).edit(eq(PRIVATE_REPOSITORY), eq(12L), eq(IssueRemoval.ERASED), anyString());
        verify(updates).close(PRIVATE_REPOSITORY, 12L, "not_planned");
        UUID step = onlyStep(report, ManualStep.EDIT_HISTORY).id();
        assertThat(sentTo(admin)).singleElement().satisfies(message -> {
            assertThat(message.getSubject()).isEqualTo("Erased product feedback needs manual steps on GitHub");
            assertThat(body(message)).contains("/admin/feedback").contains("Needs action");
        });

        // A step that waits for a maintainer is never claimed again.
        sweep();
        verify(updates).close(PRIVATE_REPOSITORY, 12L, "not_planned");

        needsAction()
                .jsonPath("$.cleanups[?(@.id == '" + step + "')].step")
                .isEqualTo("EDIT_HISTORY")
                .jsonPath("$.cleanups[?(@.id == '" + step + "')].issueUrl")
                .isEqualTo("https://github.com/acme/feedback-private/issues/12");
    }

    @UnboundEntryPoint
    @Test
    void shouldListEveryWaitingIssueInOneEmailWhenAnErasureHandsSeveralOver() throws Exception {
        UUID first = removalOf(false, 21L);
        UUID second = removalOf(false, 22L);

        sweep();

        onlyStep(first, ManualStep.EDIT_HISTORY);
        onlyStep(second, ManualStep.EDIT_HISTORY);
        MimeMessage message = sentTo(admin).getFirst();
        assertThat(sentTo(admin)).hasSize(1);
        assertThat(message.getSubject()).isEqualTo("Erased product feedback needs manual steps on GitHub");
        assertThat(body(message))
                .contains("https://github.com/acme/feedback-private/issues/21")
                .contains("https://github.com/acme/feedback-private/issues/22");

        // Announced once: the next sweep finds nothing new to tell.
        sweep();
        assertThat(sentTo(admin)).hasSize(1);
    }

    @Test
    void shouldKeepThePrivateRepositoryWhenAPublicIssueCanStillMoveThere() {
        destinations(null, PRIVATE_REPOSITORY.fullName());
        removalOf(true, 40L);

        assertThatThrownBy(() -> destinationService.update(
                        new UpdateProductFeedbackDestinationsDTO(null, null, null, 50, false, false, false),
                        Objects.requireNonNull(admin.getId())))
                .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(refused.getReason()).startsWith("Keep a private repository");
                });
        assertThat(destinationRows.findById(ProductFeedbackDestination.SINGLETON))
                .get()
                .extracting(ProductFeedbackDestination::getPrivateRepository)
                .isEqualTo(PRIVATE_REPOSITORY.fullName());
    }

    @Test
    void shouldKeepThePrivateRepositoryWhenAFiledPublicIssueCanStillBeMadePrivate() {
        long existingPublic = filings.countByStateAndRoute(FilingState.HANDED_OVER, FilingRoute.PUBLIC);
        filedPublicReport(account(Account.AppRole.USER));
        var other = new ProductFeedbackIssues.Repository(42, "", "acme/feedback-private-2", 7, true);
        when(issues.repository(other.fullName())).thenReturn(Optional.of(other));
        destinations(null, PRIVATE_REPOSITORY.fullName());
        long adminId = Objects.requireNonNull(admin.getId());

        assertThatThrownBy(() -> destinationService.update(
                        new UpdateProductFeedbackDestinationsDTO(null, null, null, 50, false, false, false), adminId))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getReason())
                                .contains((existingPublic + 1)
                                        + (existingPublic == 0 ? " public issue" : " public issues")
                                        + " can still be made private"));

        // Replacing it is allowed: Make private moves the issue into whichever private repository is set.
        destinationService.update(
                new UpdateProductFeedbackDestinationsDTO(null, other.fullName(), null, 50, false, false, false),
                adminId);
        assertThat(destinationRows.findById(ProductFeedbackDestination.SINGLETON))
                .get()
                .extracting(ProductFeedbackDestination::getPrivateRepository)
                .isEqualTo(other.fullName());
    }

    @UnboundEntryPoint
    @Test
    void shouldHandTheIssueToAMaintainerWhenItIsUnfinishedAfterThirtyDays() {
        UUID report = removalOf(true, null);
        expire(report);

        sweep();

        verifyNoInteractions(issues, updates);
        UUID step = onlyStep(report, ManualStep.UNFINISHED).id();
        assertThat(sentTo(admin)).hasSize(1);
        needsAction()
                .jsonPath("$.cleanups[?(@.id == '" + step + "')].marker")
                .isEqualTo("hephaestus-product-feedback:" + report)
                .jsonPath("$.cleanups[?(@.id == '" + step + "')].issueNumber")
                .isEmpty();
    }

    @UnboundEntryPoint
    @Test
    void shouldHandAScrubThatKeepsFailingAfterAWriteToAMaintainerAfterThirtyDays() {
        UUID report = removalOf(false, 12L);
        doThrow(new ProductFeedbackIssues.Unknown("read timed out", null))
                .when(updates)
                .edit(eq(PRIVATE_REPOSITORY), eq(12L), anyString(), anyString());
        sweep();
        assertThat(rows.running(report)).hasSize(1);

        expire(report);
        runAgain(report, report);
        sweep();

        onlyStep(report, ManualStep.UNFINISHED);
        assertThat(sentTo(admin)).hasSize(1);
    }

    @UnboundEntryPoint
    @Test
    void shouldHandAScrubThatGitHubRefusesToAMaintainerAsOneStep() {
        UUID report = removalOf(false, 12L);
        doThrow(new ProductFeedbackIssues.Refused("The issue is locked."))
                .when(updates)
                .edit(eq(PRIVATE_REPOSITORY), eq(12L), anyString(), anyString());

        sweep();

        onlyStep(report, ManualStep.UNFINISHED);
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4})
    void shouldScrubEveryIssueOfAReportHoweverOftenItWasPublished(int publications) {
        Account reporter = account(Account.AppRole.USER);
        UUID report = published(reporter, null, publications);

        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
        sweep();

        assertEveryIssueScrubbedOnce(report, publications, 200L + publications);
        verify(issues, never()).findByMarker(any(), anyString(), any());
        assertThat(sentTo(admin)).hasSize(1);
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4})
    void shouldScrubEveryIssueOfAReportThatWasPublishedBeforeTheUpgrade(int publications) {
        Account reporter = account(Account.AppRole.USER);
        UUID report = publishedBeforeTheUpgrade(reporter, publications);

        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
        sweep();

        assertEveryIssueScrubbedOnce(report, publications, 300L + publications);
        assertThat(sentTo(admin)).hasSize(1);
    }

    @UnboundEntryPoint
    @Test
    void shouldScrubEveryIssueOfAReportWhenItsWorkspaceIsErased() {
        long workspace = workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("erased-" + UUID.randomUUID()))
                .getId();
        UUID report = published(account(Account.AppRole.USER), workspace, 2);

        workspacePurge.deleteWorkspaceData(workspace);
        sweep();

        assertEveryIssueScrubbedOnce(report, 2, 202);
        workspaces.deleteById(workspace);
    }

    @UnboundEntryPoint
    @Test
    void shouldScrubTheOneIssueOfAReportThatWasNeverPublished() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = filedPrivateReport(reporter);

        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
        sweep();

        assertThat(rows.of(report)).hasSize(1);
        assertThat(rows.place(onlyStep(report, ManualStep.EDIT_HISTORY)).number())
                .isEqualTo(12L);
    }

    @UnboundEntryPoint
    @Test
    void shouldFindThePrivateIssueOfAPublicationThatCarriesTheEarlierMarker() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = publishedBeforeTheUpgrade(reporter, 3);
        // The first publication ran before each publication got its own marker.
        privateIssues.remove(promotionOf(report, 101).toString());
        onGitHub(IssueRenderer.earlierPromotionMarker(report), 102);

        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
        sweep();

        assertEveryIssueScrubbedOnce(report, 3, 303);
    }

    /** A person can remove a marker on GitHub. Then no read can tell where the report's first issue is. */
    @UnboundEntryPoint
    @Test
    void shouldAskAnAdminToLookForTheFirstIssueWhenNoReadFindsIt() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = publishedBeforeTheUpgrade(reporter, 2);
        privateIssues.remove(report.toString());

        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
        sweep();

        assertThat(rows.running(report)).isEmpty();
        assertThat(steps(report))
                .extracting(action -> rows.place(action).number())
                .containsExactlyInAnyOrder(102L, 302L, null);
        UUID lost = step(report, report).id();
        assertThat(removal.needsAction())
                .filteredOn(shown -> shown.id().equals(lost))
                .singleElement()
                .satisfies(shown -> {
                    assertThat(shown.step()).isEqualTo(ManualStep.UNFINISHED);
                    assertThat(shown.repository()).isEqualTo(PRIVATE_REPOSITORY.fullName());
                    assertThat(shown.marker()).contains(report.toString());
                });
    }

    /** The scrub of the known issue removes the marker that the search for the first issue reads. */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldLeaveNoStepForTheSearchWhenTheKnownIssueIsTheFirstOne(boolean scrubFirst) {
        Account reporter = account(Account.AppRole.USER);
        UUID report = publishedBeforeTheUpgrade(reporter, 1);
        String search = IssueActionKeys.key(report);
        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));

        fixtureSql
                .first()
                .bind()
                .run(() -> ActionTestSupport.runLane(
                        executor, jdbc, IssueActionKeys.removalLane(report, scrubFirst ? search + "#101" : search)));
        sweep();

        assertEveryIssueScrubbedOnce(report, 1, 301);
    }

    @UnboundEntryPoint
    @Test
    void shouldEndTheSearchWhenAnIssueComesBack() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = publishedBeforeTheUpgrade(reporter, 3);
        onGitHub(promotionOf(report, 101), 101);

        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
        sweep();

        verify(updates).edit(PRIVATE_REPOSITORY, 101L, IssueRemoval.ERASED, IssueRemoval.ERASED + ".");
        assertThat(rows.running(report)).isEmpty();
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepTheFoundIssueWhenTheAttemptEndsBeforeItsFirstWrite() {
        UUID report = removalOf(false, null);
        onGitHub(report, 101);
        UUID id = rows.id(IssueActionKeys.key(report));

        assertThat(removal.remove(withoutWrite(claim(report)), report)).isEqualTo(new ActionResult.Abandoned());

        verify(updates, never()).edit(any(), anyLong(), anyString(), anyString());
        assertThat(rows.place(rows.get(report, id)).number()).isEqualTo(101L);

        // The next attempt needs no marker.
        privateIssues.clear();
        endLease(id);
        sweep();

        verify(updates).edit(eq(PRIVATE_REPOSITORY), eq(101L), eq(IssueRemoval.ERASED), anyString());
        onlyStep(report, ManualStep.EDIT_HISTORY);
    }

    @Test
    void shouldWriteNothingWhenAnotherAttemptTookOverDuringTheSearch() {
        destinations(PUBLIC_REPOSITORY.fullName(), null);
        UUID report = removalOf(false, null);
        UUID id = rows.id(IssueActionKeys.key(report));
        when(issues.findByMarker(eq(PRIVATE_REPOSITORY), eq(report.toString()), any()))
                .thenAnswer(read -> {
                    endLease(id);
                    claim(report);
                    return Optional.of(privateIssue(101));
                });

        assertThat(removal.remove(claim(report), report)).isEqualTo(new ActionResult.Abandoned());

        verify(updates, never()).edit(any(), anyLong(), anyString(), anyString());
        assertThat(rows.of(report))
                .singleElement()
                .satisfies(action -> assertThat(rows.place(action).number()).isNull());
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepTheIssueNumberUntilAReadConfirmsTheClose() {
        UUID report = removalOf(false, 12L);
        when(updates.states(List.of("I_12"))).thenReturn(List.of());

        sweep();

        assertThat(rows.running(report))
                .singleElement()
                .satisfies(action -> assertThat(rows.place(action).number()).isEqualTo(12L));
        assertThat(steps(report)).isEmpty();
    }

    @UnboundEntryPoint
    @Test
    void shouldNotSearchAgainAfterTheEditRemovedTheMarker() {
        UUID report = removalOf(false, null);
        onGitHub(report, 101);
        doThrow(new ProductFeedbackIssues.Unknown("read timed out", null))
                .doNothing()
                .when(updates)
                .close(PRIVATE_REPOSITORY, 101L, "not_planned");
        sweep();
        assertThat(privateIssues).isEmpty();
        assertThat(rows.running(report)).hasSize(1);

        runAgain(report, report);
        sweep();

        verify(updates, times(2)).close(PRIVATE_REPOSITORY, 101L, "not_planned");
        onlyStep(report, ManualStep.EDIT_HISTORY);
    }

    @UnboundEntryPoint
    @Test
    void shouldSearchUntilThirtyDaysWhenNoReadIsComplete() {
        UUID report = removalOf(false, null);
        when(issues.findByMarker(eq(PRIVATE_REPOSITORY), eq(report.toString()), any()))
                .thenThrow(new ProductFeedbackIssues.Unknown("read timed out", null));

        sweep();
        sweep();

        assertThat(rows.running(report)).hasSize(1);
        assertThat(steps(report)).isEmpty();

        expire(report);
        sweep();

        assertThat(rows.place(onlyStep(report, ManualStep.UNFINISHED)).number()).isNull();
        verify(updates, never()).edit(any(), anyLong(), anyString(), anyString());
    }

    @UnboundEntryPoint
    @Test
    void shouldScrubNeitherWhenTwoIssuesCarryTheMarkerThatTheRemovalLooksFor() {
        UUID report = removalOf(false, null);
        when(issues.findByMarker(eq(PRIVATE_REPOSITORY), eq(report.toString()), any()))
                .thenThrow(new ProductFeedbackIssues.Ambiguous("More than one issue has the marker"));

        sweep();

        assertThat(rows.running(report)).hasSize(1);
        verify(updates, never()).edit(any(), anyLong(), anyString(), anyString());
    }

    @UnboundEntryPoint
    @Test
    void shouldForgetTheSearchForAPublicationWhenNoIssueExists() {
        UUID report = UUID.randomUUID();
        created.add(report);
        UUID publication = promotionOf(report, 101);
        rows.removal(
                report,
                publication,
                IssuePlace.in(PUBLIC_REPOSITORY, Instant.now().minusSeconds(60)));

        sweep();

        assertThat(rows.of(report)).singleElement().satisfies(action -> {
            assertThat(action.state()).isEqualTo(ActionState.CANCELLED);
            assertThat(action.reason()).isEqualTo(ActionStopReason.ABSENT);
        });
        assertThat(removal.needsAction())
                .noneMatch(step -> step.id().equals(rows.id(IssueActionKeys.key(publication))));
        verify(updates, never()).edit(any(), anyLong(), anyString(), anyString());
        assertThat(sentTo(admin)).isEmpty();
    }

    @UnboundEntryPoint
    @Test
    void shouldFindAMovedIssueInsteadOfMovingItAgainWhenGitHubsAnswerWasLost() {
        destinations(null, PRIVATE_REPOSITORY.fullName());
        UUID report = removalOf(true, 40L);
        when(updates.transfer(any(), eq(PRIVATE_REPOSITORY)))
                .thenThrow(new ProductFeedbackIssues.Unknown("read timed out", null));
        sweep();

        onGitHub(report, 77);
        runAgain(report, report);
        sweep();

        verify(updates, times(1)).transfer(any(), eq(PRIVATE_REPOSITORY));
        verify(updates).edit(eq(PRIVATE_REPOSITORY), eq(77L), eq(IssueRemoval.ERASED), anyString());
        onlyStep(report, ManualStep.EDIT_HISTORY);
    }

    @Test
    void shouldMoveAPublicIssueToThePrivateRepositoryWhenTheReporterMakesItPrivate() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = makePrivateSetUp(reporter);
        when(updates.transfer(any(), eq(PRIVATE_REPOSITORY))).thenReturn(privateIssue(88));

        myReports.makePrivate(Objects.requireNonNull(reporter.getId()), report);

        assertMovedTo(report, 88);
        assertThat(filings.findById(report).orElseThrow().getRepository()).isEqualTo(PRIVATE_REPOSITORY.fullName());
    }

    @Test
    void shouldAnswerThatHephaestusIsUpdatingBeforeAMoveReadsTheFilingThatAMigrationHolds() throws Exception {
        Account reporter = account(Account.AppRole.USER);
        UUID report = makePrivateSetUp(reporter);
        List<IssueAction> before = rows.of(report);
        try (var _ = RunningMigration.start(dataSource);
                Connection ddl = Objects.requireNonNull(
                                PostgreSQLTestContainer.ownerJdbc().getDataSource())
                        .getConnection();
                var statement = ddl.createStatement()) {
            // A change set that rewrites the filings holds their table: the refusal must not wait for it.
            ddl.setAutoCommit(false);
            statement.execute("LOCK TABLE product_feedback_filing IN ACCESS EXCLUSIVE MODE");
            try {
                assertThatThrownBy(() -> myReports.makePrivate(Objects.requireNonNull(reporter.getId()), report))
                        .isInstanceOf(MaintenanceInProgressException.class);
            } finally {
                ddl.rollback();
            }
        }
        verify(updates, never()).transfer(any(), any());
        assertThat(rows.of(report)).as("the move queues nothing").isEqualTo(before);
        assertThat(filings.findById(report).orElseThrow().getRoute()).isEqualTo(FilingRoute.PUBLIC);
    }

    private enum Interruption {
        QUEUED,
        CLAIMED,
        FENCED,
        TRANSFERRED,
        RECORDED
    }

    @ParameterizedTest
    @EnumSource(Interruption.class)
    void shouldFinishMakingTheReportPrivateAfterRestart(Interruption stop) {
        Account reporter = account(Account.AppRole.USER);
        long account = Objects.requireNonNull(reporter.getId());
        UUID report = makePrivateSetUp(reporter);
        var lane = IssueActionKeys.lane(report);
        var queue = context.getBean(FileIssueQueue.class);
        var move = new FileIssueAdapter.Move(
                report, PRIVATE_REPOSITORY, Instant.now().minusSeconds(60));
        transactions.executeWithoutResult(
                status -> assertThat(queue.move(IssueActionKeys.key(report), move, account, Instant.now()))
                        .isPresent());
        // An older filing can still name a publication even though only its move remains.
        jdbc.update(
                "UPDATE product_feedback_filing SET publish_requested_by = 'maintainer', publish_requested_at = now() WHERE feedback_id = ?",
                report);
        when(updates.transfer(any(), eq(PRIVATE_REPOSITORY))).thenAnswer(call -> {
            onGitHub(report, 88);
            return privateIssue(88);
        });
        if (stop != Interruption.QUEUED) {
            var attempt =
                    ActionTestSupport.claimLane(jdbc, mapper, lane, context).orElseThrow();
            switch (stop) {
                case FENCED -> {
                    var place = Objects.requireNonNull(reportIssues.place(attempt.readbackRef()));
                    assertThat(attempt.fence().beginWrite(() -> reportIssues.keep(attempt, place.moving())))
                            .isTrue();
                }
                case TRANSFERRED, RECORDED -> {
                    var result = context.getBean(FileIssueAdapter.class).execute(attempt);
                    assertThat(result).isInstanceOf(ActionResult.Done.class);
                    if (stop == Interruption.RECORDED) ActionTestSupport.record(context, attempt, result);
                }
                default -> {}
            }
            if (stop != Interruption.RECORDED) endLease(attempt.id());
        }
        if (stop == Interruption.QUEUED || stop == Interruption.CLAIMED) {
            var before = myReports.mine(account, false).getFirst();
            assertThat(before.visibility()).isEqualTo(FilingDTOs.ReportVisibility.PUBLIC);
            assertThat(before.issueUrl()).isEqualTo(publicIssue(77).url());
        } else if (stop != Interruption.RECORDED) {
            var pending = myReports.mine(account, false).getFirst();
            assertThat(pending.state()).isEqualTo(FilingDTOs.ReportState.FILING);
            assertThat(pending.visibility()).isEqualTo(FilingDTOs.ReportVisibility.UNKNOWN);
            assertThat(pending.route()).isEqualTo(FilingDTOs.ReportRoute.PUBLIC);
            assertThat(pending.issueUrl()).isNull();
            assertThat(pending.canMakePrivate()).isFalse();
        }

        ActionTestSupport.drain(executor, jdbc);

        assertMovedTo(report, 88);
        var shown = myReports.mine(account, false).getFirst();
        assertThat(shown.state()).isEqualTo(FilingDTOs.ReportState.FILED);
        assertThat(shown.route()).isEqualTo(FilingDTOs.ReportRoute.PRIVATE);
        assertThat(shown.visibility()).isEqualTo(FilingDTOs.ReportVisibility.PRIVATE);
        assertThat(shown.issueUrl()).isNull();
        verify(updates, times(1)).transfer(any(), eq(PRIVATE_REPOSITORY));
    }

    @UnboundEntryPoint
    @Test
    void shouldSendAMoveAgainUntilTheMovedIssueIsFound() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = makePrivateSetUp(reporter);
        loseTheAnswerOfAMove(reporter, report);
        // GitHub did not move it, or the moved issue does not show up yet.
        runMoveAgain(report);
        verify(updates, times(2)).transfer(any(), eq(PRIVATE_REPOSITORY));

        onGitHub(report, 88);
        runMoveAgain(report);

        verify(updates, times(2)).transfer(any(), eq(PRIVATE_REPOSITORY));
        assertMovedTo(report, 88);
    }

    /** The move ended without an answer, so nobody knows whether GitHub moved the issue. */
    @UnboundEntryPoint
    @Test
    void shouldLookForTheMovedIssueWhenTheReporterAsksAgainAfterAnUnconfirmedMove() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = makePrivateSetUp(reporter);
        loseTheAnswerOfAMove(reporter, report);
        for (int attempt = 2; attempt <= FilingService.MAX_ATTEMPTS; attempt++) runMoveAgain(report);
        assertThat(rows.of(report))
                .singleElement()
                .extracting(IssueAction::state)
                .isEqualTo(ActionState.UNCERTAIN);

        var shown =
                myReports.mine(Objects.requireNonNull(reporter.getId()), false).getFirst();
        assertThat(shown.state()).isEqualTo(FilingDTOs.ReportState.STOPPED);
        assertThat(shown.visibility()).isEqualTo(FilingDTOs.ReportVisibility.UNKNOWN);
        assertThat(shown.canMakePrivate()).isTrue();
        assertThat(shown.issueUrl()).isNull();

        // GitHub filters by the last update, and the move can have updated the issue at any time since it exists.
        Instant created = reportIssues.current(report).orElseThrow().since();
        when(issues.findByMarker(PRIVATE_REPOSITORY, report.toString(), created))
                .thenReturn(Optional.of(privateIssue(88)));
        myReports.makePrivate(Objects.requireNonNull(reporter.getId()), report);

        verify(updates, times(FilingService.MAX_ATTEMPTS)).transfer(any(), eq(PRIVATE_REPOSITORY));
        assertMovedTo(report, 88);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepThePublicLinkWhenGitHubRefusesOrLimitsTheFirstMove(boolean refused) {
        Account reporter = account(Account.AppRole.USER);
        long account = Objects.requireNonNull(reporter.getId());
        UUID report = makePrivateSetUp(reporter);
        when(updates.transfer(any(), eq(PRIVATE_REPOSITORY)))
                .thenThrow(
                        refused
                                ? new ProductFeedbackIssues.Refused("no")
                                : new ProductFeedbackIssues.Limited(
                                        "limited",
                                        new ProviderReply.ThrottleException(
                                                Instant.now().plusSeconds(600))));

        assertThatThrownBy(() -> myReports.makePrivate(account, report)).isInstanceOf(ResponseStatusException.class);

        verify(updates).transfer(publicIssue(77), PRIVATE_REPOSITORY);
        var shown = myReports.mine(account, false).getFirst();
        assertThat(shown.visibility()).isEqualTo(FilingDTOs.ReportVisibility.PUBLIC);
        assertThat(shown.issueUrl()).isEqualTo(publicIssue(77).url());
        if (refused) assertThat(shown.canMakePrivate()).isTrue();
    }

    @Test
    void shouldFinishAMoveThatSilentModeHeldOnceItEnds() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = makePrivateSetUp(reporter);
        when(updates.transfer(any(), eq(PRIVATE_REPOSITORY)))
                .thenThrow(new ProductFeedbackIssues.Held("Silent Mode holds product feedback writes."))
                .thenReturn(privateIssue(88));
        setSilentMode(true);
        assertThatThrownBy(() -> myReports.makePrivate(Objects.requireNonNull(reporter.getId()), report))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        held -> assertThat(held.getReason()).contains("Silent mode is on"));
        assertThat(filings.findById(report).orElseThrow().getRoute()).isEqualTo(FilingRoute.PUBLIC);

        var held =
                myReports.mine(Objects.requireNonNull(reporter.getId()), false).getFirst();
        assertThat(held.visibility()).isEqualTo(FilingDTOs.ReportVisibility.PUBLIC);
        assertThat(held.issueUrl()).isEqualTo(publicIssue(77).url());

        setSilentMode(false);
        ActionTestSupport.drain(executor, jdbc);

        assertMovedTo(report, 88);
    }

    @UnboundEntryPoint
    @Test
    void shouldFindAPublishedReportsMovedIssueByItsOwnMarkerNotItsClosedPrivateOne() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = report(reporter, null, FilingRoute.PUBLIC, PUBLIC_REPOSITORY);
        // Published from the private issue #5, which stays closed in the private repository with the report's marker.
        filed(report, report, PRIVATE_REPOSITORY, 5, reporter);
        onGitHub(report, 5);
        filed(report, promotionOf(report, 5), PUBLIC_REPOSITORY, 77, reporter);
        privateDestinationForMoves();
        loseTheAnswerOfAMove(reporter, report);

        onGitHub(promotionOf(report, 5), 88);
        runMoveAgain(report);

        assertMovedTo(report, 88);
    }

    @UnboundEntryPoint
    @Test
    void shouldHandThePublicHistoryToAMaintainerWhenNoPrivateRepositoryCanTakeTheIssue() {
        UUID report = removalOf(true, 30L);

        sweep();

        // Scrubbed at once; its edit history stays public, so a maintainer gets it now, not after 30 days.
        verify(updates).edit(eq(PUBLIC_REPOSITORY), eq(30L), eq(IssueRemoval.ERASED), anyString());
        verify(updates, never()).transfer(any(), any());
        onlyStep(report, ManualStep.EDIT_HISTORY);
        assertThat(sentTo(admin)).hasSize(1);
    }

    @UnboundEntryPoint
    @Test
    void shouldDeleteTheActionWhenAnAdminConfirmsAWaitingStep() {
        UUID waiting = removalOf(false, 5L);
        sweep();
        UUID step = onlyStep(waiting, ManualStep.EDIT_HISTORY).id();
        UUID automatic = removalOf(false, 6L);
        UUID running = rows.id(IssueActionKeys.key(automatic));
        Account member = account(Account.AppRole.USER);

        confirm(step, member).expectStatus().isForbidden().expectBody(Void.class);
        assertThat(rows.of(waiting)).hasSize(1);

        confirm(running, admin).expectStatus().isNotFound().expectBody(Void.class);
        assertThat(rows.running(automatic)).hasSize(1);

        confirm(step, admin).expectStatus().isNoContent().expectBody(Void.class);
        assertThat(rows.of(waiting)).isEmpty();
        assertThat(jdbc.queryForList(
                        "SELECT acting_account_id FROM auth_event WHERE event_type = 'PRODUCT_FEEDBACK_CLEANUP_CONFIRMED'"
                                + " AND CAST(details AS text) LIKE ?",
                        Long.class,
                        "%" + step + "%"))
                .containsExactly(admin.getId());
        subscribed(member, false);
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepWhereTheIssueIsAndNoPersonWhenTheReporterIsErased() {
        var organization = fixtureSql.first().bind();
        IssueAction kept = organization.call(() -> {
            Account reporter = account(Account.AppRole.USER);
            long reporterId = Objects.requireNonNull(reporter.getId());
            UUID id = filedPublicReport(reporter);

            purger.purge(reporterId);

            assertThat(accounts.findById(reporterId).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETED);

            assertThat(filings.findById(id)).isEmpty();
            IssueAction action = rows.of(id).getFirst();
            assertThat(action.wanted()).isEqualTo(Wanted.GONE);
            assertThat(rows.running(id)).containsExactly(action);
            assertThat(rows.place(action)).satisfies(place -> {
                assertThat(place.repository()).isEqualTo("acme/feedback");
                assertThat(place.number()).isEqualTo(77L);
                assertThat(place.publicIssue()).isTrue();
            });
            assertThat(jdbc.queryForMap(
                            "SELECT subject_account_id, payload::text LIKE '%content%' AS text FROM agent_action WHERE"
                                    + " workspace_id IS NULL AND id = ?",
                            action.id()))
                    .containsEntry("subject_account_id", null)
                    .containsEntry("text", false);

            return action;
        });

        sweep();

        organization.run(() -> {
            UUID report = kept.report();
            assertThat(onlyStep(report, ManualStep.EDIT_HISTORY).id()).isEqualTo(kept.id());
            confirm(kept.id(), admin).expectStatus().isNoContent().expectBody(Void.class);
            assertThat(rows.of(report)).isEmpty();
        });
    }

    @UnboundEntryPoint
    @Test
    void shouldScrubAPublicationThatARestoreLostWhenTheReporterIsErased() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = filedPrivateReport(reporter);
        UUID promotion = promotionOf(report, 12);
        UUID earlier = IssueRenderer.earlierPromotionMarker(report);
        // After the backup, /publish created the public issue #301 from the private issue #12.
        bothDestinations();
        onPublicGitHub(promotion, 301);
        when(updates.transfer(publicIssue(301), PRIVATE_REPOSITORY)).thenReturn(privateIssue(302));

        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));

        assertThat(rows.running(report))
                .extracting(IssueAction::key)
                .containsExactlyInAnyOrder(
                        IssueActionKeys.key(report), IssueActionKeys.key(promotion), IssueActionKeys.key(earlier));
        assertThat(rows.place(rows.get(report, rows.id(IssueActionKeys.key(promotion)))))
                .satisfies(place -> {
                    assertThat(place.repository()).isEqualTo(PUBLIC_REPOSITORY.fullName());
                    assertThat(place.repositoryId()).isNull();
                    assertThat(place.publicIssue()).isTrue();
                });
        verifyNoInteractions(issues, updates);

        sweep();

        verify(updates).edit(PRIVATE_REPOSITORY, 302L, IssueRemoval.ERASED, IssueRemoval.ERASED + ".");
        verify(updates).close(PRIVATE_REPOSITORY, 302L, "not_planned");
        assertThat(rows.place(step(report, promotion))).satisfies(place -> {
            assertThat(place.home()).isEqualTo(PRIVATE_REPOSITORY);
            assertThat(place.number()).isEqualTo(302L);
        });
        // No issue carries the earlier marker: a complete read of both repositories proved it absent.
        verify(issues).findByMarker(eq(PUBLIC_REPOSITORY), eq(earlier.toString()), any());
        verify(issues).findByMarker(eq(PRIVATE_REPOSITORY), eq(earlier.toString()), any());
        assertThat(steps(report)).hasSize(2);
    }

    /** The backup predates two publications: #12 became public, was made private as #102, and became public again. */
    @UnboundEntryPoint
    @Test
    void shouldScrubEveryIssueWhenARestoreLostTwoPublications() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = filedPrivateReport(reporter);
        bothDestinations();
        onGitHub(promotionOf(report, 12), 102);
        onPublicGitHub(promotionOf(report, 102), 301);
        when(updates.transfer(publicIssue(301), PRIVATE_REPOSITORY)).thenReturn(privateIssue(302));

        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
        sweep();

        assertThat(rows.running(report)).isEmpty();
        assertThat(steps(report))
                .extracting(action -> rows.place(action).number())
                .containsExactlyInAnyOrder(12L, 102L, 302L);
        for (long number : List.of(12L, 102L, 302L))
            verify(updates).edit(PRIVATE_REPOSITORY, number, IssueRemoval.ERASED, IssueRemoval.ERASED + ".");
    }

    @UnboundEntryPoint
    @Test
    void shouldHandAPublicationThatARestoreLostToAMaintainerWhenItsRepositoryDoesNotResolve() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = filedPrivateReport(reporter);
        UUID promotion = promotionOf(report, 12);
        destinations(PUBLIC_REPOSITORY.fullName(), null);
        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));

        sweep();

        // Without the repository, no read can prove the issue absent, so the removal goes on.
        verify(issues, never()).findByMarker(any(), eq(promotion.toString()), any());
        assertThat(rows.running(report)).extracting(IssueAction::key).contains(IssueActionKeys.key(promotion));

        expire(report);
        sweep();

        UUID step = step(report, promotion).id();
        needsAction()
                .jsonPath("$.cleanups[?(@.id == '" + step + "')].step")
                .isEqualTo("UNFINISHED")
                .jsonPath("$.cleanups[?(@.id == '" + step + "')].repository")
                .isEqualTo(PUBLIC_REPOSITORY.fullName())
                .jsonPath("$.cleanups[?(@.id == '" + step + "')].marker")
                .isEqualTo(IssueRenderer.markerText(promotion));
    }

    @Test
    void shouldNotSearchForAnUnfiledDraftOutsideRecovery() {
        var reporter = account(Account.AppRole.USER);
        long account = Objects.requireNonNull(reporter.getId());
        bothDestinations();
        UUID report = feedbackService
                .add(
                        new FeedbackRequestDTO(ProductFeedback.Kind.BUG, "Still drafting", null, true),
                        account,
                        null,
                        false)
                .id();
        created.add(report);

        erasure.eraseAccount(account);

        assertThat(rows.of(report)).isEmpty();
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @CsvSource({"true, true", "false, true", "false, false"})
    void shouldFindTheIssueOfAReportThatStillWaitedForItsDraft(boolean filedPublic, boolean publicDestination) {
        Account reporter = account(Account.AppRole.USER);
        long account = Objects.requireNonNull(reporter.getId());
        if (publicDestination) bothDestinations();
        else destinations(null, PRIVATE_REPOSITORY.fullName());
        UUID report = feedbackService
                .add(
                        new FeedbackRequestDTO(ProductFeedback.Kind.BUG, "Report before routing", null, true),
                        account,
                        null,
                        false)
                .id();
        created.add(report);
        assertThat(rows.of(report)).isEmpty();
        if (filedPublic) {
            onPublicGitHub(report, 301);
        } else {
            onGitHub(report, 12);
            if (publicDestination) onPublicGitHub(promotionOf(report, 12), 301);
        }
        when(updates.transfer(publicIssue(301), PRIVATE_REPOSITORY)).thenReturn(privateIssue(302));
        clearInvocations(issues, updates);

        Instant sent = Instant.parse("2026-01-02T00:00:00Z");
        jdbc.update("UPDATE product_feedback SET created_at = ? WHERE id = ?", Timestamp.from(sent), report);
        var recovery = new MockEnvironment();
        recovery.setActiveProfiles("erasure-recovery");
        var replay = new IssueErasure(
                context.getBean(ProductFeedbackFilingRepository.class),
                context.getBean(IssueActions.class),
                context.getBean(ReportIssues.class),
                context.getBean(DestinationSettings.class),
                context.getBean(ProductFeedbackRepository.class),
                recovery,
                Clock.systemUTC());
        var deletion = new ReportDeletion(
                replay,
                context.getBean(ReportDraftCleanup.class),
                Optional.empty(),
                context.getBean(ReportDeletionRepository.class),
                context.getBean(ProductFeedbackConsentRepository.class));
        transactions.executeWithoutResult(status -> deletion.eraseAccount(account));

        verifyNoInteractions(issues, updates);
        assertThat(rows.running(report)).singleElement().satisfies(action -> {
            assertThat(action.key()).isEqualTo(IssueActionKeys.key(report));
            assertThat(rows.place(action).repository())
                    .isEqualTo((publicDestination ? PUBLIC_REPOSITORY : PRIVATE_REPOSITORY).fullName());
            assertThat(rows.place(action).since()).isEqualTo(sent);
        });
        sweep();

        assertThat(rows.running(report)).isEmpty();
        if (!publicDestination) {
            assertThat(steps(report))
                    .extracting(action -> rows.place(action).number())
                    .containsExactly(12L);
            verify(updates).edit(PRIVATE_REPOSITORY, 12L, IssueRemoval.ERASED, IssueRemoval.ERASED + ".");
            return;
        }
        assertThat(steps(report))
                .extracting(action -> rows.place(action).number())
                .containsExactlyInAnyOrderElementsOf(filedPublic ? List.of(302L) : List.of(12L, 302L));
        verify(updates).edit(PRIVATE_REPOSITORY, 302L, IssueRemoval.ERASED, IssueRemoval.ERASED + ".");
    }

    /** The backup holds the filing's action before its create, so it names no issue. A restore check still waits. */
    @UnboundEntryPoint
    @Test
    void shouldScrubAPublicationOfAPrivateIssueThatTheBackupHeldBeforeItWasFiled() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = report(reporter, null, FilingRoute.PRIVATE, PRIVATE_REPOSITORY);
        var pending = filings.findById(report).orElseThrow();
        pending.setIssueOpen(null);
        filings.save(pending);
        rows.heldByRestore(report, IssueActionKeys.key(report), null, reporter.getId());
        UUID promotion = promotionOf(report, 12);
        // After the backup, filing created the private issue #12, and /publish created the public issue #301 from it.
        bothDestinations();
        onGitHub(report, 12);
        onPublicGitHub(promotion, 301);
        when(updates.transfer(publicIssue(301), PRIVATE_REPOSITORY)).thenReturn(privateIssue(302));

        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));

        assertThat(rows.of(report))
                .singleElement()
                .satisfies(action -> assertThat(rows.place(action).number()).isNull());
        verifyNoInteractions(issues, updates);

        sweep();

        assertThat(rows.running(report)).isEmpty();
        assertThat(steps(report))
                .extracting(action -> rows.place(action).number())
                .containsExactlyInAnyOrder(12L, 302L);
        verify(updates).edit(PRIVATE_REPOSITORY, 12L, IssueRemoval.ERASED, IssueRemoval.ERASED + ".");
        verify(updates).edit(PRIVATE_REPOSITORY, 302L, IssueRemoval.ERASED, IssueRemoval.ERASED + ".");
    }

    /** Only a restored backup can hide an issue behind this state, so an erasure looks for one. */
    @UnboundEntryPoint
    @ParameterizedTest
    @EnumSource(
            value = FilingState.class,
            names = {"HANDED_OVER", "STOPPED"})
    void shouldLeaveNoStepWhenAnErasedReportWasNeverFiled(FilingState state) {
        Account reporter = account(Account.AppRole.USER);
        UUID report = report(reporter, null, FilingRoute.PRIVATE, PRIVATE_REPOSITORY);
        state(report, state);
        bothDestinations();

        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
        sweep();

        verify(issues).findByMarker(eq(PRIVATE_REPOSITORY), eq(report.toString()), any());
        assertThat(rows.running(report)).isEmpty();
        assertThat(steps(report)).isEmpty();
        verifyNoInteractions(updates);
    }

    /** A removal whose report and filing are gone, which this test removes again. The report's id is the marker. */
    private UUID removalOf(boolean publicIssue, @Nullable Long number) {
        UUID report = UUID.randomUUID();
        created.add(report);
        var home = publicIssue ? PUBLIC_REPOSITORY : PRIVATE_REPOSITORY;
        var place = IssuePlace.in(home, Instant.now().minusSeconds(60));
        if (number != null) {
            place = place.at(issue(home, number));
            if (!publicIssue) onGitHub(report, number);
        }
        rows.removal(report, report, place);
        return report;
    }

    /** A report that this test filed on the route, with its filing in the repository. */
    private UUID report(
            Account reporter,
            @Nullable Long workspace,
            FilingRoute route,
            ProductFeedbackIssues.Repository repository) {
        UUID report = feedbackService
                .add(
                        new FeedbackRequestDTO(ProductFeedback.Kind.BUG, "erased-report-content", null, null),
                        Objects.requireNonNull(reporter.getId()),
                        workspace,
                        false)
                .id();
        created.add(report);
        ProductFeedbackFiling filing = filings.findById(report).orElseThrow();
        filing.setRoute(route);
        filing.setRepository(repository.fullName());
        filing.setRepositoryId(repository.id());
        filing.setInstallationId(repository.installationId());
        filing.setFirstAttemptAt(Instant.now().minusSeconds(600));
        filing.setIssueOpen(true);
        filings.save(filing);
        state(report, FilingState.HANDED_OVER);
        return report;
    }

    private void state(UUID report, FilingState state) {
        ProductFeedbackFiling filing = filings.findById(report).orElseThrow();
        ReflectionTestUtils.setField(filing, "state", state);
        filings.save(filing);
    }

    private void filed(
            UUID report, UUID marker, ProductFeedbackIssues.Repository repository, long number, Account reporter) {
        filed(report, IssueActionKeys.key(marker), repository, number, reporter);
    }

    private void filed(
            UUID report, String key, ProductFeedbackIssues.Repository repository, long number, Account reporter) {
        var place = IssuePlace.in(repository, Instant.now().minusSeconds(600)).at(issue(repository, number));
        rows.filed(report, key, place, reporter.getId());
    }

    /**
     * A report that is public now, after {@code publications} of them. The private issues are #101 and up: a move to
     * private after a publication created each next one, and it keeps the marker of that publication.
     */
    private UUID published(Account reporter, @Nullable Long workspace, int publications) {
        UUID report = report(reporter, workspace, FilingRoute.PUBLIC, PUBLIC_REPOSITORY);
        privateIssuesOf(report, publications)
                .forEach((marker, number) -> filed(report, marker, PRIVATE_REPOSITORY, number, reporter));
        filed(report, promotionOf(report, 100 + publications), PUBLIC_REPOSITORY, 200L + publications, reporter);
        return report;
    }

    /**
     * The same report as a release before 1.0 left it: Hephaestus knows only the last private issue, under its number,
     * and the public one. An erasure moves the public issue to #300 and up.
     */
    private UUID publishedBeforeTheUpgrade(Account reporter, int publications) {
        UUID report = report(reporter, null, FilingRoute.PUBLIC, PUBLIC_REPOSITORY);
        privateIssuesOf(report, publications);
        long last = 100L + publications;
        filed(report, IssueActionKeys.key(report) + "#" + last, PRIVATE_REPOSITORY, last, reporter);
        filed(report, promotionOf(report, last), PUBLIC_REPOSITORY, 200L + publications, reporter);
        bothDestinations();
        when(updates.transfer(publicIssue(200L + publications), PRIVATE_REPOSITORY))
                .thenReturn(privateIssue(300L + publications));
        return report;
    }

    /** Puts the private issues of a published report on GitHub, and answers each marker with its number in order. */
    private Map<UUID, Long> privateIssuesOf(UUID report, int publications) {
        var found = new LinkedHashMap<UUID, Long>();
        found.put(report, 101L);
        for (long number = 102; number <= 100 + publications; number++)
            found.put(promotionOf(report, number - 1), number);
        found.forEach(this::onGitHub);
        return found;
    }

    /** A report filed as the private issue #12. */
    private UUID filedPrivateReport(Account reporter) {
        UUID report = report(reporter, null, FilingRoute.PRIVATE, PRIVATE_REPOSITORY);
        filed(report, report, PRIVATE_REPOSITORY, 12, reporter);
        onGitHub(report, 12);
        return report;
    }

    /** A report filed as the public issue #77. */
    private UUID filedPublicReport(Account reporter) {
        UUID report = report(reporter, null, FilingRoute.PUBLIC, PUBLIC_REPOSITORY);
        filed(report, report, PUBLIC_REPOSITORY, 77, reporter);
        return report;
    }

    /** A reporter's filed public issue, with a private repository to move it to. */
    private UUID makePrivateSetUp(Account reporter) {
        UUID report = filedPublicReport(reporter);
        privateDestinationForMoves();
        return report;
    }

    private void privateDestinationForMoves() {
        when(issues.repository(PUBLIC_REPOSITORY.fullName())).thenReturn(Optional.of(PUBLIC_REPOSITORY));
        destinations(null, PRIVATE_REPOSITORY.fullName());
    }

    private void loseTheAnswerOfAMove(Account reporter, UUID report) {
        when(updates.transfer(any(), eq(PRIVATE_REPOSITORY)))
                .thenThrow(new ProductFeedbackIssues.Unknown("read timed out", null));
        assertThatThrownBy(() -> myReports.makePrivate(Objects.requireNonNull(reporter.getId()), report))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        unclear -> assertThat(unclear.getReason()).contains("did not confirm the move"));
        assertThat(filings.findById(report).orElseThrow().getRoute()).isEqualTo(FilingRoute.PUBLIC);
    }

    private void runMoveAgain(UUID report) {
        ActionTestSupport.due(jdbc, IssueActionKeys.lane(report));
        executor.runDue();
        executor.awaitIdle(ActionExecutor.LEASE);
    }

    private void assertMovedTo(UUID report, long number) {
        assertThat(filings.findById(report).orElseThrow().getRoute()).isEqualTo(FilingRoute.PRIVATE);
        assertThat(reportIssues.current(report)).get().satisfies(place -> {
            assertThat(place.repository()).isEqualTo(PRIVATE_REPOSITORY.fullName());
            assertThat(place.number()).isEqualTo(number);
            assertThat(place.publicIssue()).isFalse();
        });
    }

    private void bothDestinations() {
        when(issues.repository(PUBLIC_REPOSITORY.fullName())).thenReturn(Optional.of(PUBLIC_REPOSITORY));
        destinations(PUBLIC_REPOSITORY.fullName(), PRIVATE_REPOSITORY.fullName());
        clearInvocations(issues);
    }

    private void destinations(@Nullable String publicRepository, @Nullable String privateRepository) {
        when(issues.repository(PRIVATE_REPOSITORY.fullName())).thenReturn(Optional.of(PRIVATE_REPOSITORY));
        clearInvocations(issues);
        ProductFeedbackDestination destination = destinationRows
                .findById(ProductFeedbackDestination.SINGLETON)
                .orElseGet(ProductFeedbackDestination::new);
        destination.setPublicRepository(publicRepository);
        destination.setPrivateRepository(privateRepository, null);
        destinationRows.save(destination);
    }

    /** Puts an issue with the marker in the private repository. */
    private void onGitHub(UUID marker, long number) {
        privateIssues.put(marker.toString(), privateIssue(number));
    }

    private void onPublicGitHub(UUID marker, long number) {
        when(issues.findByMarker(eq(PUBLIC_REPOSITORY), eq(marker.toString()), any()))
                .thenReturn(Optional.of(publicIssue(number)));
        clearInvocations(issues);
    }

    private static ProductFeedbackIssues.Issue privateIssue(long number) {
        return issue(PRIVATE_REPOSITORY, number);
    }

    private static ProductFeedbackIssues.Issue publicIssue(long number) {
        return issue(PUBLIC_REPOSITORY, number);
    }

    private static ProductFeedbackIssues.Issue issue(ProductFeedbackIssues.Repository repository, long number) {
        return new ProductFeedbackIssues.Issue(
                number, "I_" + number, "https://github.com/" + repository.fullName() + "/issues/" + number);
    }

    private static UUID promotionOf(UUID report, long privateIssue) {
        return IssueRenderer.promotionMarker(report, "I_" + privateIssue);
    }

    /** The removals of the report that wait for a maintainer. */
    private List<IssueAction> steps(UUID report) {
        return removals.stepsAmong(ids(rows.of(report)));
    }

    private static Collection<UUID> ids(List<IssueAction> actions) {
        return actions.stream().map(IssueAction::id).toList();
    }

    private IssueAction step(UUID report, UUID marker) {
        return steps(report).stream()
                .filter(action -> action.key().equals(IssueActionKeys.key(marker)))
                .findFirst()
                .orElseThrow();
    }

    private IssueAction onlyStep(UUID report, ManualStep expected) {
        assertThat(rows.of(report)).hasSize(1);
        IssueAction step = step(report, report);
        assertThat(removal.needsAction())
                .filteredOn(shown -> shown.id().equals(step.id()))
                .singleElement()
                .extracting(ProductFeedbackCleanupActionDTO::step)
                .isEqualTo(expected);
        return step;
    }

    /** Each issue was edited and closed once, and waits only for its edit history. */
    private void assertEveryIssueScrubbedOnce(UUID report, int publications, long lastIssue) {
        var numbers = new ArrayList<Long>(List.of(lastIssue));
        for (long number = 101; number <= 100 + publications; number++) {
            numbers.add(number);
            verify(updates).edit(PRIVATE_REPOSITORY, number, IssueRemoval.ERASED, IssueRemoval.ERASED + ".");
            verify(updates).close(PRIVATE_REPOSITORY, number, "not_planned");
        }
        verify(updates, times(numbers.size())).edit(any(), anyLong(), anyString(), anyString());
        assertThat(rows.running(report)).isEmpty();
        assertThat(steps(report))
                .allSatisfy(step -> assertThat(step.state()).isEqualTo(ActionState.DONE))
                .extracting(step -> rows.place(step).number())
                .containsExactlyInAnyOrderElementsOf(numbers);
    }

    /** Ends the thirty days of every removal of the report that still runs. */
    private void expire(UUID report) {
        for (IssueAction action : rows.running(report))
            jdbc.update("UPDATE agent_action SET expires_at = now() - interval '1 day' WHERE id = ?", action.id());
    }

    private void endLease(UUID id) {
        jdbc.update("UPDATE agent_action SET leased_until = now() - interval '1 second' WHERE id = ?", id);
    }

    private ActionAttempt claim(UUID report) {
        return ActionTestSupport.claimLane(
                        jdbc, mapper, IssueActionKeys.removalLane(report, IssueActionKeys.key(report)), context)
                .orElseThrow();
    }

    /** The attempt, which loses its lease just before its first write. */
    private static ActionAttempt withoutWrite(ActionAttempt attempt) {
        return new ActionAttempt(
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
                proof -> false,
                attempt.nativeRecipient());
    }

    private WebTestClient.BodyContentSpec needsAction() {
        return webTestClient
                .get()
                .uri("/admin/product-feedback/needs-action")
                .headers(as(admin))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody();
    }

    @Test
    void shouldAnswerARetryOfAStoppedReportWithNoContent() {
        var receipt = feedbackService.add(
                new FeedbackRequestDTO(ProductFeedback.Kind.BUG, "stopped-report-content", null, null),
                Objects.requireNonNull(account(Account.AppRole.USER).getId()),
                null,
                false);
        ProductFeedbackFiling filing = filings.findById(receipt.id()).orElseThrow();
        ReflectionTestUtils.setField(filing, "state", FilingState.STOPPED);
        filings.save(filing);

        retry(receipt.id(), account(Account.AppRole.USER))
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        retry(UUID.randomUUID(), admin).expectStatus().isNotFound().expectBody(Void.class);
        retry(receipt.id(), admin).expectStatus().isNoContent().expectBody().isEmpty();

        assertThat(filings.findById(receipt.id()).orElseThrow().getState()).isNotEqualTo(FilingState.STOPPED);
    }

    private WebTestClient.ResponseSpec retry(UUID id, Account actor) {
        return webTestClient
                .post()
                .uri("/admin/product-feedback/" + id + "/retry")
                .headers(as(actor))
                .exchange();
    }

    private WebTestClient.ResponseSpec confirm(UUID id, Account actor) {
        return webTestClient
                .post()
                .uri("/admin/product-feedback/cleanups/" + id + "/confirm")
                .headers(as(actor))
                .exchange();
    }

    private Account account(Account.AppRole role) {
        Account account = new Account("Cleanup test");
        account.setPrimaryEmail(UUID.randomUUID() + "@hephaestus.test");
        account.setPrimaryEmailVerifiedAt(Instant.now());
        account.setAppRole(role);
        account = accounts.save(account);
        subscribed(account, true);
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

    private static Consumer<HttpHeaders> as(Account account) {
        String prefix = account.getAppRole() == Account.AppRole.APP_ADMIN ? "mock-jwt-sub-" : "mock-jwt-member-";
        return headers -> headers.setBearerAuth(prefix + account.getId());
    }

    /** The messages sent to the account once the outbox has carried out every due email. */
    private List<MimeMessage> sentTo(Account account) {
        ActionTestSupport.drain(executor, jdbc);
        return mail.sent().stream()
                .filter(message -> Objects.equals(account.getPrimaryEmail(), recipient(message)))
                .toList();
    }

    private static String recipient(MimeMessage message) {
        try {
            return ((InternetAddress) message.getRecipients(Message.RecipientType.TO)[0]).getAddress();
        } catch (MessagingException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String body(MimeMessage message) throws IOException, MessagingException {
        var bytes = new ByteArrayOutputStream();
        message.writeTo(bytes);
        return bytes.toString(StandardCharsets.UTF_8);
    }
}
