package de.tum.cit.aet.hephaestus.reviews.scan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.agentruns.adapter.AgentPersonDataCatalog;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.job.RefusalOutcome;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCancellationReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobStateConflictException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeQueryAdapter;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueue;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewScanReuse;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewScanStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFact;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFacts;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanExecutionSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class ScanReviewIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ReviewQueue runtimeQueue;

    @Autowired
    private AgentRuns agentRuns;

    @Autowired
    private ReviewRuntimeRepository runtimeRows;

    @Autowired
    private RunModelUsage modelUsage;

    @Autowired
    private ReviewService reviews;

    private ReviewJob job(long workspace, UUID review) {
        var job = new ReviewJob();
        job.setReviewId(review);
        RuntimeJobTestData.initialize(job, workspace);
        job.setConfigSnapshot(new JsonMapper().createObjectNode());
        job.prePersist();
        return job;
    }

    @Test
    void shouldFindTheOutcomeOfTheLastRefusedJobThatEnded() {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("scan-last-refusal"));
        var review = UUID.randomUUID();
        var now = Instant.now();
        var earlier = refused(workspace.getId(), review, "AUTHORITY_CHANGED");
        ReviewJobFixtures.withStatus(earlier, ReviewJobStatus.FAILED);
        earlier.setCompletedAt(now.minusSeconds(60));
        RuntimeJobTestData.persistParent(jdbc, earlier, ReviewKind.SCAN);
        jobs.saveAndFlush(earlier);
        var later = refused(workspace.getId(), review, "PRACTICES_DISABLED");
        later.setInput(earlier.getInput());
        ReviewJobFixtures.withStatus(later, ReviewJobStatus.FAILED);
        later.setCompletedAt(now);
        RuntimeJobTestData.persistRun(jdbc, later);
        jobs.saveAndFlush(later);
        // Queued again, with the outcome of its earlier attempt.
        var queued = refused(workspace.getId(), review, "TEAM_AI_NOT_PERMITTED");
        queued.setInput(earlier.getInput());
        RuntimeJobTestData.persistRun(jdbc, queued);
        jobs.saveAndFlush(queued);

        assertThat(jobs.findAuthorityRefusal(review, workspace.getId())).contains("PRACTICES_DISABLED");
    }

    private ReviewJob refused(long workspace, UUID review, String outcome) {
        var job = job(workspace, review);
        job.dropReport(RefusalOutcome.valueOf(outcome));
        return job;
    }

    @Test
    void serialFileJobsUseTheSameQueueAndWaitForTerminalProcessing() {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("serial-scan-runtime"));
        var first = RuntimeJobTestData.persistParent(jdbc, job(workspace.getId(), UUID.randomUUID()), ReviewKind.SCAN);
        jobs.saveAndFlush(first);
        var second = job(workspace.getId(), first.getReviewId());
        second.setInput(first.getInput());
        var root = new ItemRef(workspace.getId(), first.getInput().itemId(), new ItemKind("test.item"), 1L, null, null);
        var review = new ReviewSnapshot(
                first.getReviewId(),
                workspace.getId(),
                root,
                ReviewKind.SCAN,
                new ItemVersion("test:1", null),
                ReviewOrigin.REQUEST,
                0,
                List.of());
        assertThat(runtimeQueue.enqueue(
                        review, first.getInput().itemId(), first.getInput().assignments()))
                .isEqualTo(first.getId());
        long otherFile = first.getInput().itemId() + 1;
        assertThatThrownBy(() -> runtimeQueue.enqueue(
                        review, otherFile, List.of(new ReviewAssignmentId(first.getReviewId(), 1, otherFile))))
                .isInstanceOf(ReviewJobStateConflictException.class);
        assertThat(jobs.findByReviewIdAndWorkspaceIdAndStatusIn(
                        first.getReviewId(),
                        workspace.getId(),
                        Set.of(ReviewJobStatus.QUEUED, ReviewJobStatus.RUNNING)))
                .isPresent();
        transactions.executeWithoutResult(status -> {
            var stored = jobs.findByIdAndWorkspaceIdForUpdate(first.getId(), workspace.getId())
                    .orElseThrow();
            ReviewJobFixtures.withStatus(stored, ReviewJobStatus.COMPLETED);
            stored.setCompletedAt(Instant.now());
            stored.setProcessingStatus(ProcessingStatus.PENDING);
            jobs.saveAndFlush(stored);
            RuntimeJobTestData.persistRun(jdbc, stored);
        });
        assertThat(jobs.hasUnsettledInvocation(workspace.getId(), first.getReviewId()))
                .isTrue();
        var candidate = jobs.findTerminalForProcessing(100, 0).stream()
                .filter(row -> row.getId().equals(first.getId()))
                .findFirst()
                .orElseThrow();
        assertThat(candidate.getWorkspaceId()).isEqualTo(workspace.getId());
        assertThat(candidate.getReviewId()).isEqualTo(first.getReviewId());
        assertThat(jobs.hasUnsettledInvocation(workspace.getId() + 1000, first.getReviewId()))
                .isFalse();
        transactions.executeWithoutResult(status -> {
            var stored = jobs.findByIdAndWorkspaceIdForUpdate(first.getId(), workspace.getId())
                    .orElseThrow();
            stored.setProcessingStatus(ProcessingStatus.DONE);
            jobs.saveAndFlush(stored);
        });
        assertThat(jobs.hasUnsettledInvocation(workspace.getId(), first.getReviewId()))
                .isFalse();
        var saved = jobs.saveAndFlush(RuntimeJobTestData.persistParent(jdbc, second));
        assertThat(saved.getReviewId()).isEqualTo(first.getReviewId());
        assertThat(RuntimeJobTestData.jobsOf(jdbc, workspace.getId(), first.getReviewId()))
                .hasSize(2);
        assertThat(Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT kind FROM review WHERE id=? AND workspace_id=?",
                        String.class,
                        first.getReviewId(),
                        workspace.getId())))
                .isEqualTo("SCAN");
    }

    @Test
    void shouldEndAScanForCapacityInsteadOfQueueingItsNextFileOnceCapacityCancelledAJob() {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("scan-no-sandbox-room"));
        var cancelled = job(workspace.getId(), UUID.randomUUID());
        ReviewJobFixtures.withStatus(cancelled, ReviewJobStatus.CANCELLED);
        cancelled.setCancellationReason(ReviewJobCancellationReason.NO_SANDBOX_ROOM);
        cancelled.setCompletedAt(Instant.now());
        cancelled.setProcessingStatus(ProcessingStatus.FAILED);
        RuntimeJobTestData.persistParent(jdbc, cancelled, ReviewKind.SCAN);
        jobs.saveAndFlush(cancelled);
        jdbc.update(
                "UPDATE review SET status='RUNNING' WHERE id=? AND workspace_id=?",
                cancelled.getReviewId(),
                workspace.getId());
        var queue = advanceWithAnotherFile(cancelled, workspace.getId());
        verify(queue, never()).enqueue(any(), anyLong(), any());
        assertThat(jdbc.queryForMap(
                        "SELECT status, stop_reason FROM review WHERE id=? AND workspace_id=?",
                        cancelled.getReviewId(),
                        workspace.getId()))
                .containsEntry("status", "CANCELLED")
                .containsEntry("stop_reason", "NO_SANDBOX_ROOM");
    }

    @Test
    void shouldQueueTheNextFileWhenThePreviousJobWasRemoved(@Autowired AgentPersonDataCatalog catalog) {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("scan-next-file"));
        var first = job(workspace.getId(), UUID.randomUUID());
        RuntimeJobTestData.persistParent(jdbc, first, ReviewKind.SCAN);
        jobs.saveAndFlush(first);
        jdbc.update(
                "UPDATE review SET status='RUNNING' WHERE id=? AND workspace_id=?",
                first.getReviewId(),
                workspace.getId());
        var store = catalog.contributors().stream()
                .filter(entry -> entry.store().equals("review_job"))
                .findFirst()
                .orElseThrow();
        var selection = new PersonDataSelection(List.of(new PersonDataSelection.RowKey(
                Map.of("id", first.getId().toString(), "workspace_id", Long.toString(workspace.getId())))));
        var person = new PersonScope(null, List.of(), List.of());
        store.prepareErasure(selection, person);
        assertThat(jdbc.queryForObject(
                        "SELECT processing_status FROM review_job WHERE id=?", String.class, first.getId()))
                .isEqualTo("FAILED");
        transactions.executeWithoutResult(status -> store.erase(selection, person));
        assertThat(jdbc.queryForList("SELECT id FROM review_job WHERE id=?", first.getId()))
                .isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT status FROM review WHERE id=? AND workspace_id=?",
                        String.class,
                        first.getReviewId(),
                        workspace.getId()))
                .isEqualTo("RUNNING");
        var queue = advanceWithAnotherFile(first, workspace.getId());
        verify(queue).enqueue(any(), anyLong(), any());
    }

    private ReviewQueue advanceWithAnotherFile(ReviewJob previous, long workspaceId) {
        var file = RuntimeReviewTestData.assignment(null, null);
        var review = new ReviewSnapshot(
                previous.getReviewId(),
                workspaceId,
                new ItemRef(workspaceId, previous.getInput().itemId(), new ItemKind("test.item"), 1L, null, null),
                ReviewKind.SCAN,
                new ItemVersion("test:1", null),
                ReviewOrigin.REQUEST,
                0,
                List.of(file.practice()));
        var scans = mock(ReviewScanStore.class);
        when(scans.pending(anyLong(), any(), anyInt())).thenReturn(List.of(file));
        var budget = mock(ScanBudget.class);
        when(budget.permits(any(), any())).thenReturn(true);
        var queue = mock(ReviewQueue.class);
        var driver = new ScanDriver(
                scans,
                mock(ReviewScanReuse.class),
                reviews,
                mock(ReviewStart.class),
                mock(ScanService.class),
                budget,
                queue,
                jobs,
                mock(ReviewJobLifecycleService.class),
                transactions,
                new ScanProperties(100, 10000, Duration.ofMinutes(1), Duration.ofHours(24)),
                Clock.systemUTC());

        transactions.executeWithoutResult(status -> driver.advance(new ScanExecutionSnapshot(
                review,
                ReviewStatus.RUNNING,
                BigDecimal.TEN,
                Instant.now(),
                false,
                false,
                true,
                true,
                Set.of(file.practice().practiceId()),
                2,
                0,
                0,
                1)));

        return queue;
    }

    @ParameterizedTest
    @ValueSource(strings = {"AUTHORITY_CHANGED", "PRACTICES_DISABLED", "TEAM_AI_NOT_PERMITTED"})
    void shouldEndAScanWithTheReasonOfItsRefusedFileInsteadOfQueueingItsNextOne(String reason) {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(
                "scan-refused-" + reason.toLowerCase(Locale.ROOT).replace('_', '-')));
        var refused = job(workspace.getId(), UUID.randomUUID());
        ReviewJobFixtures.withStatus(refused, ReviewJobStatus.FAILED);
        refused.setCompletedAt(Instant.now());
        refused.setProcessingStatus(ProcessingStatus.DONE);
        refused.dropReport(RefusalOutcome.valueOf(reason));
        RuntimeJobTestData.persistParent(jdbc, refused, ReviewKind.SCAN);
        jobs.saveAndFlush(refused);
        jdbc.update(
                "UPDATE review SET status='RUNNING' WHERE id=? AND workspace_id=?",
                refused.getReviewId(),
                workspace.getId());
        var file = RuntimeReviewTestData.assignment(null, null);
        var review = new ReviewSnapshot(
                refused.getReviewId(),
                workspace.getId(),
                new ItemRef(workspace.getId(), refused.getInput().itemId(), new ItemKind("test.item"), 1L, null, null),
                ReviewKind.SCAN,
                new ItemVersion("test:1", null),
                ReviewOrigin.REQUEST,
                0,
                List.of(file.practice()));
        var scans = mock(ReviewScanStore.class);
        when(scans.pending(anyLong(), any(), anyInt())).thenReturn(List.of(file));
        var budget = mock(ScanBudget.class);
        when(budget.permits(any(), any())).thenReturn(true);
        var queue = mock(ReviewQueue.class);
        var driver = new ScanDriver(
                scans,
                mock(ReviewScanReuse.class),
                reviews,
                mock(ReviewStart.class),
                mock(ScanService.class),
                budget,
                queue,
                jobs,
                mock(ReviewJobLifecycleService.class),
                transactions,
                new ScanProperties(100, 10000, Duration.ofMinutes(1), Duration.ofHours(24)),
                Clock.systemUTC());

        // One file was judged before the narrowing, and a second one waits.
        transactions.executeWithoutResult(status -> driver.advance(new ScanExecutionSnapshot(
                review,
                ReviewStatus.RUNNING,
                BigDecimal.TEN,
                Instant.now(),
                false,
                false,
                true,
                true,
                Set.of(file.practice().practiceId()),
                2,
                1,
                0,
                0)));

        verify(queue, never()).enqueue(any(), anyLong(), any());
        assertThat(jdbc.queryForMap(
                        "SELECT status, stop_reason FROM review WHERE id=? AND workspace_id=?",
                        refused.getReviewId(),
                        workspace.getId()))
                .containsEntry("status", "PARTIAL")
                .containsEntry("stop_reason", reason);
    }

    @Test
    void shouldSkipSettledHistoryBeforeLimitingCompletionCandidatesAcrossWorkspaces() {
        var firstWorkspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("completion-native-first"));
        var secondWorkspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("completion-native-second"));
        var historyAt = Instant.parse("2000-01-01T00:00:00Z");
        var modernAt = historyAt.plusSeconds(60);
        var historical = job(firstWorkspace.getId(), UUID.randomUUID());
        historical.setId(historical.getReviewId());
        ReviewJobFixtures.withStatus(historical, ReviewJobStatus.COMPLETED);
        historical.setCompletedAt(historyAt);
        historical.setProcessingStatus(ProcessingStatus.DONE);
        RuntimeJobTestData.persistParent(jdbc, historical);
        jobs.saveAndFlush(historical);
        jdbc.update(
                "UPDATE review SET checks=CAST(? AS jsonb) WHERE id=? AND workspace_id=?",
                "{\"MIGRATION\":{\"jobStatus\":\"COMPLETED\",\"processingStatus\":\"NONE\"}}",
                historical.getReviewId(),
                firstWorkspace.getId());

        var nativeNone = job(firstWorkspace.getId(), historical.getReviewId());
        nativeNone.setInput(historical.getInput());
        ReviewJobFixtures.withStatus(nativeNone, ReviewJobStatus.FAILED);
        nativeNone.setCompletedAt(modernAt);
        RuntimeJobTestData.persistParent(jdbc, nativeNone);
        jobs.saveAndFlush(nativeNone);
        var nativePending = job(secondWorkspace.getId(), UUID.randomUUID());
        ReviewJobFixtures.withStatus(nativePending, ReviewJobStatus.COMPLETED);
        nativePending.setCompletedAt(modernAt.plusSeconds(1));
        nativePending.setProcessingStatus(ProcessingStatus.PENDING);
        RuntimeJobTestData.persistParent(jdbc, nativePending);
        jobs.saveAndFlush(nativePending);

        var candidates = jobs.findTerminalForProcessing(2, 0);
        assertThat(jobs.findTerminalForProcessing(1, 1))
                .extracting(ReviewJobRepository.CompletionCandidate::getId)
                .containsExactly(nativePending.getId());
        assertThat(candidates)
                .extracting(ReviewJobRepository.CompletionCandidate::getId)
                .containsExactly(nativeNone.getId(), nativePending.getId());
        assertThat(candidates)
                .extracting(ReviewJobRepository.CompletionCandidate::getWorkspaceId)
                .containsExactly(firstWorkspace.getId(), secondWorkspace.getId());
        assertThat(jobs.findByIdAndWorkspaceId(historical.getId(), firstWorkspace.getId()))
                .get()
                .extracting(ReviewJob::getStatus, ReviewJob::getProcessingStatus)
                .containsExactly(ReviewJobStatus.COMPLETED, ProcessingStatus.DONE);
        assertThat(jobs.findByIdAndWorkspaceId(nativePending.getId(), firstWorkspace.getId()))
                .isEmpty();
    }

    @Test
    void timingUsesPinnedProductCohortsAndSeparatesPublicFromPrivateCompletion() {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("runtime-timing-cohort"));
        var at = Instant.parse("2026-10-14T10:00:00Z");
        var first = job(workspace.getId(), UUID.randomUUID());
        RuntimeJobTestData.persistParent(jdbc, first);
        // The run offered the job at `at`; an ended run is final, so it is set while the run still queues.
        jdbc.update("UPDATE agent_run SET available_at=? WHERE id=?", Timestamp.from(at), first.getRunId());
        first.setStartedAt(at.plusSeconds(10));
        first.setExecutionStartedAt(at.plusSeconds(20));
        first.setCompletedAt(at.plusSeconds(100));
        ReviewJobFixtures.withStatus(first, ReviewJobStatus.COMPLETED);
        first.setProcessingStatus(ProcessingStatus.DONE);
        first = RuntimeJobTestData.save(transactions, jdbc, jobs, first);
        var held = job(workspace.getId(), first.getReviewId());
        held.setInput(first.getInput());
        jobs.saveAndFlush(RuntimeJobTestData.persistParent(jdbc, held));
        RuntimeJobTestData.hold(jdbc, held, AgentRunHold.BUDGET);
        var retained = UUID.randomUUID();
        var facts = mock(ReviewTimingFactsQuery.class);
        var from = at.minusSeconds(10);
        var to = at.plusSeconds(1000);
        when(facts.window(workspace.getId(), from, to))
                .thenReturn(List.of(
                        new ReviewTimingFact(
                                first.getReviewId(),
                                ReviewOrigin.REQUEST,
                                at,
                                null,
                                at.plusSeconds(100),
                                at.plusSeconds(30),
                                at.plusSeconds(40),
                                at.plusSeconds(90),
                                null,
                                true,
                                false),
                        new ReviewTimingFact(
                                retained,
                                ReviewOrigin.REQUEST,
                                at,
                                null,
                                at.plusSeconds(60),
                                at.plusSeconds(20),
                                at.plusSeconds(30),
                                null,
                                null,
                                true,
                                false)));
        when(facts.facts(workspace.getId(), List.of(first.getReviewId(), retained), from, to))
                .thenReturn(new ReviewTimingFacts(0, Set.of(), 0, Set.of(), Set.of(), Set.of(), 0, 0));
        var adapter = new ReviewRuntimeQueryAdapter(jobs, runtimeRows, agentRuns, modelUsage, facts);
        var timing = adapter.timing(workspace.getId(), from, to, at.plusSeconds(10));
        assertThat(Objects.requireNonNull(timing.stages().get("ASKED")).count()).isEqualTo(2);
        assertThat(timing.waitingLong()).isZero();
        var queue = adapter.queue(workspace.getId(), at.plusSeconds(1000), 10, Set.of(first.getReviewId(), retained));
        assertThat(queue.waiting()).isZero();
        assertThat(queue.heldForBudget()).isEqualTo(1);
        assertThat(queue.oldestWaitingSince()).isNull();
        assertThat(Objects.requireNonNull(timing.stages().get("QUEUE")).medianSeconds())
                .isEqualTo(10d);
        assertThat(Objects.requireNonNull(timing.stages().get("POSTED")).count())
                .isEqualTo(2);
        assertThat(Objects.requireNonNull(timing.stages().get("TOTAL")).medianSeconds())
                .isEqualTo(35d);
        assertThat(Objects.requireNonNull(timing.stages().get("TOTAL")).p90Seconds())
                .isEqualTo(39d);
        assertThat(Objects.requireNonNull(timing.total()).model()).isEqualTo(10d);
        assertThat(Objects.requireNonNull(timing.finished()).model()).isEqualTo(80d);
        assertThat(Objects.requireNonNull(timing.stages().get("READ")).medianSeconds())
                .isEqualTo(60d);
    }
}
