package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.context.AttemptFolderBusyException;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.SandboxResult;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.SandboxSpec;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.FrozenModel;
import de.tum.cit.aet.hephaestus.aimodels.config.RunModelPortFixtures;
import de.tum.cit.aet.hephaestus.platform.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusal;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class ReviewSandboxRunsTest extends BaseUnitTest {
    @TempDir
    Path root;

    private static ClusterLock preparationLocks() {
        var locks = mock(ClusterLock.class);
        when(locks.call(anyString(), any(), any())).thenAnswer(invocation -> {
            Supplier<?> prepare = invocation.getArgument(2);
            return Optional.of(prepare.get());
        });
        return locks;
    }

    @Test
    void shouldCancelAnAttemptWhoseRecordedInputsWereErasedBeforePreparingIt() {
        var jobs = mock(ReviewJobRepository.class);
        var reviewRuns = mock(ReviewRunKind.class);
        var preparation = mock(ReviewAttemptPreparation.class);
        var results = mock(ReviewAttemptResults.class);
        var mapper = new JsonMapper();
        var fence = new AgentRunFence(UUID.randomUUID(), 7, 1);
        var job = RuntimeJobTestData.attempt(new ReviewJob(), 0);
        job.setId(UUID.randomUUID());
        job.setWorkspaceId(7);
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        job.setRunId(fence.runId());
        job.setCapture(mapper.createObjectNode().put("inputsErased", true));
        when(jobs.findByRunIdAndWorkspaceId(fence.runId(), 7)).thenReturn(Optional.of(job));
        var sandbox = new AgentSandboxes.LiveSandbox(
                UUID.randomUUID(), 7, "review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
        var run = new SandboxRun(sandbox, fence, AgentRunKind.REVIEW, 0);
        var measurements = new ReviewAttemptMeasurements(
                preparation,
                mock(ReviewAttemptCustody.class),
                jobs,
                mock(SandboxWorkspaceManager.class),
                mock(JobEvidenceFiles.class),
                new SandboxGatewaySessions(),
                mock(TransactionTemplate.class),
                RunModelPortFixtures.frozenModels(mapper),
                results,
                reviewRuns,
                mock(AgentRuns.class),
                mock(ClusterLock.class));

        assertThatThrownBy(() -> measurements.get(run)).isInstanceOf(StaleRunException.class);

        verify(reviewRuns).cancelInvalidatedRun(fence.run());
        verifyNoInteractions(preparation, results);
    }

    @Test
    void shouldEndTheRunWhenItsPreparationRefusedBecauseAuthorityNarrowed() {
        var measurements = mock(ReviewAttemptMeasurements.class);
        var authority = mock(AgentRunAuthority.class);
        var runs = mock(AgentRuns.class);
        var fence = new AgentRunFence(UUID.randomUUID(), 7, 1);
        var run = new SandboxRun(
                new AgentSandboxes.LiveSandbox(
                        UUID.randomUUID(), 7, "review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW),
                fence,
                AgentRunKind.REVIEW,
                0);
        // The preparation refused under its lock, so it could not end the run there.
        var refused = new AuthorityRefusedException(new AuthorityRefusal(
                AuthorityBoundary.CONTEXT_READ, AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED));
        when(measurements.get(run)).thenThrow(refused);
        var runtime = new ReviewSandboxRuns(
                mock(ReviewJobClaimService.class),
                new ReviewAttemptCustody(runs),
                mock(ReviewJobRepository.class),
                new SandboxGatewaySessions(),
                JsonMapper.builder().build(),
                mock(ReviewAttemptResults.class),
                mock(ReviewRunKind.class),
                runs,
                mock(AttemptCopyReceipts.class),
                measurements,
                authority,
                RunModelPortFixtures.frozenModels(new JsonMapper()));

        assertThatThrownBy(() -> runtime.context(run)).isSameAs(refused);
        verify(authority).endRefused(fence, refused);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRetryBusyPreparationBeforeRemovingTheArchiveAndInputs(boolean lockTimeout) throws Exception {
        var mapper = JsonMapper.builder().build();
        var runs = mock(AgentRuns.class);
        when(runs.isCurrent(any(), eq(1))).thenReturn(true);
        var custody = new ReviewAttemptCustody(runs);
        var jobs = mock(ReviewJobRepository.class);
        var preparation = mock(ReviewAttemptPreparation.class);
        var workspaces = mock(SandboxWorkspaceManager.class);
        var sessions = new SandboxGatewaySessions();
        var transactions = mock(TransactionTemplate.class);
        var results = mock(ReviewAttemptResults.class);
        var reviewRuns = mock(ReviewRunKind.class);
        UUID jobId = UUID.randomUUID();
        var fence = new AgentRunFence(UUID.randomUUID(), 7, 1);
        var job = new ReviewJob();
        job.setId(jobId);
        job.setWorkspaceId(7);
        job.setRunId(fence.runId());
        job.setReviewId(UUID.randomUUID());
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        var snapshot = new ConfigSnapshot(
                ConfigSnapshot.SCHEMA_VERSION,
                new FrozenModel(
                        LlmApiProtocol.OPENAI_COMPLETIONS,
                        "https://model.invalid/v1",
                        "model",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        false),
                null,
                null,
                600);
        job.setConfigSnapshot(snapshot.toJson(mapper));
        when(jobs.findByRunIdAndWorkspaceId(fence.runId(), 7)).thenReturn(Optional.of(job));
        Path archive = Files.writeString(root.resolve("input.tar"), "personal evidence archive");
        Path copiedPerson = Files.writeString(root.resolve("person.json"), "personal evidence");
        var inputs = new PreparedJobInputs(
                Map.of("context/person.json", copiedPerson),
                List.of(),
                List.of(() -> {
                    assertThat(archive)
                            .as("archive removal precedes release of the original folder")
                            .doesNotExist();
                    Files.delete(copiedPerson);
                }),
                null,
                null);
        var spec = mock(SandboxSpec.class);
        when(spec.workDeadline()).thenReturn(Instant.now().plusSeconds(600));
        when(workspaces.createInputArchive(any(), anyMap(), anyMap(), anyList()))
                .thenReturn(new SandboxWorkspaceManager.InputArchive(archive, 1024));
        var runtime = new ReviewSandboxRuns(
                mock(ReviewJobClaimService.class),
                custody,
                jobs,
                sessions,
                mapper,
                results,
                reviewRuns,
                runs,
                mock(AttemptCopyReceipts.class),
                new ReviewAttemptMeasurements(
                        preparation,
                        custody,
                        jobs,
                        workspaces,
                        mock(JobEvidenceFiles.class),
                        sessions,
                        transactions,
                        RunModelPortFixtures.frozenModels(mapper),
                        results,
                        reviewRuns,
                        runs,
                        preparationLocks()),
                mock(AgentRunAuthority.class),
                RunModelPortFixtures.frozenModels(new JsonMapper()));
        var sandbox = new AgentSandboxes.LiveSandbox(
                UUID.randomUUID(), 7, "review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
        var run = new SandboxRun(sandbox, fence, AgentRunKind.REVIEW, 0);

        RuntimeException contention = lockTimeout
                ? new CannotAcquireLockException("canceling statement due to lock timeout")
                : new AttemptFolderBusyException("Another local request holds the folder");
        when(preparation.prepare(eq(jobId), eq(job), eq(fence), any(), any())).thenThrow(contention);
        assertThatThrownBy(() -> runtime.context(run)).isInstanceOfSatisfying(ErrorResponseException.class, busy -> {
            assertThat(busy.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(busy.getHeaders().getFirst("Retry-After")).isEqualTo("1");
        });
        verifyNoInteractions(results, reviewRuns, transactions, runs, workspaces);
        when(preparation.prepare(eq(jobId), eq(job), eq(fence), any(), any()))
                .thenReturn(new ReviewAttemptPreparation.PreparedSandbox(spec, inputs, false));
        runtime.context(run);
        var session = runtime.session(run);
        assertThat(archive).exists();
        assertThat(copiedPerson).exists();
        custody.releaseEnded();
        when(preparation.prepare(eq(jobId), eq(job), eq(fence), any(), any()))
                .thenThrow(new ResultAdmissionService.StaleAttemptException());
        assertThatThrownBy(() -> runtime.context(run)).isInstanceOf(StaleRunException.class);

        assertThat(archive).doesNotExist();
        assertThat(copiedPerson).doesNotExist();
        assertThatThrownBy(session::download).isInstanceOf(ResponseStatusException.class);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEndNothingWhenAFailedPreparationsCheckpointIsUnreadableOrLost(boolean unreadable) {
        var mapper = new JsonMapper();
        var job = new ReviewJob();
        job.setId(UUID.randomUUID());
        job.setWorkspaceId(7);
        job.setRunId(UUID.randomUUID());
        job.setReviewId(UUID.randomUUID());
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        job.setConfigSnapshot(new ConfigSnapshot(
                        ConfigSnapshot.SCHEMA_VERSION,
                        new FrozenModel(
                                LlmApiProtocol.OPENAI_COMPLETIONS,
                                "https://model.invalid/v1",
                                "model",
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                false),
                        null,
                        null,
                        600)
                .toJson(mapper));
        var fence = new AgentRunFence(job.getRunId(), 7, 1);
        var jobs = mock(ReviewJobRepository.class);
        when(jobs.findByRunIdAndWorkspaceId(fence.runId(), 7)).thenReturn(Optional.of(job));
        var preparation = mock(ReviewAttemptPreparation.class);
        var results = mock(ReviewAttemptResults.class);
        var reviewRuns = mock(ReviewRunKind.class);
        var transactions = mock(TransactionTemplate.class);
        var runs = mock(AgentRuns.class);
        var workspaces = mock(SandboxWorkspaceManager.class);
        var attemptCustody = new ReviewAttemptCustody(runs);
        var gatewaySessions = new SandboxGatewaySessions();
        var runtime = new ReviewSandboxRuns(
                mock(ReviewJobClaimService.class),
                attemptCustody,
                jobs,
                gatewaySessions,
                mapper,
                results,
                reviewRuns,
                runs,
                mock(AttemptCopyReceipts.class),
                new ReviewAttemptMeasurements(
                        preparation,
                        attemptCustody,
                        jobs,
                        workspaces,
                        mock(JobEvidenceFiles.class),
                        gatewaySessions,
                        transactions,
                        RunModelPortFixtures.frozenModels(mapper),
                        results,
                        reviewRuns,
                        runs,
                        preparationLocks()),
                mock(AgentRunAuthority.class),
                RunModelPortFixtures.frozenModels(new JsonMapper()));
        var sandbox = new AgentSandboxes.LiveSandbox(
                UUID.randomUUID(), 7, ReviewRunKind.subject(job.getReviewId()), AgentSandboxKind.REVIEW);
        var run = new SandboxRun(sandbox, fence, AgentRunKind.REVIEW, 0);
        when(preparation.prepare(any(), any(), any(), any(), any())).thenAnswer(invocation -> {
            if (!unreadable) ReviewJobFixtures.withStatus(job, ReviewJobStatus.CANCELLED);
            throw new JobPreparationException("The review inputs could not be captured");
        });
        if (unreadable) {
            when(preparation.published(job.getId(), fence))
                    .thenThrow(new DataAccessResourceFailureException("The outcome cannot be read"));
            assertThatThrownBy(() -> runtime.context(run))
                    .isInstanceOfSatisfying(ErrorResponseException.class, busy -> {
                        assertThat(busy.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                        assertThat(busy.getHeaders().getFirst("Retry-After")).isEqualTo("1");
                    });
        } else {
            when(preparation.published(job.getId(), fence)).thenReturn(Optional.empty());
            assertThatThrownBy(() -> runtime.context(run)).isInstanceOf(StaleRunException.class);
        }
        assertThat(job.getStatus()).isEqualTo(unreadable ? ReviewJobStatus.RUNNING : ReviewJobStatus.CANCELLED);
        verifyNoInteractions(results, reviewRuns, transactions, runs, workspaces);
    }

    @Test
    void shouldReleaseAnInterruptedPreparationWithoutWaitingForItsOwnCacheLoad() {
        var mapper = new JsonMapper();
        var jobs = mock(ReviewJobRepository.class);
        var fence = new AgentRunFence(UUID.randomUUID(), 7, 1);
        var job = RuntimeJobTestData.attempt(new ReviewJob(), 0);
        job.setId(UUID.randomUUID());
        job.setWorkspaceId(7);
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        job.setRunId(fence.runId());
        job.setReviewId(UUID.randomUUID());
        job.setConfigSnapshot(new ConfigSnapshot(
                        ConfigSnapshot.SCHEMA_VERSION,
                        new FrozenModel(
                                LlmApiProtocol.OPENAI_COMPLETIONS,
                                "https://model.invalid/v1",
                                "model",
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                false),
                        null,
                        null,
                        600)
                .toJson(mapper));
        when(jobs.findByRunIdAndWorkspaceId(fence.runId(), 7)).thenReturn(Optional.of(job));
        var preparation = mock(ReviewAttemptPreparation.class);
        when(preparation.prepare(any(), any(), any(), any(), any()))
                .thenThrow(new ReviewAttemptPreparation.FreshEpochRequired());
        var reviewRuns = mock(ReviewRunKind.class);
        when(reviewRuns.requeue(any(), any(), any(), any(), any())).thenReturn(true);
        var transactions = mock(TransactionTemplate.class);
        doAnswer(invocation -> {
                    Consumer<TransactionStatus> action = invocation.getArgument(0);
                    action.accept(mock(TransactionStatus.class));
                    return null;
                })
                .when(transactions)
                .executeWithoutResult(any());
        var runs = mock(AgentRuns.class);
        var attemptCustody = new ReviewAttemptCustody(runs);
        var gatewaySessions = new SandboxGatewaySessions();
        var attemptResults = mock(ReviewAttemptResults.class);
        var runtime = new ReviewSandboxRuns(
                mock(ReviewJobClaimService.class),
                attemptCustody,
                jobs,
                gatewaySessions,
                mapper,
                attemptResults,
                reviewRuns,
                runs,
                mock(AttemptCopyReceipts.class),
                new ReviewAttemptMeasurements(
                        preparation,
                        attemptCustody,
                        jobs,
                        mock(SandboxWorkspaceManager.class),
                        mock(JobEvidenceFiles.class),
                        gatewaySessions,
                        transactions,
                        RunModelPortFixtures.frozenModels(mapper),
                        attemptResults,
                        reviewRuns,
                        runs,
                        preparationLocks()),
                mock(AgentRunAuthority.class),
                RunModelPortFixtures.frozenModels(new JsonMapper()));
        var sandbox = new AgentSandboxes.LiveSandbox(
                UUID.randomUUID(), 7, ReviewRunKind.subject(job.getReviewId()), AgentSandboxKind.REVIEW);
        var run = new SandboxRun(sandbox, fence, AgentRunKind.REVIEW, 0);
        Assertions.assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            assertThatThrownBy(() -> runtime.context(run)).isInstanceOf(StaleRunException.class);
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldCorrelateRunCompletionAndRestoreItsCallersContext(boolean fail) {
        var jobs = mock(ReviewJobRepository.class);
        var reviewRuns = mock(ReviewRunKind.class);
        var fence = new AgentRunFence(UUID.randomUUID(), 7, 1);
        var job = RuntimeJobTestData.attempt(new ReviewJob(), 0);
        job.setId(UUID.randomUUID());
        job.setWorkspaceId(7);
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        job.setRunId(fence.runId());
        job.setReviewId(UUID.randomUUID());
        when(jobs.findByRunIdAndWorkspaceId(fence.runId(), 7)).thenReturn(Optional.of(job));
        when(reviewRuns.requeue(any(), any(), any(), any(), any())).thenAnswer(call -> {
            assertThat(MDC.getCopyOfContextMap())
                    .containsEntry("workspace.id", "7")
                    .containsEntry("job.id", job.getId().toString())
                    .containsEntry("job.attempt", "0")
                    .containsEntry("review.id", job.getReviewId().toString())
                    .containsEntry("run.id", fence.runId().toString())
                    .containsEntry("run.epoch", "1")
                    .containsEntry("subject.key", ReviewRunKind.subject(job.getReviewId()));
            if (fail) throw new IllegalStateException("Run completion failed");
            return true;
        });
        var runtime = new ReviewSandboxRuns(
                mock(ReviewJobClaimService.class),
                mock(ReviewAttemptCustody.class),
                jobs,
                new SandboxGatewaySessions(),
                JsonMapper.builder().build(),
                mock(ReviewAttemptResults.class),
                reviewRuns,
                mock(AgentRuns.class),
                mock(AttemptCopyReceipts.class),
                mock(ReviewAttemptMeasurements.class),
                mock(AgentRunAuthority.class),
                RunModelPortFixtures.frozenModels(new JsonMapper()));
        var sandbox = new AgentSandboxes.LiveSandbox(
                UUID.randomUUID(), 7, ReviewRunKind.subject(job.getReviewId()), AgentSandboxKind.REVIEW);
        var run = new SandboxRun(sandbox, fence, AgentRunKind.REVIEW, 0);
        var previous = MDC.getCopyOfContextMap();
        var parent = Map.of("run.id", "parent-run", "review.id", "parent-review", "job.attempt", "parent-attempt");
        MDC.setContextMap(parent);
        try {
            if (fail) {
                assertThatThrownBy(() -> runtime.end(run, SandboxRunKind.Outcome.HANDED_ON))
                        .isInstanceOf(IllegalStateException.class);
            } else {
                assertThat(runtime.end(run, SandboxRunKind.Outcome.HANDED_ON)).isTrue();
            }
            assertThat(MDC.getCopyOfContextMap()).isEqualTo(parent);
        } finally {
            if (previous == null) MDC.clear();
            else MDC.setContextMap(previous);
        }
    }

    @Test
    void shouldRecordAMaskedWorkflowFailureUnderTheParentLockAndSpendAnAttempt() {
        var jobs = mock(ReviewJobRepository.class);
        var receipts = mock(AttemptCopyReceipts.class);
        var reviewRuns = mock(ReviewRunKind.class);
        var runs = mock(AgentRuns.class);
        var fence = new AgentRunFence(UUID.randomUUID(), 7, 1);
        UUID jobId = UUID.randomUUID();
        var job = RuntimeJobTestData.attempt(new ReviewJob(), 0);
        job.setId(jobId);
        job.setWorkspaceId(7);
        job.setRunId(fence.runId());
        job.setReviewId(UUID.randomUUID());
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        when(jobs.findByRunIdAndWorkspaceId(fence.runId(), 7)).thenReturn(Optional.of(job));
        when(runs.requireFacts(fence.run())).thenReturn(RuntimeJobTestData.facts(job, 0));
        when(reviewRuns.requeue(eq(jobId), eq(fence), eq(AgentRuns.Charge.SPEND), any(), isNull()))
                .thenReturn(true);
        when(jobs.recordDiagnosis(
                        eq(jobId), eq(7L), eq(0), eq(fence.runId()), eq(RunnerEnd.PROGRAM_FAILURE_KEY), anyString()))
                .thenReturn(1);
        var runtime = new ReviewSandboxRuns(
                mock(ReviewJobClaimService.class),
                new ReviewAttemptCustody(runs),
                jobs,
                new SandboxGatewaySessions(),
                JsonMapper.builder().build(),
                mock(ReviewAttemptResults.class),
                reviewRuns,
                runs,
                receipts,
                mock(ReviewAttemptMeasurements.class),
                mock(AgentRunAuthority.class),
                RunModelPortFixtures.frozenModels(new JsonMapper()));
        var run = new SandboxRun(
                new AgentSandboxes.LiveSandbox(
                        UUID.randomUUID(), 7, "review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW),
                fence,
                AgentRunKind.REVIEW,
                0);

        var credential = "ghp_7" + "Z".repeat(35);
        assertThat(runtime.end(run, SandboxRunKind.Outcome.HANDED_ON, "WORKFLOW_FAILED", "Call denied: " + credential))
                .isTrue();

        // Every writer of a review and its job takes the copy fence, the parent, then the job; another order deadlocks.
        var order = inOrder(receipts, jobs, reviewRuns);
        order.verify(receipts).holdCopyAdmission();
        order.verify(jobs).lockParentOfJob(jobId);
        order.verify(jobs)
                .recordDiagnosis(
                        eq(jobId),
                        anyLong(),
                        anyInt(),
                        eq(fence.runId()),
                        eq(RunnerEnd.PROGRAM_FAILURE_KEY),
                        argThat(diagnosis -> diagnosis.contains("WORKFLOW_FAILED")
                                && diagnosis.contains("Call denied")
                                && !diagnosis.contains(credential)));
        order.verify(reviewRuns).requeue(eq(jobId), eq(fence), eq(AgentRuns.Charge.SPEND), any(), isNull());
    }

    /** The result is refused and the job stays as it ended, but what this server holds for the attempt goes. */
    @Test
    void shouldReleaseTheInputsOfACancelledAttemptWhoseResultArrivesLate() {
        var jobs = mock(ReviewJobRepository.class);
        var runs = mock(AgentRuns.class);
        var results = mock(ReviewAttemptResults.class);
        var reviewRuns = mock(ReviewRunKind.class);
        var custody = new ReviewAttemptCustody(runs);
        var fence = new AgentRunFence(UUID.randomUUID(), 7, 1);
        var job = RuntimeJobTestData.attempt(new ReviewJob(), 0);
        job.setId(UUID.randomUUID());
        job.setWorkspaceId(7);
        job.setRunId(fence.runId());
        job.setReviewId(UUID.randomUUID());
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.CANCELLED);
        when(jobs.findByRunIdAndWorkspaceId(fence.runId(), 7)).thenReturn(Optional.of(job));
        var closed = new AtomicInteger();
        custody.hold(
                new ResultAdmissionService.AdmissionIdentity(job.getId(), 7, 0, fence.runId()),
                () -> new PreparedJobInputs(Map.of(), List.of(), List.of(closed::incrementAndGet), null, null));
        var runtime = new ReviewSandboxRuns(
                mock(ReviewJobClaimService.class),
                custody,
                jobs,
                new SandboxGatewaySessions(),
                new JsonMapper(),
                results,
                reviewRuns,
                runs,
                mock(AttemptCopyReceipts.class),
                mock(ReviewAttemptMeasurements.class),
                mock(AgentRunAuthority.class),
                RunModelPortFixtures.frozenModels(new JsonMapper()));
        var run = new SandboxRun(
                new AgentSandboxes.LiveSandbox(
                        UUID.randomUUID(), 7, ReviewRunKind.subject(job.getReviewId()), AgentSandboxKind.REVIEW),
                fence,
                AgentRunKind.REVIEW,
                0);

        assertThatThrownBy(() ->
                        runtime.measured(run, new SandboxResult(0, Map.of(), "", false, Duration.ZERO), Instant.now()))
                .isInstanceOf(StaleRunException.class);
        verifyNoInteractions(results);
        assertThat(closed).hasValue(0);

        runtime.end(run, SandboxRunKind.Outcome.COMPLETED);
        assertThat(closed).hasValue(1);
    }
}
