package de.tum.cit.aet.hephaestus.mentor.agent.composer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunKind;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.metrics.ReviewStageTelemetry;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunLease;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.core.lock.ClusterLock;
import de.tum.cit.aet.hephaestus.mentor.agent.gateway.CompositionController;
import de.tum.cit.aet.hephaestus.mentor.agent.job.ReviewCompositionClaim;
import de.tum.cit.aet.hephaestus.mentor.agent.job.ReviewCompositionContinuation;
import de.tum.cit.aet.hephaestus.reviews.agent.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.reviews.agent.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.agent.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.agent.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.agent.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ProviderOutages;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobClaimService;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobTerminal;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewRunKind;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** A composition reads its persisted claim decision on every replica and holds only a local input cache. */
@Tag("unit")
class ReviewComposeSandboxKindTest {
    private final ReviewJobClaimService claims = mock(ReviewJobClaimService.class);
    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final ResultAdmissionService admission = mock(ResultAdmissionService.class);
    private final AgentRuns runs = mock(AgentRuns.class);
    private final ReviewAttemptCustody custody = new ReviewAttemptCustody(runs);
    private final ReviewCompositionContinuation continuation = mock(ReviewCompositionContinuation.class);
    private final CompositionClosing closing = mock(CompositionClosing.class);
    private final ReviewJobTerminal terminal = mock(ReviewJobTerminal.class);
    private final ProviderOutages outages = mock(ProviderOutages.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final ClusterLock locks = mock(ClusterLock.class);
    private final ReviewCompositionClaim gateway =
            new ReviewCompositionClaim(jobs, new TransactionTemplate(transactionManager), mapper, locks);
    private final ReviewComposeSandboxKind kind = replica(custody);

    private ReviewComposeSandboxKind replica(ReviewAttemptCustody localCustody) {
        return new ReviewComposeSandboxKind(
                claims,
                admission,
                localCustody,
                continuation,
                closing,
                terminal,
                outages,
                runs,
                gateway,
                meters,
                Tracer.NOOP);
    }

    private final AgentRunFence fence = new AgentRunFence(UUID.randomUUID(), 7L, 2);
    private final SandboxRun run = new SandboxRun(
            new AgentSandboxes.LiveSandbox(UUID.randomUUID(), 7L, "review:1", AgentSandboxKind.REVIEW),
            fence,
            AgentRunKind.REVIEW_COMPOSE,
            1);
    private final AgentRunLease lease = new AgentRunLease(
            fence.runId(),
            fence.workspaceId(),
            run.kind(),
            run.sandbox().subjectKey(),
            run.attempt(),
            fence.epoch(),
            Instant.EPOCH,
            Instant.EPOCH.plusSeconds(60),
            null);
    private final ResultAdmissionService.Composing composing = new ResultAdmissionService.Composing(
            RuntimeReviewTestData.job(),
            new ResultAdmissionService.AdmissionIdentity(UUID.randomUUID(), 7L, 1, fence.runId()),
            null);
    private final AtomicInteger closed = new AtomicInteger();

    @BeforeEach
    void storeGatewayDescriptors() {
        composing.job().setId(composing.identity().jobId());
        composing.job().setWorkspaceId(fence.workspaceId());
        composing.job().setRunId(fence.runId());
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(locks.call(anyString(), any(), any()))
                .thenAnswer(call ->
                        Optional.of(call.<Supplier<Object>>getArgument(2).get()));
        when(jobs.saveCompositionClaim(any(), anyLong(), any(), anyInt(), anyInt(), anyString()))
                .thenAnswer(call -> {
                    var capture = mapper.createObjectNode();
                    capture.set("compositionClaim", mapper.readTree(call.<String>getArgument(5)));
                    composing.job().setCapture(capture);
                    return 1;
                });
        // The claim as the database reads it back: only the stored decision, never the whole capture.
        when(jobs.findCompositionClaimByRun(fence.runId(), fence.workspaceId())).thenAnswer(call -> {
            var capture = composing.job().getCapture();
            if (capture == null || !capture.has("compositionClaim")) return Optional.empty();
            String claim = capture.get("compositionClaim").toString();
            return Optional.of(
                    new ReviewJobRepository.CompositionClaim(composing.job().getId(), claim));
        });
    }

    @Test
    void shouldRouteModelCallsWithTheRunsLeaseEpoch() {
        claim(null);

        assertThat(kind.attempt(run)).hasValueSatisfying(attempt -> {
            assertThat(attempt.runId()).isEqualTo(fence.runId());
            assertThat(attempt.epoch()).isEqualTo(fence.epoch());
        });
    }

    @Test
    void shouldWithholdAndMakeNoModelCallWhenTheClaimOnlyWithholds() {
        claim(CompositionStop.BUDGET);
        when(continuation.stageWithoutInputs(composing.job())).thenReturn(restored());

        kind.context(run);
        kind.prepare(run);

        var other = replica(new ReviewAttemptCustody(runs));
        other.prepare(run);

        verify(closing).withholdOpen(composing.job(), composing.identity(), CompositionStop.BUDGET);
        verify(continuation, never()).restore(any());
        assertThat(kind.attempt(run)).isEmpty();
    }

    @Test
    void shouldRetryBusyCompositionWithoutWithholdingOrChangingTheRun() {
        claim(CompositionStop.BUDGET);
        when(continuation.stageWithoutInputs(composing.job())).thenReturn(restored());
        doReturn(Optional.empty()).when(locks).call(anyString(), any(), any());

        assertThatThrownBy(() -> kind.prepare(run)).isInstanceOfSatisfying(ErrorResponseException.class, failure -> {
            assertThat(failure.getStatusCode().value()).isEqualTo(503);
            assertThat(failure.getHeaders().getFirst("Retry-After")).isEqualTo("1");
        });

        verify(closing, never()).withholdOpen(any(), any(), any());
        verifyNoInteractions(outages);
    }

    @Test
    void shouldNotTakeTheWithholdingLockAgainOnceTheClaimIsWithheld() {
        claim(CompositionStop.BUDGET);
        when(continuation.stageWithoutInputs(composing.job())).thenReturn(restored());
        var other = replica(new ReviewAttemptCustody(runs));
        kind.prepare(run);
        clearInvocations(locks, closing);

        other.prepare(run);

        verify(locks, never()).call(anyString(), any(), any());
        verify(closing, never()).withholdOpen(any(), any(), any());
    }

    @Test
    void shouldNotTakeTheWithholdingLockAgainWhenTheInputsLossWasAlreadyWithheld() {
        claim(null);
        when(continuation.restore(composing.job()))
                .thenThrow(new ReviewCompositionContinuation.InputsUnavailableException("gone", false));
        when(continuation.stageWithoutInputs(composing.job())).thenReturn(restored());
        var other = replica(new ReviewAttemptCustody(runs));
        kind.prepare(run);
        verify(closing).withholdOpen(composing.job(), composing.identity(), CompositionStop.INPUTS_GONE);
        clearInvocations(locks, closing);

        other.prepare(run);

        verify(locks, never()).call(anyString(), any(), any());
        verify(closing, never()).withholdOpen(any(), any(), any());
    }

    @Test
    void shouldRouteNoModelCallWhenTheRunHasNoRecordedDecision() {
        when(jobs.findByRunIdAndWorkspaceId(eq(fence.runId()), eq(fence.workspaceId())))
                .thenReturn(Optional.of(composing.job()));

        assertThat(kind.attempt(run)).isEmpty();
    }

    @Test
    void shouldHoldTheRestoredInputsAcrossTheRunsRequests() {
        claim(null);
        when(continuation.restore(composing.job())).thenReturn(restored());

        kind.prepare(run);
        kind.prepare(run);

        verify(continuation, times(1)).restore(composing.job());
        verify(closing, never()).withholdOpen(any(), any(), any());
    }

    @Test
    void shouldServeTheRoutesTheInputsThatItsRestoreVerified() {
        claim(null);
        var verified = new ReviewAttemptCustody.Retained("sealed", Map.of("context/work.md", new byte[] {1}));
        when(continuation.restore(composing.job()))
                .thenReturn(new ReviewCompositionContinuation.Restored(
                        new PreparedJobInputs(Map.of(), List.of(), List.of(closed::incrementAndGet), null, null),
                        verified));

        kind.prepare(run);

        assertThat(custody.retained(composing.identity(), "sealed", () -> {
                    throw new AssertionError("the restore already read the inputs");
                }))
                .isSameAs(verified.files());
    }

    @Test
    void shouldWithholdWithTheLossWhenTheInputsWereErased() {
        claim(null);
        when(continuation.restore(composing.job()))
                .thenThrow(new ReviewCompositionContinuation.InputsUnavailableException("erased", true));
        when(continuation.stageWithoutInputs(composing.job())).thenReturn(restored());

        kind.prepare(run);

        verify(closing).withholdOpen(composing.job(), composing.identity(), CompositionStop.INPUTS_ERASED);
    }

    @Test
    void shouldRestoreTheClaimDecisionOnAnotherReplicaWithoutRequeueingItsRun() {
        claim(CompositionStop.BUDGET);
        when(continuation.stageWithoutInputs(composing.job())).thenReturn(restored());
        var other = replica(new ReviewAttemptCustody(runs));

        other.prepare(run);

        assertThat(other.attempt(run)).isEmpty();
        verify(closing).withholdOpen(composing.job(), composing.identity(), CompositionStop.BUDGET);
        verifyNoInteractions(outages);
    }

    @Test
    void shouldRefuseAnUnrecordedLegacyDecisionWithoutInventingALeaseLossOrRequeueing() {
        when(admission.composing(fence)).thenReturn(composing);

        assertThatThrownBy(() -> kind.prepare(run))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode().value()).isEqualTo(503));

        verifyNoInteractions(outages);
        verify(continuation, never()).restore(any());
        verify(closing, never()).withholdOpen(any(), any(), any());
    }

    @Test
    void shouldCompleteTheJobAndReleaseItsInputsWhenTheRunCompletes() {
        claim(null);
        when(continuation.restore(composing.job())).thenReturn(restored());
        when(terminal.completeComposed(composing.identity().jobId(), fence)).thenReturn(true);
        kind.prepare(run);

        var logger = (Logger) LoggerFactory.getLogger(ReviewStageTelemetry.class);
        var appender = new ListAppender<ILoggingEvent>() {
            @Override
            protected void append(ILoggingEvent event) {
                event.prepareForDeferredProcessing();
                super.append(event);
            }
        };
        appender.start();
        logger.addAppender(appender);
        var previous = MDC.getCopyOfContextMap();
        var gateway = Map.of(
                "workspace.id",
                "7",
                "review.id",
                composing.job().getReviewId().toString(),
                "run.id",
                fence.runId().toString(),
                "run.epoch",
                Integer.toString(fence.epoch()),
                "job.attempt",
                Integer.toString(ReviewRunKind.attempt(fence.epoch())),
                "subject.key",
                "review:1");
        MDC.setContextMap(gateway);
        try {
            assertThat(kind.end(run, SandboxRunKind.Outcome.COMPLETED)).isTrue();
            assertThat(MDC.getCopyOfContextMap()).isEqualTo(gateway);
        } finally {
            logger.detachAppender(appender);
            if (previous == null) MDC.clear();
            else MDC.setContextMap(previous);
        }
        assertThat(appender.list)
                .filteredOn(event -> fence.runId()
                        .toString()
                        .equals(event.getMDCPropertyMap().get("run.id")))
                .singleElement()
                .satisfies(event -> assertThat(event.getMDCPropertyMap())
                        .containsAllEntriesOf(gateway)
                        .containsEntry("job.id", composing.identity().jobId().toString()));

        assertThat(closed).hasValue(1);
        assertThat(meters.get(AgentMetrics.AGENT_JOB_STAGE_DURATION)
                        .tag("stage", "composition")
                        .tag("outcome", "ok")
                        .timer()
                        .count())
                .isOne();
    }

    @Test
    void shouldLetTheProviderOutageCheckChargeTheRunWhenItIsHandedOn() {
        claim(null);
        when(outages.handOnComposition(composing.job(), fence, true)).thenReturn(true);

        assertThat(kind.end(run, SandboxRunKind.Outcome.HANDED_ON, CompositionStop.PROVIDER.name()))
                .isTrue();

        verify(terminal, never()).completeComposed(any(), any());
    }

    @Test
    void shouldLeaseNothingWhenTheClaimEndedOrRequeuedTheRun() {
        when(claims.claimLeased(fence)).thenReturn(Optional.empty());

        assertThat(kind.claimed(run.sandbox(), lease)).isFalse();
    }

    @Test
    void shouldHonorAnUnrecordedCloseEvenIfTheDriverAsksToHandOn() {
        claim(null);
        composing.job().markCompositionUnrecorded();
        when(terminal.completeComposed(composing.job().getId(), fence)).thenReturn(true);

        assertThat(kind.end(run, SandboxRunKind.Outcome.HANDED_ON, CompositionStop.PROVIDER.name()))
                .isTrue();
        verify(outages, never()).handOnComposition(any(), any(), eq(true));
        verify(terminal).completeComposed(composing.job().getId(), fence);
    }

    @ParameterizedTest
    @EnumSource(
            value = CompositionStop.class,
            names = {"BUDGET", "INPUTS_GONE"})
    void shouldReturnAPreparationHandOnFromAnotherGatewayReplicaWithoutOpeningAModelSession(CompositionStop stop) {
        claim(stop == CompositionStop.BUDGET ? stop : null);
        if (stop == CompositionStop.INPUTS_GONE)
            when(continuation.restore(composing.job()))
                    .thenThrow(new ReviewCompositionContinuation.InputsUnavailableException("Inputs missing", false));
        when(continuation.stageWithoutInputs(composing.job())).thenAnswer(call -> restored());
        when(closing.withholdOpen(composing.job(), composing.identity(), stop)).thenReturn(CompositionStop.UNEXPECTED);

        kind.context(run);
        var other = replica(new ReviewAttemptCustody(runs));
        var sessions = mock(CompositionSessions.class);
        var controller = new CompositionController(other, sessions, closing, mock(ComposerTranscript.class));
        var next = controller.next(run, new CompositionController.NextRequest(List.of()));
        var close = controller.close(run, new CompositionController.CloseRequest(Map.of()));

        assertThat(next.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(close.handedOn()).isEqualTo(CompositionStop.UNEXPECTED);
        assertThat(other.attempt(run)).isEmpty();
        verifyNoInteractions(sessions);
        verify(closing).withholdOpen(composing.job(), composing.identity(), stop);
        verify(closing, never()).close(any(), any(), any());
    }

    private void claim(@Nullable CompositionStop withholdOnly) {
        var started = mock(ReviewJobClaimService.ClaimResult.class);
        when(started.withholdOnly()).thenReturn(withholdOnly);
        when(started.job()).thenReturn(composing.job());
        when(claims.claimLeased(fence)).thenReturn(Optional.of(started));
        when(admission.composing(fence)).thenReturn(composing);
        when(jobs.findByRunIdAndWorkspaceId(eq(fence.runId()), eq(fence.workspaceId())))
                .thenReturn(Optional.of(composing.job()));
        assertThat(kind.claimed(run.sandbox(), lease)).isTrue();
    }

    private ReviewCompositionContinuation.Restored restored() {
        return new ReviewCompositionContinuation.Restored(
                new PreparedJobInputs(Map.of(), List.of(), List.of(closed::incrementAndGet), null, null), null);
    }
}
