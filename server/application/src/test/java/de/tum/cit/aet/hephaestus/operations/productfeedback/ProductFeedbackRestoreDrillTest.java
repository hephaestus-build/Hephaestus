package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.commands.action.IssueActions;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreBarrier;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreChecks;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues.Repository;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.NotificationSubscriptionService;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.UpdateNotificationPreferencesDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.ProductFeedbackCleanupActionDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.adapter.ReportDeletion;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.testconfig.DrillSummary;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** GitHub keeps the writes made after the backup. The restored outbox must account for each before sending again. */
class ProductFeedbackRestoreDrillTest extends AbstractProductFeedbackFilingIntegrationTest {
    @RegisterExtension
    static final DrillSummary SUMMARY = new DrillSummary("restore-drill-product-feedback");

    private static final Repository PUBLIC = new Repository(7101, "R_public", "drill/public", 7, false);
    private static final Repository PRIVATE = new Repository(7102, "R_private", "drill/private", 7, true);
    private static final ProductFeedbackIssues.Issue PUBLIC_ISSUE =
            new ProductFeedbackIssues.Issue(77, "I_public", "https://github.com/drill/public/issues/77");
    private static final ProductFeedbackIssues.Issue PRIVATE_ISSUE =
            new ProductFeedbackIssues.Issue(12, "I_private", "https://github.com/drill/private/issues/12");

    @Autowired
    private ApplicationContext context;

    @Autowired
    private RestoreBarrier barrier;

    @Autowired
    private RestoreChecks checks;

    @Autowired
    private FileIssueQueue queue;

    @Autowired
    private IssueActions actions;

    @Autowired
    private ReportIssues reportIssues;

    @Autowired
    private IssueRemoval removal;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private ProductFeedbackDestinationRepository destinations;

    @Autowired
    private ProductFeedbackRepository reports;

    @Autowired
    private ProductFeedbackFilingRepository filings;

    @Autowired
    private ProductFeedbackConsentRepository consents;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private NotificationSubscriptionService subscriptions;

    @Autowired
    private FollowService follow;

    @Autowired
    private ReportDeletion erasure;

    private final Instant since = Instant.now().minusSeconds(600).truncatedTo(ChronoUnit.SECONDS);
    /** The reports whose actions the test removes again. */
    private final Set<UUID> created = new HashSet<>();

    private IssueRows rows;
    private Optional<ProductFeedbackDestination> previousDestination = Optional.empty();

    @BeforeEach
    void configureGitHub() {
        // A request or a worker brings its organization. The scheduled checks and follow-up select their own.
        accounts = fixtureSql.asCaller(accounts);
        subscriptions = fixtureSql.asCaller(subscriptions);
        reports = fixtureSql.asCaller(reports);
        consents = fixtureSql.asCaller(consents);
        filings = fixtureSql.asCaller(filings);
        transactions = fixtureSql.asCaller(transactions);
        actions = fixtureSql.asCaller(actions);
        reportIssues = fixtureSql.asCaller(reportIssues);
        executor = fixtureSql.asCaller(executor);
        removal = fixtureSql.asCaller(removal);
        erasure = fixtureSql.asCaller(erasure);
        rows = new IssueRows(jdbc, actions, reportIssues, transactions);
        when(updates.states(List.of(PRIVATE_ISSUE.nodeId())))
                .thenReturn(List.of(new ProductFeedbackIssues.IssueState(
                        PRIVATE_ISSUE.nodeId(), false, "not_planned", List.of(), null)));
        previousDestination = destinations.findById(ProductFeedbackDestination.SINGLETON);
        var destination = new ProductFeedbackDestination();
        destination.setPublicRepository(PUBLIC.fullName());
        destination.setPrivateRepository(PRIVATE.fullName(), PRIVATE.id());
        destinations.save(destination);
        when(issues.repository(PUBLIC.fullName())).thenReturn(Optional.of(PUBLIC));
        when(issues.repository(PRIVATE.fullName())).thenReturn(Optional.of(PRIVATE));
    }

    @AfterEach
    void resetInstance() {
        fixtureRows.update("""
                UPDATE agent_action SET restore_outcome = NULL, restore_barrier_at = NULL, check_after = NULL,
                       check_leased_until = NULL, check_token = NULL
                 WHERE ended_at IS NULL AND restore_barrier_at = (SELECT held_since FROM restore_barrier WHERE id = 1)
                """);
        fixtureRows.update("DELETE FROM restore_barrier");
        rows.delete(created);
        transactions.executeWithoutResult(status -> erasure.selected(List.copyOf(created)));
        previousDestination.ifPresentOrElse(
                destinations::save, () -> destinations.deleteById(ProductFeedbackDestination.SINGLETON));
    }

    @UnboundEntryPoint
    @Test
    void shouldFindThePrivateIssueWhenAPublicFilingMovedAfterTheBackup() {
        var report = report();
        onGitHub(PRIVATE, report.getId(), PRIVATE_ISSUE);

        UUID id = restore(file(report, PUBLIC), "DONE", "FOUND");

        assertThat(executor.runNow(id)).isEmpty();
        assertPrivate(report);
        noCreate();
        verifyNoInteractions(updates);
    }

    @UnboundEntryPoint
    @Test
    void shouldFinishPublishingAfterTheLiftWhenTheBackupLostTheFrozenRecipient() {
        var report = report();
        publishedOnGitHub(report);
        var filing = filing(report, PRIVATE, FilingState.HANDED_OVER);
        filing.setIssueOpen(true);
        Instant requested = since.plusSeconds(60);
        filing.setPublishRequestedBy("maintainer");
        filing.setPublishRequestedAt(requested);
        filings.save(filing);
        filed(report, PRIVATE, PRIVATE_ISSUE);
        transactions.executeWithoutResult(status ->
                queue.publish(report.getId(), PRIVATE_ISSUE.nodeId(), requested, report.getAccountId(), since));
        String publication = IssueActionKeys.key(IssueRenderer.promotionMarker(report.getId(), PRIVATE_ISSUE.nodeId()));

        UUID id = restore(rows.id(publication), "ADMITTED", "LOCATED");

        assertThat(rows.place(rows.get(report.getId(), id)).repositoryId()).isEqualTo(PUBLIC.id());
        finishPublish(id, report);
    }

    @UnboundEntryPoint
    @Test
    void shouldFindTheTransferWhenTheTargetAlreadyHoldsTheIssue() {
        var report = report();
        onGitHub(PRIVATE, report.getId(), PRIVATE_ISSUE);
        var filing = filing(report, PUBLIC, FilingState.HANDED_OVER);
        filing.setIssueOpen(true);
        filings.save(filing);
        filed(report, PUBLIC, PUBLIC_ISSUE);
        String key = IssueActionKeys.key(report.getId());
        transactions.executeWithoutResult(status -> queue.move(
                key, new FileIssueAdapter.Move(report.getId(), PRIVATE, since), report.getAccountId(), since));

        UUID id = restore(rows.id(key), "DONE", "FOUND");

        assertThat(executor.runNow(id)).isEmpty();
        assertPrivate(report);
        noCreate();
        verifyNoInteractions(updates);
    }

    @UnboundEntryPoint
    @Test
    void shouldScrubTheMovedIssueWhenCleanupAlreadyTransferredIt() {
        UUID marker = UUID.randomUUID();
        onGitHub(PRIVATE, marker, PRIVATE_ISSUE);

        UUID id = restore(removalOf(marker, IssuePlace.in(PUBLIC, since).at(PUBLIC_ISSUE)), "ADMITTED", "LOCATED");

        var located = rows.place(rows.get(marker, id));
        assertThat(located.repositoryId()).isEqualTo(PRIVATE.id());
        assertThat(located.issue()).isEqualTo(PRIVATE_ISSUE);
        assertThat(located.publicIssue()).isFalse();
        assertThat(removal.needsAction()).noneMatch(step -> step.id().equals(id));
        runOnce(id);
        verify(updates).edit(PRIVATE, PRIVATE_ISSUE.number(), IssueRemoval.ERASED, IssueRemoval.ERASED + ".");
        verify(updates).close(PRIVATE, PRIVATE_ISSUE.number(), "not_planned");
        verify(updates).states(List.of(PRIVATE_ISSUE.nodeId()));
        verifyNoMoreInteractions(updates);
        noCreate();
        assertThat(step(id).step()).isEqualTo(ManualStep.EDIT_HISTORY);
    }

    @UnboundEntryPoint
    @Test
    void shouldFileOnceAfterTheLiftWhenNeitherRepositoryHasTheIssue() {
        var report = report();
        when(issues.create(eq(PUBLIC), any(), any(), isNull())).thenReturn(PUBLIC_ISSUE);

        UUID id = restore(file(report, PUBLIC), "ADMITTED", "ABSENT");

        verify(issues).findByMarker(PUBLIC, report.getId().toString(), since);
        verify(issues).findByMarker(PRIVATE, report.getId().toString(), since);
        runOnce(id);
        assertFiled(report, PUBLIC, PUBLIC_ISSUE);
        verify(issues).create(any(), any(), any(), any());
        verify(issues).create(eq(PUBLIC), any(), contains(IssueRenderer.markerText(report.getId())), isNull());
        verifyNoInteractions(updates);
    }

    @UnboundEntryPoint
    @Test
    void shouldReuseThePublicIssueWhenFollowUpReadsPublishAgainAfterTheLift() {
        var report = report();
        onGitHub(PRIVATE, report.getId(), PRIVATE_ISSUE);
        publishedOnGitHub(report);
        var command = new ProductFeedbackIssues.Comment(81, "maintainer", false, "/publish", since.plusSeconds(60));
        var state = new ProductFeedbackIssues.IssueState(
                PRIVATE_ISSUE.nodeId(), false, "completed", List.of(command), null);
        when(updates.states(anyList())).thenReturn(List.of(state));

        UUID filingId = restore(file(report, PRIVATE), "DONE", "FOUND");
        assertThat(executor.runNow(filingId)).isEmpty();
        assertFiled(report, PRIVATE, PRIVATE_ISSUE);
        ScheduledLocks.free(jdbc, FollowService.class, "followDue");
        follow.followDue();

        UUID id = rows.id(IssueActionKeys.key(IssueRenderer.promotionMarker(report.getId(), PRIVATE_ISSUE.nodeId())));
        assertThat(action(id)).containsEntry("restore_outcome", "PENDING");
        assertThat(executor.runNow(id)).isEmpty();
        checks.runDue();
        assertThat(action(id)).containsEntry("restore_outcome", "LOCATED").containsEntry("attempts", 0);
        assertThat(barrier.isUp()).isFalse();
        finishPublish(id, report);
    }

    @UnboundEntryPoint
    @Test
    void shouldLiftAndLeaveAnUnfinishedStepWhenTheScrubLostTheNumberAndMarker() {
        UUID marker = UUID.randomUUID();

        UUID id = restore(removalOf(marker, IssuePlace.in(PRIVATE, since)), "UNCERTAIN", "UNPROVEN");

        verify(issues).findByMarker(any(), eq(marker.toString()), eq(since));
        assertThat(action(id))
                .containsEntry("stop_reason", "RESTORE_UNPROVEN")
                .containsEntry("restore_reason", "MARKER_REMOVED");
        var step = step(id);
        assertThat(step.step()).isEqualTo(ManualStep.UNFINISHED);
        assertThat(step.issueNumber()).isNull();
        assertThat(step.marker()).isEqualTo(IssueRenderer.markerText(marker));
        assertThat(step.repository()).isEqualTo(PRIVATE.fullName());
        assertThat(executor.runNow(id)).isEmpty();
        noCreate();
        verifyNoInteractions(updates);
    }

    /** The recovery erases the person again before it raises the barrier, so no action is marked yet. */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldScrubTheIssueOfAnErasedReportThatTheBackupHeldBeforeItWasFiled(boolean firstAttemptKnown) {
        var report = report();
        UUID filing = file(report, PRIVATE);
        if (!firstAttemptKnown)
            fixtureRows.update(
                    "UPDATE product_feedback_filing SET first_attempt_at = NULL WHERE feedback_id = ?", report.getId());
        privateIssueOnGitHub(report);

        erasure.eraseAccount(report.getAccountId());

        UUID search = rows.id(IssueActionKeys.key(report.getId()));
        assertThat(search).isNotEqualTo(filing);
        restore(search, "ADMITTED", "LOCATED");
        runOnce(search);
        assertScrubbed(search);
    }

    /** A stopped check leaves the action without a place, and its report waits for an admin. */
    @Test
    void shouldScrubTheIssueOfAReportThatIsErasedAfterAnAdminStoppedItsCheck() {
        var report = report();
        UUID filing = file(report, PRIVATE);
        privateIssueOnGitHub(report);
        Instant heldSince = hold(filing);
        assertThat(checks.stop(new RestoreChecks.StopPlan(heldSince, List.of(filing)))
                        .stopped())
                .isEqualTo(1);
        assertThat(saved(report).getState()).isEqualTo(FilingState.STOPPED);

        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        erasure.eraseAccount(report.getAccountId());

        UUID search = rows.id(IssueActionKeys.key(report.getId()));
        runOnce(search);
        assertScrubbed(search);
    }

    /** The search for an issue whose first attempt is not known starts at another time than the first attempt. */
    private void privateIssueOnGitHub(ProductFeedback report) {
        when(issues.findByMarker(eq(PRIVATE), eq(report.getId().toString()), any()))
                .thenReturn(Optional.of(PRIVATE_ISSUE));
    }

    private void assertScrubbed(UUID removed) {
        verify(updates).edit(PRIVATE, PRIVATE_ISSUE.number(), IssueRemoval.ERASED, IssueRemoval.ERASED + ".");
        verify(updates).close(PRIVATE, PRIVATE_ISSUE.number(), "not_planned");
        noCreate();
        assertThat(step(removed).step()).isEqualTo(ManualStep.EDIT_HISTORY);
    }

    /** The barrier covers the whole instance. Set aside earlier tests' live rows as RestoreReconcileTest does. */
    private Instant hold(UUID id) {
        Instant heldSince = ActionTestSupport.raiseBarrier(context);
        fixtureRows.update("""
                UPDATE agent_action SET restore_outcome = 'REPEATS', check_after = NULL
                 WHERE restore_outcome = 'PENDING' AND id <> ?
                """, id);
        assertThat(action(id)).containsEntry("restore_outcome", "PENDING");
        return heldSince;
    }

    private UUID restore(UUID id, String state, String outcome) {
        hold(id);
        checks.runDue();
        assertThat(action(id))
                .containsEntry("state", state)
                .containsEntry("restore_outcome", outcome)
                .containsEntry("attempts", 0);
        assertThat(barrier.isUp()).isTrue();
        assertThat(executor.runNow(id)).isEmpty();
        noCreate();
        verifyNoInteractions(updates);

        checks.runDue();
        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        assertThat(barrier.isUp()).isFalse();
        return id;
    }

    private Map<String, @Nullable Object> action(UUID id) {
        return fixtureRows.queryForMap("""
                SELECT state, restore_outcome, stop_reason, restore_reason, attempts FROM agent_action WHERE id = ?
                """, id);
    }

    private void runOnce(UUID id) {
        assertThat(executor.runNow(id))
                .hasValueSatisfying(result -> assertThat(result).isInstanceOf(ActionResult.Done.class));
        assertThat(executor.runNow(id)).isEmpty();
        assertThat(action(id)).containsEntry("state", "DONE").containsEntry("attempts", 1);
    }

    private void noCreate() {
        verify(issues, never()).create(any(), any(), any(), any());
    }

    private void finishPublish(UUID id, ProductFeedback report) {
        runOnce(id);
        var filing = assertFiled(report, PUBLIC, PUBLIC_ISSUE);
        assertThat(rows.of(report.getId()))
                .extracting(action -> rows.place(action).node())
                .containsExactly(PRIVATE_ISSUE.nodeId(), PUBLIC_ISSUE.nodeId());
        assertThat(filing.getPublishRequestedBy()).isNull();
        noCreate();
        verify(updates, atLeastOnce()).states(anyList());
        verify(updates).comment(eq(PRIVATE), eq(PRIVATE_ISSUE.number()), contains("Published as drill/public#77."));
        verify(updates).close(PRIVATE, PRIVATE_ISSUE.number(), "completed");
        verifyNoMoreInteractions(updates);
    }

    /** GitHub lists only issues changed since the given time, so each search must start at the first attempt. */
    private void onGitHub(Repository repository, UUID marker, ProductFeedbackIssues.Issue issue) {
        when(issues.findByMarker(eq(repository), eq(marker.toString()), eq(since)))
                .thenReturn(Optional.of(issue));
    }

    private void publishedOnGitHub(ProductFeedback report) {
        onGitHub(PUBLIC, IssueRenderer.promotionMarker(report.getId(), PRIVATE_ISSUE.nodeId()), PUBLIC_ISSUE);
        when(updates.permission(any(), eq("maintainer"))).thenReturn("write");
    }

    private ProductFeedback report() {
        long accountId = Objects.requireNonNull(
                accounts.save(new Account("Restore drill")).getId());
        // A filing can queue a separate email. Keep this drill's barrier limited to the GitHub action.
        subscriptions.update(
                accountId,
                new UpdateNotificationPreferencesDTO(false, false, false),
                EntityTagPrecondition.parse(subscriptions.get(accountId).etag()),
                false);
        return new ProductFeedback(accountId, null, ProductFeedback.Kind.BUG, "The list jumps", null, "1.0");
    }

    private ProductFeedbackFiling filing(ProductFeedback report, Repository repository, FilingState state) {
        reports.saveAndFlush(report);
        created.add(report.getId());
        // Follow-up queues a fresh command using the creation time from the restored report.
        fixtureRows.update(
                "UPDATE product_feedback SET created_at = ? WHERE id = ?", Timestamp.from(since), report.getId());
        var consent = consents.save(new ProductFeedbackConsent(report.getAccountId(), true, false, 1, since));
        var filing = new ProductFeedbackFiling(report.getId(), state, true, since);
        filing.setConsentId(consent.getId());
        filing.setRoute(repository.isPrivate() ? FilingRoute.PRIVATE : FilingRoute.PUBLIC);
        filing.setRepository(repository.fullName());
        filing.setRepositoryId(repository.id());
        filing.setRepositoryNodeId(repository.nodeId());
        filing.setInstallationId(repository.installationId());
        filing.setAttempt(1);
        filing.setFirstAttemptAt(since);
        filing.setDraftedAt(since);
        filing.setDraft(mapper.writeValueAsString(new Draft(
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
                Draft.Confidence.HIGH)));
        return filing;
    }

    private void filed(ProductFeedback report, Repository repository, ProductFeedbackIssues.Issue issue) {
        rows.filed(
                report.getId(),
                IssueActionKeys.key(report.getId()),
                IssuePlace.in(repository, since).at(issue),
                report.getAccountId());
    }

    /** Queues the report's first issue and answers its action. */
    private UUID file(ProductFeedback report, Repository repository) {
        var filing = filings.save(filing(report, repository, FilingState.HANDED_OVER));
        var text = new FileIssueAdapter.IssueText(
                report.getMessage(), "<!-- " + IssueRenderer.markerText(report.getId()) + " -->", null);
        var file = new FileIssueAdapter.File(report.getId(), filing.getAttempt(), repository, since, text);
        transactions.executeWithoutResult(status -> queue.enqueue(file, report.getAccountId(), since));
        return rows.id(IssueActionKeys.key(report.getId()));
    }

    /** The removal of an erased report's issue. The report's id is the marker. */
    private UUID removalOf(UUID report, IssuePlace place) {
        created.add(report);
        return rows.removal(report, report, place);
    }

    private ProductFeedbackCleanupActionDTO step(UUID id) {
        return removal.needsAction().stream()
                .filter(step -> step.id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    private ProductFeedbackFiling saved(ProductFeedback report) {
        return filings.findById(report.getId()).orElseThrow();
    }

    private void assertPrivate(ProductFeedback report) {
        var filing = assertFiled(report, PRIVATE, PRIVATE_ISSUE);
        assertThat(filing.isAllowPublic()).isFalse();
        assertThat(filing.getReason()).isEqualTo(FilingReason.OPTED_OUT);
    }

    private ProductFeedbackFiling assertFiled(
            ProductFeedback report, Repository repository, ProductFeedbackIssues.Issue issue) {
        var filing = saved(report);
        assertThat(filing.getState()).isEqualTo(FilingState.HANDED_OVER);
        assertThat(filing.getRoute()).isEqualTo(repository.isPrivate() ? FilingRoute.PRIVATE : FilingRoute.PUBLIC);
        assertThat(filing.getRepositoryId()).isEqualTo(repository.id());
        assertThat(reportIssues.current(report.getId()))
                .get()
                .extracting(IssuePlace::issue)
                .isEqualTo(issue);
        return filing;
    }
}
