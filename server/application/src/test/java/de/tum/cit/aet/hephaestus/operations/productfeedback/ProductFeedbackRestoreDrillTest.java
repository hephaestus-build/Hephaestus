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

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreBarrier;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreChecks;
import de.tum.cit.aet.hephaestus.delivery.notification.preferences.NotificationSubscriptionService;
import de.tum.cit.aet.hephaestus.delivery.notification.preferences.UpdateNotificationPreferencesDTO;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues.Repository;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.testconfig.DrillSummary;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** GitHub keeps the writes made after the backup. The restored outbox must account for each before sending again. */
@Isolated("the instance has one restore barrier")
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
    private AgentActions actions;

    @Autowired
    private FileIssueQueue queue;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private ProductFeedbackDestinationRepository destinations;

    @Autowired
    private ProductFeedbackRepository reports;

    @Autowired
    private ProductFeedbackFilingRepository filings;

    @Autowired
    private ProductFeedbackCleanupRepository cleanups;

    @Autowired
    private ProductFeedbackConsentRepository consents;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private NotificationSubscriptionService subscriptions;

    @Autowired
    private FollowService follow;

    private final Instant since = Instant.now().minusSeconds(600).truncatedTo(ChronoUnit.SECONDS);
    private final UUID cleanupId = UUID.randomUUID();
    private @Nullable UUID reportId;
    private Optional<ProductFeedbackDestination> previousDestination = Optional.empty();

    @BeforeEach
    void configureGitHub() {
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
        jdbc.update("""
                UPDATE agent_action SET restore_outcome = NULL, restore_barrier_at = NULL, check_after = NULL,
                       check_leased_until = NULL, check_token = NULL
                 WHERE ended_at IS NULL AND restore_barrier_at = (SELECT held_since FROM restore_barrier WHERE id = 1)
                """);
        jdbc.update("DELETE FROM restore_barrier");
        cleanups.deleteById(cleanupId);
        if (reportId != null) reports.deleteById(reportId);
        previousDestination.ifPresentOrElse(
                destinations::save, () -> destinations.deleteById(ProductFeedbackDestination.SINGLETON));
    }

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

    @Test
    void shouldFinishPublishingAfterTheLiftWhenTheBackupLostTheFrozenRecipient() {
        var report = report();
        publishedOnGitHub(report);
        var filing = filing(report, PRIVATE, FilingState.FILED);
        link(filing, PRIVATE_ISSUE);
        Instant requested = since.plusSeconds(60);
        filing.setPublishRequestedBy("maintainer");
        filing.setPublishRequestedAt(requested);
        filings.save(filing);
        assertThat(saved(report).getPromotionRepositoryId()).isNull();

        UUID id = restore(
                PublishReportAdapter.request(mapper, report.getId(), requested, report.getAccountId(), since),
                "ADMITTED",
                "LOCATED");

        assertThat(saved(report).getPromotionRepositoryId()).isEqualTo(PUBLIC.id());
        finishPublish(id, report);
    }

    @Test
    void shouldFindTheTransferWhenTheTargetAlreadyHoldsTheIssue() {
        var report = report();
        onGitHub(PRIVATE, report.getId(), PRIVATE_ISSUE);
        var filing = filing(report, PUBLIC, FilingState.FILED);
        link(filing, PUBLIC_ISSUE);
        filings.save(filing);
        var move = new TransferIssueAdapter.Payload(
                report.getId(),
                report.getAccountId(),
                filing.issueMarker().toString(),
                since.plusSeconds(60),
                PRIVATE,
                PUBLIC_ISSUE.number(),
                PUBLIC_ISSUE.nodeId(),
                PUBLIC_ISSUE.url(),
                since);

        UUID id = restore(TransferIssueAdapter.request(mapper, move), "DONE", "FOUND");

        assertThat(executor.runNow(id)).isEmpty();
        assertPrivate(report);
        noCreate();
        verifyNoInteractions(updates);
    }

    @Test
    void shouldScrubTheMovedIssueWhenCleanupAlreadyTransferredIt() {
        UUID marker = UUID.randomUUID();
        onGitHub(PRIVATE, marker, PRIVATE_ISSUE);

        UUID id = restore(cleanup(marker, PUBLIC, PUBLIC_ISSUE), "ADMITTED", "LOCATED");

        var located = cleanups.findById(cleanupId).orElseThrow();
        assertThat(located.getRepositoryId()).isEqualTo(PRIVATE.id());
        assertThat(located.getIssueNumber()).isEqualTo(PRIVATE_ISSUE.number());
        assertThat(located.getIssueNodeId()).isEqualTo(PRIVATE_ISSUE.nodeId());
        assertThat(located.isPublicIssue()).isFalse();
        assertThat(located.getManualSince()).isNull();
        runOnce(id);
        var target = new Repository(PRIVATE.id(), "", PRIVATE.fullName(), PRIVATE.installationId(), true);
        verify(updates).edit(target, PRIVATE_ISSUE.number(), CleanupService.ERASED, CleanupService.ERASED + ".");
        verify(updates).close(target, PRIVATE_ISSUE.number(), "not_planned");
        verifyNoMoreInteractions(updates);
        noCreate();
        assertThat(cleanups.findByIdAndManualSinceNotNull(cleanupId)
                        .orElseThrow()
                        .getManualStep())
                .isEqualTo(ProductFeedbackCleanup.ManualStep.EDIT_HISTORY);
    }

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

        UUID id = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM agent_action WHERE lane_key = ? AND kind = 'PUBLISH_REPORT'",
                UUID.class,
                FileIssueAdapter.lane(report.getId())));
        assertThat(action(id)).containsEntry("restore_outcome", "PENDING");
        assertThat(executor.runNow(id)).isEmpty();
        checks.runDue();
        assertThat(action(id)).containsEntry("restore_outcome", "LOCATED").containsEntry("attempts", 0);
        assertThat(barrier.isUp()).isFalse();
        finishPublish(id, report);
    }

    @Test
    void shouldLiftAndLeaveAnUnfinishedStepWhenTheScrubLostTheNumberAndMarker() {
        UUID marker = UUID.randomUUID();

        UUID id = restore(cleanup(marker, PRIVATE, null), "UNCERTAIN", "UNPROVEN");

        verify(issues).findByMarker(any(), eq(marker.toString()), eq(since));
        assertThat(action(id))
                .containsEntry("stop_reason", "RESTORE_UNPROVEN")
                .containsEntry("restore_reason", "MARKER_REMOVED");
        var step = cleanups.findByIdAndManualSinceNotNull(cleanupId).orElseThrow();
        assertThat(step.getManualStep()).isEqualTo(ProductFeedbackCleanup.ManualStep.UNFINISHED);
        assertThat(step.getIssueNumber()).isNull();
        assertThat(step.getMarker()).isEqualTo(marker);
        assertThat(step.getRepository()).isEqualTo(PRIVATE.fullName());
        assertThat(executor.runNow(id)).isEmpty();
        noCreate();
        verifyNoInteractions(updates);
    }

    @Test
    void shouldCheckAFilingAndAPublishUsingTheReportCreationTime() {
        UUID reportId = UUID.randomUUID();
        Instant reportCreated = Instant.parse("2026-01-01T00:00:00Z");
        Instant requested = Instant.parse("2026-01-03T00:00:00Z");
        var repository = new Repository(1L, "R1", "fixture/reports", 1L, true);

        transactions.executeWithoutResult(status -> {
            jdbc.update("""
                INSERT INTO restore_barrier (id, held_since, lifted_at, lift_counts)
                     VALUES (1, TIMESTAMPTZ '2026-01-02 00:00:00+00', TIMESTAMPTZ '2026-01-02 01:00:00+00', '{}')
                ON CONFLICT (id) DO UPDATE SET held_since = excluded.held_since,
                     lifted_at = excluded.lifted_at, lift_counts = excluded.lift_counts
                """);
            queue.enqueue(new FileIssueAdapter.Payload(reportId, 1, repository, requested, null), null, reportCreated);
            queue.publish(reportId, requested, null, reportCreated);

            assertThat(jdbc.queryForList("""
                    SELECT kind || ':' || restore_outcome FROM agent_action WHERE lane_key = ?
                    """, String.class, FileIssueAdapter.lane(reportId)))
                    .containsExactlyInAnyOrder("FILE_ISSUE:PENDING", "PUBLISH_REPORT:PENDING");
            status.setRollbackOnly();
        });
    }

    /** The barrier covers the whole instance. Set aside earlier tests' live rows as RestoreReconcileTest does. */
    private UUID restore(ActionRequest request, String state, String outcome) {
        UUID id = actions.enqueue(request);
        ActionTestSupport.raiseBarrier(context, context.getBean(FileIssueAdapter.class));
        jdbc.update("""
                UPDATE agent_action SET restore_outcome = 'REPEATS', check_after = NULL
                 WHERE restore_outcome = 'PENDING' AND id <> ?
                """, id);
        assertThat(action(id)).containsEntry("restore_outcome", "PENDING");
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
        assertThat(barrier.isUp()).isFalse();
        return id;
    }

    private Map<String, @Nullable Object> action(UUID id) {
        return jdbc.queryForMap("""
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
        assertThat(filing.getPredecessorIssueNodeId()).isEqualTo(PRIVATE_ISSUE.nodeId());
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
        reportId = report.getId();
        // Follow-up queues a fresh command using the creation time from the restored report.
        jdbc.update("UPDATE product_feedback SET created_at = ? WHERE id = ?", Timestamp.from(since), report.getId());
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

    private static void link(ProductFeedbackFiling filing, ProductFeedbackIssues.Issue issue) {
        filing.setIssueNumber(issue.number());
        filing.setIssueNodeId(issue.nodeId());
        filing.setIssueUrl(issue.url());
        filing.setIssueOpen(true);
    }

    private ActionRequest file(ProductFeedback report, Repository repository) {
        var filing = filings.save(filing(report, repository, FilingState.FILING));
        var text = new FileIssueAdapter.IssueText(
                report.getMessage(), "<!-- " + IssueRenderer.markerText(report.getId()) + " -->", null);
        var payload = new FileIssueAdapter.Payload(report.getId(), filing.getAttempt(), repository, since, text);
        return FileIssueAdapter.request(mapper, payload, report.getAccountId(), since);
    }

    private ActionRequest cleanup(UUID marker, Repository repository, ProductFeedbackIssues.@Nullable Issue issue) {
        var record = new ProductFeedbackCleanup(
                repository.fullName(),
                repository.id(),
                repository.installationId(),
                marker,
                issue == null ? null : issue.number(),
                !repository.isPrivate(),
                since,
                Instant.now());
        record.setId(cleanupId);
        if (issue != null) record.setIssueNodeId(issue.nodeId());
        cleanups.save(record);
        return CleanupIssueAdapter.request(
                mapper, cleanupId, record.getCreatedAt().plus(CleanupService.MANUAL_AFTER));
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
        assertThat(filing.getState()).isEqualTo(FilingState.FILED);
        assertThat(filing.getRoute()).isEqualTo(repository.isPrivate() ? FilingRoute.PRIVATE : FilingRoute.PUBLIC);
        assertThat(filing.getRepositoryId()).isEqualTo(repository.id());
        assertThat(filing.getIssueNumber()).isEqualTo(issue.number());
        assertThat(filing.getIssueNodeId()).isEqualTo(issue.nodeId());
        assertThat(filing.getIssueUrl()).isEqualTo(issue.url());
        return filing;
    }
}
