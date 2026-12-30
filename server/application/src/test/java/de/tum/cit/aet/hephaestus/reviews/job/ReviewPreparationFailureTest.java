package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.metrics.ReviewStageTelemetry;
import de.tum.cit.aet.hephaestus.agentruns.practice.PracticeSandboxSpec;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.model.FrozenRunModel;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.SandboxTestLimits;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.FrozenModel;
import de.tum.cit.aet.hephaestus.aimodels.config.RunModelPortFixtures;
import de.tum.cit.aet.hephaestus.reviews.answers.ReviewInputFiles;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.handler.DefaultReviewExecutionHandler;
import de.tum.cit.aet.hephaestus.reviews.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.practice.PracticePiAdapter;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusal;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Answers;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class ReviewPreparationFailureTest extends BaseUnitTest {

    @Test
    void shouldEndTheCaptureAsAnAuthorityChangeWhenTheResumeRecheckRefusesOnceTheFolderIsHeld() {
        var job = RuntimeReviewTestData.job();
        job.setRunId(UUID.randomUUID());
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        var fence = new AgentRunFence(job.getRunId(), job.getWorkspaceId(), job.getAttempt() + 1);
        var jobs = mock(ReviewJobRepository.class);
        when(jobs.findById(job.getId())).thenReturn(Optional.of(job));
        var files = mock(JobEvidenceFiles.class);
        when(files.preparation(job)).thenReturn(JobEvidenceFiles.Preparation.PUBLISHED);
        when(files.resume(eq(job), any())).thenAnswer(call -> {
            call.<Runnable>getArgument(1).run();
            throw new AssertionError("the resume went on after its recheck refused");
        });
        var refused = new AuthorityRefusedException(new AuthorityRefusal(
                AuthorityBoundary.CONTEXT_READ, AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED));
        var authority = mock(AgentRunAuthority.class);
        // The entry recheck passes; the narrowing commits while the resume waits for the folder.
        doNothing().doThrow(refused).when(authority).check(fence, AuthorityBoundary.CONTEXT_READ);
        var capture = mock(ReviewStageTelemetry.Running.class);
        var telemetry = mock(ReviewJobTelemetry.class);
        when(telemetry.stage(ReviewStageTelemetry.Stage.CAPTURE)).thenReturn(capture);
        var handler = mock(DefaultReviewExecutionHandler.class);
        var preparation = new ReviewAttemptPreparation(
                jobs,
                handler,
                mock(ResultAdmissionService.class),
                mock(PracticePiAdapter.class),
                mock(AttemptTokenIssuer.class),
                SandboxTestLimits.REVIEW,
                new AttemptProvenance(
                        jobs,
                        new TransactionTemplate(mock(PlatformTransactionManager.class)),
                        new JsonMapper(),
                        mock(ReviewInputFiles.class)),
                telemetry,
                files,
                authority,
                RunModelPortFixtures.frozenModels(new JsonMapper()),
                mock(ReviewInputFiles.class));

        assertThatThrownBy(() -> preparation.prepare(
                        job.getId(), job, fence, mock(FrozenRunModel.class), new AtomicReference<>(), ignored -> false))
                .isSameAs(refused);

        verify(capture).end(ReviewStageTelemetry.Outcome.AUTHORITY_CHANGED);
        verify(capture, never()).end(ReviewStageTelemetry.Outcome.FAILED);
        verify(handler, never()).prepareInputs(any());
    }

    @ParameterizedTest
    @EnumSource(
            value = PreparationFailure.Stage.class,
            names = {"CREDENTIAL", "SPEC", "PROVENANCE"})
    void shouldKeepLatePreparationFailureSeparateFromExecution(PreparationFailure.Stage failedStage, @TempDir Path root)
            throws Exception {
        var job = RuntimeReviewTestData.job();
        job.setRunId(UUID.randomUUID());
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        var fence = new AgentRunFence(job.getRunId(), job.getWorkspaceId(), job.getAttempt() + 1);
        var jobs = mock(ReviewJobRepository.class);
        when(jobs.findById(job.getId())).thenReturn(Optional.of(job));
        when(jobs.databaseClock()).thenReturn(Instant.parse("2026-11-13T12:00:00Z"));
        var files = mock(JobEvidenceFiles.class);
        when(files.preparation(job)).thenReturn(JobEvidenceFiles.Preparation.NEW);
        var handler = mock(DefaultReviewExecutionHandler.class);
        var ready = RuntimeJobTestData.readyReport("docs.document", Instant.parse("2026-11-13T12:00:00Z"));
        var json = new JsonMapper();
        var capture = EvidenceSnapshotFixtures.snapshot(json, "docs.document");
        EvidenceSnapshotFixtures.availableSource(capture, "docs.document.core", null);
        var index = Files.write(root.resolve("INDEX.json"), json.writeValueAsBytes(capture.path("manifest")));
        when(handler.prepareInputs(job))
                .thenReturn(new PreparedJobInputs(
                        Map.of(SandboxLayout.MANIFEST_PATH, index), List.of(), List.of(), null, ready));
        var issuer = mock(AttemptTokenIssuer.class);
        var adapter = mock(PracticePiAdapter.class);
        var failure = new IllegalStateException("The preparation stage failed");
        if (failedStage == PreparationFailure.Stage.CREDENTIAL) {
            when(issuer.issueForReview(any(), anyLong(), anyInt(), any(), any(), any()))
                    .thenThrow(failure);
        } else {
            when(issuer.issueForReview(any(), anyLong(), anyInt(), any(), any(), any()))
                    .thenReturn("attempt-token");
            if (failedStage == PreparationFailure.Stage.SPEC) {
                when(adapter.buildSandboxSpec(any())).thenThrow(failure);
            } else {
                when(adapter.buildSandboxSpec(any()))
                        .thenReturn(new PracticeSandboxSpec(
                                "agent:test",
                                List.of("node", "program.js"),
                                Map.of(),
                                Map.of(),
                                "attempt-token",
                                null));
                when(jobs.updateCapture(any(), anyLong(), any(), anyInt(), any()))
                        .thenThrow(failure);
            }
        }
        var manager = mock(PlatformTransactionManager.class);
        if (failedStage == PreparationFailure.Stage.PROVENANCE)
            when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        var mapper = new JsonMapper();
        var preparation = new ReviewAttemptPreparation(
                jobs,
                handler,
                mock(ResultAdmissionService.class),
                adapter,
                issuer,
                SandboxTestLimits.REVIEW,
                new AttemptProvenance(jobs, new TransactionTemplate(manager), mapper, mock(ReviewInputFiles.class)),
                mock(ReviewJobTelemetry.class, Answers.RETURNS_DEEP_STUBS),
                files,
                mock(AgentRunAuthority.class),
                RunModelPortFixtures.frozenModels(mapper),
                mock(ReviewInputFiles.class));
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
        var stage = new AtomicReference<>(PreparationFailure.Stage.INPUTS);
        var model = RunModelPortFixtures.frozenModels(mapper).read(snapshot.toJson(mapper));
        assertThatThrownBy(() -> preparation.prepare(job.getId(), job, fence, model, stage, ignored -> false))
                .isSameAs(failure);
        assertThat(stage.get()).isEqualTo(failedStage);
        assertThat(job.getExecutionStartedAt()).isNull();
        verify(jobs, never()).markExecutionStarted(any(), any(), anyInt(), any());
    }
}
