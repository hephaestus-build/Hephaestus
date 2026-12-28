package de.tum.cit.aet.hephaestus.mentor.composer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunKind;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.mentor.basis.PrivateSources;
import de.tum.cit.aet.hephaestus.mentor.gateway.CompositionController;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.mentor.job.ReviewCompositionClaim;
import de.tum.cit.aet.hephaestus.mentor.job.ReviewCompositionContinuation;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.AdmissionResponseDTO;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.spi.PrivateFeedbackProgress;
import de.tum.cit.aet.hephaestus.platform.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.job.CompositionEndFixture;
import de.tum.cit.aet.hephaestus.reviews.job.RefusalOutcome;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobClaimService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * A private destination that its session opened can close before the session's next tool call, because each call reads
 * the admission again. The call then answers the model and records the honest reason; it never fails the request.
 */
@Tag("unit")
class CompositionClosedDestinationTest {

    @ParameterizedTest
    @CsvSource({
        "PRACTICE_PAGE, NO_DECISION, false",
        "PRACTICE_PAGE, NO_DECISION, true",
        "CONVERSATION, NO_DECISION, false",
        "CONVERSATION, NO_DECISION, true",
        "PRACTICE_PAGE, UNEXPECTED, false",
        "PRACTICE_PAGE, UNEXPECTED, true",
        "CONVERSATION, UNEXPECTED, false",
        "CONVERSATION, UNEXPECTED, true"
    })
    void shouldEndTheAnsweredAndUnansweredPrivateSessionsTheSameWay(
            FeedbackDestination destination, CompositionStop cause, boolean lastAttempt) throws Exception {
        var ids = List.of(UUID.randomUUID(), UUID.randomUUID());
        var unanswered = FeedbackPackageFixtures.privateServer(destination, ids, Set.of(), lastAttempt);
        var answered = FeedbackPackageFixtures.privateServer(destination, ids, Set.of(ids.getFirst()), lastAttempt);
        for (var server : List.of(unanswered, answered)) {
            var handOn = server.closing().close(server.job, identity(server), Map.of(destination, cause));
            if (cause.passing() && !lastAttempt) {
                assertThat(handOn).isEqualTo(cause);
                assertThat(server.accepted).isEmpty();
                assertEnded(server, handOn, ReviewJobStatus.QUEUED);
            } else {
                assertThat(handOn).isNull();
                assertWithheld(server, Set.of(destination), FeedbackStopReason.NOT_COMPOSED);
                assertThat(server.accepted)
                        .flatExtracting(batch -> batch.basisResultIds())
                        .containsExactlyInAnyOrderElementsOf(ids);
                assertEnded(server, null, ReviewJobStatus.COMPLETED);
            }
        }
    }

    @Test
    void shouldCloseAnAnsweredConversationWithoutStartingASession() throws Exception {
        var server = allPending("COMPLETE", Set.of(CopyCapability.CONVERSATION), true);

        var outcome = ComposerReplay.node(server, request -> new ModelAnswer(503, new byte[0], null), false);

        assertThat(outcome.calls().isEmpty()).isTrue();
        assertThat(outcome.handedOn()).isNull();
        assertWithheld(server, Set.of(FeedbackDestination.CONVERSATION), FeedbackStopReason.NOTHING_NEW);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRetryASkippedPrivateReadWithoutASessionStop(boolean recovered) throws Exception {
        var server = allPending("COMPLETE", Set.of(CopyCapability.CONVERSATION), true);
        var reads = server.compositionAdmissions;
        var scope = "a".repeat(64);
        var readable = reads.beforeAnswers(server.job);
        var failed = withoutPrivateRead(server, new IllegalStateException("The earlier feedback cannot be read"));
        when(reads.privateScopes(server.job)).thenReturn(List.of(scope));
        when(reads.privateProgress(server.job, scope)).thenReturn(PrivateFeedbackProgress.NONE);
        when(reads.privateAdmission(server.job, scope, false)).thenReturn(failed, recovered ? readable : failed);

        assertThat(server.sessions().next(server.job, identity(server), Set.of(FeedbackDestination.ON_WORK)))
                .isEmpty();
        assertThat(server.closing().close(server.job, identity(server), Map.of()))
                .isEqualTo(recovered ? CompositionStop.UNEXPECTED : CompositionStop.ROUTING_UNAVAILABLE);
        assertThat(server.accepted).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldCloseTheOtherPersonsDestinationsBeforeRethrowingAReadFailure(boolean withholdOpen) throws Exception {
        var server = allPending("COMPLETE", DestinationKind.PRIVATE_BOTH.capabilities, true);
        server.spent(server.capacity.reviewRetries());
        var reads = server.compositionAdmissions;
        var readable = reads.beforeAnswers(server.job);
        var failure = new IllegalStateException("The private read failed");
        when(reads.privateScopes(server.job)).thenReturn(List.of("first", "second"));
        when(reads.privateProgress(eq(server.job), anyString())).thenReturn(PrivateFeedbackProgress.NONE);
        when(reads.privateAdmission(server.job, "first", withholdOpen)).thenThrow(failure);
        when(reads.privateAdmission(eq(server.job), eq("second"), anyBoolean())).thenReturn(readable);

        var closing = server.closing();
        var identity = identity(server);
        var stops = Map.of(
                FeedbackDestination.PRACTICE_PAGE,
                CompositionStop.NO_AI,
                FeedbackDestination.CONVERSATION,
                CompositionStop.NO_AI);
        assertThatThrownBy(() -> {
                    if (withholdOpen) closing.withholdOpen(server.job, identity, CompositionStop.NO_AI);
                    else closing.close(server.job, identity, stops);
                })
                .isSameAs(failure);
        assertWithheld(server, stops.keySet(), FeedbackStopReason.NO_AI);
    }

    @Test
    void shouldRethrowTheFirstClosingFailureWithTheSecondSuppressed() throws Exception {
        var server = allPending();
        var reads = server.compositionAdmissions;
        var first = new IllegalStateException("First read failed");
        var second = new IllegalStateException("Second read failed");
        when(reads.privateScopes(server.job)).thenReturn(List.of("first", "second"));
        when(reads.privateProgress(server.job, "first")).thenThrow(first);
        when(reads.privateProgress(server.job, "second")).thenThrow(second);

        assertThatThrownBy(() -> server.closing().close(server.job, identity(server), Map.of()))
                .isSameAs(first)
                .hasSuppressedException(second);
    }

    @Test
    void shouldKeepADeferredPageOpenWhenAnotherReadFailsAfterTheReviewHistoryFills() throws Exception {
        var server = allPending("COMPLETE", DestinationKind.PRACTICE_PAGE.capabilities, true);
        var reads = server.compositionAdmissions;
        var readable = reads.beforeAnswers(server.job);
        var failure = new IllegalStateException("The private read failed");
        when(reads.privateScopes(server.job)).thenReturn(List.of("full", "deferred", "failed"));
        when(reads.privateProgress(eq(server.job), anyString())).thenReturn(PrivateFeedbackProgress.NONE);
        when(reads.privateAdmission(eq(server.job), anyString(), anyBoolean())).thenReturn(readable);
        when(reads.privateAdmission(server.job, "failed", false)).thenThrow(failure);
        var bound = new FeedbackStore.ChecksFull("Composition history exceeds the review checks limit.");
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Could not record the feedback.", bound))
                .when(reads)
                .publishPackage(
                        any(),
                        argThat(batch -> batch.composition().getFirst().withheldReason() == FeedbackStopReason.NO_AI));
        var stops =
                Map.of("full/PRACTICE_PAGE", CompositionStop.NO_AI, "deferred/PRACTICE_PAGE", CompositionStop.PROVIDER);

        assertThatThrownBy(() -> server.closing().close(server.job, identity(server), Map.of(), stops))
                .isSameAs(failure);
        verify(reads, atLeastOnce()).publishPackage(any(), any());
        verify(reads).privateAdmission(server.job, "deferred", true);
        verify(reads, never()).markCompositionUnrecorded(any());
        assertThat(server.accepted).isEmpty();
    }

    @Test
    void shouldStopClosingAsSoonAsTheAttemptLosesItsLease() throws Exception {
        var server = allPending();
        var reads = server.compositionAdmissions;
        var lost = new ResultAdmissionService.StaleAttemptException();
        when(reads.privateScopes(server.job)).thenReturn(List.of("first", "second"));
        when(reads.privateProgress(server.job, "first")).thenThrow(lost);

        assertThatThrownBy(() -> server.closing().close(server.job, identity(server), Map.of()))
                .isSameAs(lost);
        verify(reads, never()).privateProgress(server.job, "second");
    }

    @Test
    void shouldRecordARefusedCloseWhenTheCumulativeReviewChecksAreFull() throws Exception {
        var server = allPending();
        refuse(server, CloseRefusal.CHECKS_FULL);
        var meters = new SimpleMeterRegistry();
        assertThat(server.closing(meters).close(server.job, identity(server), Map.of()))
                .isNull();
        assertThat(meters.get(AgentMetrics.AGENT_JOB_COMPOSITION_STOPPED)
                        .tags("cause", "no_decision", "outcome", "unrecorded")
                        .counter()
                        .count())
                .isGreaterThan(0);
        verify(server.compositionAdmissions).markCompositionUnrecorded(identity(server));
    }

    @Test
    void shouldRefuseTheCloseAsStaleWhenTheJobMovedToANewRun() throws Exception {
        var server = allPending();
        when(server.runs.facts(server.job.run())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> server.closing().close(server.job, identity(server), Map.of()))
                .isInstanceOfSatisfying(
                        StaleRunException.class,
                        stale -> assertThat(stale.fence().run()).isEqualTo(server.job.run()));
        assertThat(server.accepted).isEmpty();
    }

    private enum CloseRefusal {
        RETRYABLE,
        CHECKS_FULL,
        LAST_ATTEMPT
    }

    @ParameterizedTest
    @EnumSource(CloseRefusal.class)
    void shouldCloseAllPendingWorkThroughTheGateway(CloseRefusal refusal) throws Exception {
        var server = allPending();
        refuse(server, refusal);
        markTerminal(server);
        var outcome = ComposerReplay.node(server, request -> new ModelAnswer(503, new byte[0], null), false);

        assertThat(outcome.calls().isEmpty()).isTrue();
        assertThat(outcome.packages().isEmpty()).isTrue();
        if (refusal == CloseRefusal.RETRYABLE) {
            assertThat(outcome.handedOn()).isEqualTo("UNEXPECTED");
            verify(server.compositionAdmissions, never()).markCompositionUnrecorded(any());
            assertEnded(server, CompositionStop.UNEXPECTED, ReviewJobStatus.QUEUED);
        } else {
            assertThat(outcome.handedOn()).isNull();
            verify(server.compositionAdmissions).markCompositionUnrecorded(identity(server));
            assertEnded(server, null, ReviewJobStatus.FAILED);
        }
    }

    @Test
    void shouldGiveTheRetryableRefusalPrecedenceOverEarlierUnavailableRouting() throws Exception {
        var server = allPending("UNAVAILABLE");
        refuse(server, CloseRefusal.RETRYABLE);
        pendingRepair(server);

        assertThat(server.closing().close(server.job, identity(server), Map.of()))
                .isEqualTo(CompositionStop.UNEXPECTED);
        var outcome = ComposerReplay.node(server, request -> new ModelAnswer(503, new byte[0], null), false);
        assertThat(outcome.calls().isEmpty()).isTrue();
        assertThat(outcome.handedOn()).isEqualTo("UNEXPECTED");
        assertThat(server.accepted).isEmpty();
        verify(server.repairs).stop(server.job.getWorkspaceId(), server.job.getReviewId(), "NO_DECISION");
        verify(server.compositionAdmissions, never()).markCompositionUnrecorded(any());
        assertEnded(server, CompositionStop.UNEXPECTED, ReviewJobStatus.QUEUED);
    }

    @Test
    void shouldStopThePublishedRepairAndReleaseItsBasisWhenAPrivateWriteFillsTheHistory() throws Exception {
        var server = allPending("UNAVAILABLE");
        // The last attempt writes the unavailable practice-page stop before visiting the published work repair.
        server.spent(server.capacity.reviewRetries());
        refuse(server, CloseRefusal.CHECKS_FULL);
        pendingRepair(server);
        markTerminal(server);

        assertThat(server.closing().close(server.job, identity(server), Map.of()))
                .isNull();
        verify(server.repairs).stop(server.job.getWorkspaceId(), server.job.getReviewId(), "NO_DECISION");
        assertThat(server.job.compositionUnrecorded()).isTrue();
        assertThat(server.accepted).isEmpty();
        assertEnded(server, CompositionStop.UNEXPECTED, ReviewJobStatus.FAILED);
    }

    private static void pendingRepair(ComposerReplay.Server server) {
        var pending = new AtomicBoolean(true);
        when(server.repairs.pending(anyLong(), any())).thenAnswer(call -> pending.get());
        doAnswer(call -> {
                    pending.set(false);
                    return null;
                })
                .when(server.repairs)
                .stop(anyLong(), any(), any());
    }

    private static void markTerminal(ComposerReplay.Server server) {
        doAnswer(call -> {
                    server.job.markCompositionUnrecorded();
                    return null;
                })
                .when(server.compositionAdmissions)
                .markCompositionUnrecorded(identity(server));
    }

    @ParameterizedTest
    @EnumSource(DestinationKind.class)
    void shouldPreserveThePreparedSiblingsAndReleaseTheBasisAtProviderExpiry(DestinationKind kind) throws Exception {
        var server = allPending("COMPLETE", kind.capabilities, kind.published);
        var ids = server.compositionAdmissions.beforeAnswers(server.job).response().admitted().stream()
                .filter(row -> row.outcome() == ResultOutcome.NOT_MET)
                .map(row -> row.resultId())
                .toList();
        if (kind.published) {
            server.compositionAdmissions.publishPackage(
                    identity(server), FeedbackPackageFixtures.raised(ids.getFirst()));
            pendingRepair(server);
        }
        for (var destination : kind.privateRoutes)
            if (destination == FeedbackDestination.CONVERSATION)
                server.compositionAdmissions.publishPackage(
                        identity(server), FeedbackPackageFixtures.quiet(destination, ids.getFirst()));
        var prepared = List.copyOf(server.accepted);
        var stops = new EnumMap<FeedbackDestination, CompositionStop>(FeedbackDestination.class);
        kind.openDestinations().forEach(destination -> stops.put(destination, CompositionStop.PROVIDER));
        var cause = server.closing().close(server.job, identity(server), stops);
        assertThat(cause).isEqualTo(stops.isEmpty() ? null : CompositionStop.PROVIDER);
        assertThat(server.accepted).containsExactlyElementsOf(prepared);

        assertEnded(server, cause, cause == null ? ReviewJobStatus.COMPLETED : ReviewJobStatus.FAILED);

        assertThat(server.accepted).containsExactlyElementsOf(prepared);
        if (cause != null) {
            assertThat(server.job.getOutcome()).isEqualTo(RefusalOutcome.PROVIDER_UNAVAILABLE);
            verify(server.repairs).stop(server.job.getWorkspaceId(), server.job.getReviewId(), "PROVIDER");
        }
    }

    private static void assertEnded(
            ComposerReplay.Server server, @Nullable CompositionStop handOn, ReviewJobStatus status) {
        ReviewJobFixtures.withStatus(server.job, ReviewJobStatus.RUNNING);
        var ending = new CompositionEndFixture(server.job, server.capacity, server.properties, server.repairs);
        if (status != ReviewJobStatus.COMPLETED) ending.retainTrace();
        if (handOn == CompositionStop.PROVIDER && status == ReviewJobStatus.FAILED) ending.expireProviderWindow();
        var run = runFor(server, ending);
        var kind = sandboxKind(server, ending, mock(ReviewCompositionClaim.class));
        end(kind, run, handOn);
        if (status == ReviewJobStatus.QUEUED) ending.assertRequeued();
        else ending.assertReleased(status);
    }

    private static SandboxRun runFor(ComposerReplay.Server server, CompositionEndFixture ending) {
        var fence = ending.fence();
        when(server.admission.composing(fence))
                .thenReturn(new ResultAdmissionService.Composing(server.job, identity(server), null));
        return new SandboxRun(
                new AgentSandboxes.LiveSandbox(
                        UUID.randomUUID(), fence.workspaceId(), "review:1", AgentSandboxKind.REVIEW),
                fence,
                AgentRunKind.REVIEW_COMPOSE,
                server.job.getAttempt());
    }

    private static ReviewComposeSandboxKind sandboxKind(
            ComposerReplay.Server server, CompositionEndFixture ending, ReviewCompositionClaim gateway) {
        return new ReviewComposeSandboxKind(
                mock(ReviewJobClaimService.class),
                server.admission,
                server.custody,
                server.continuation,
                server.closing(),
                ending.terminal,
                ending.outages,
                mock(AgentRuns.class),
                gateway,
                new SimpleMeterRegistry(),
                Tracer.NOOP);
    }

    private static void end(ReviewComposeSandboxKind kind, SandboxRun run, @Nullable CompositionStop handOn) {
        if (handOn == null) {
            assertThat(kind.end(run, SandboxRunKind.Outcome.COMPLETED)).isTrue();
        } else {
            assertThat(kind.end(run, SandboxRunKind.Outcome.HANDED_ON, handOn.name()))
                    .isTrue();
        }
    }

    private static Stream<Arguments> preparationRefusals() {
        return Stream.of(DestinationKind.values())
                .flatMap(kind -> Stream.concat(Stream.of((CloseRefusal) null), Stream.of(CloseRefusal.values()))
                        .flatMap(refusal -> Stream.of(CompositionStop.BUDGET, CompositionStop.INPUTS_GONE)
                                .map(stop -> Arguments.of(kind, refusal, stop))));
    }

    @ParameterizedTest(name = "{0}, {1}, {2}")
    @MethodSource("preparationRefusals")
    void shouldCarryThePreparationCloseThroughTheGatewayAndEnd(
            DestinationKind destinations, @Nullable CloseRefusal refusal, CompositionStop stop) throws Exception {
        var server = allPending("COMPLETE", destinations.capabilities, destinations.published);
        ReviewJobFixtures.withStatus(server.job, ReviewJobStatus.RUNNING);
        if (destinations.published) pendingRepair(server);
        if (refusal != null) refuse(server, refusal);
        markTerminal(server);
        var ending = new CompositionEndFixture(server.job, server.capacity, server.properties, server.repairs);
        var run = runFor(server, ending);
        var jobs = mock(ReviewJobRepository.class);
        var mapper = new JsonMapper();
        when(jobs.findByRunIdAndWorkspaceId(run.fence().runId(), run.fence().workspaceId()))
                .thenReturn(Optional.of(server.job));
        when(jobs.saveCompositionClaim(any(), anyLong(), any(), anyInt(), anyString()))
                .thenAnswer(call -> {
                    server.job.setCapture(mapper.createObjectNode()
                            .set("compositionClaim", mapper.readTree(call.<String>getArgument(4))));
                    return 1;
                });
        var tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenAnswer(call -> mock(TransactionStatus.class));
        var locks = mock(ClusterLock.class);
        when(locks.call(anyString(), any(), any()))
                .thenAnswer(call ->
                        Optional.of(call.<Supplier<Object>>getArgument(2).get()));
        var gateway =
                new ReviewCompositionClaim(jobs, mock(AgentRuns.class), new TransactionTemplate(tx), mapper, locks);
        boolean lost = stop == CompositionStop.INPUTS_GONE;
        gateway.save(
                run, server.job, new ReviewCompositionClaim.Decision(Instant.now(), lost ? null : stop, false, null));
        if (lost) {
            var failure = new ReviewCompositionContinuation.InputsUnavailableException("Inputs missing", false);
            when(server.continuation.restore(server.job)).thenThrow(failure);
            when(server.continuation.requireRetained(server.job)).thenThrow(failure);
        }
        when(server.continuation.stageWithoutInputs(server.job))
                .thenReturn(new ReviewCompositionContinuation.Restored(
                        new PreparedJobInputs(Map.of(), List.of(), List.of(), null, null), null));
        sandboxKind(server, ending, gateway).context(run);
        var kind = sandboxKind(server, ending, gateway);
        var controller =
                new CompositionController(kind, server.sessions(), server.closing(), mock(ComposerTranscript.class));
        assertThat(controller
                        .next(run, new CompositionController.NextRequest(List.of()))
                        .getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        var handOn = controller
                .close(run, new CompositionController.CloseRequest(Map.of()))
                .handedOn();

        if (refusal == null) assertWithheld(server, destinations.openDestinations(), CompositionClosing.reasonOf(stop));
        else assertThat(server.accepted).isEmpty();
        verify(server.repairs).stop(server.job.getWorkspaceId(), server.job.getReviewId(), stop.name());
        boolean hasWrites = !destinations.openDestinations().isEmpty();
        boolean retry = hasWrites && refusal == CloseRefusal.RETRYABLE;
        boolean unrecorded = hasWrites && refusal != null && !retry;
        assertThat(handOn).isEqualTo(retry ? CompositionStop.UNEXPECTED : null);
        assertThat(server.job.compositionUnrecorded()).isEqualTo(unrecorded);
        if (unrecorded) ending.retainTrace();
        end(kind, run, handOn);
        if (retry) ending.assertRequeued();
        else ending.assertReleased(unrecorded ? ReviewJobStatus.FAILED : ReviewJobStatus.COMPLETED);
    }

    @Test
    void shouldSettleEarlierPassingStopsIfALaterWriteClosesTheAttempt() throws Exception {
        var server = allPending("UNAVAILABLE");
        pendingRepair(server);
        markTerminal(server);
        var destination = FeedbackDestination.CONVERSATION;
        var bound = new FeedbackStore.ChecksFull("Composition history exceeds the review checks limit.");
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Could not record the feedback.", bound))
                .when(server.compositionAdmissions)
                .publishPackage(
                        any(), argThat(batch -> batch.composition().getFirst().destination() == destination));

        assertThat(server.closing().close(server.job, identity(server), Map.of()))
                .isNull();
        assertThat(server.accepted)
                .isNotEmpty()
                .allSatisfy(batch -> assertThat(batch.composition()).allSatisfy(piece -> {
                    assertThat(piece.destination()).isEqualTo(FeedbackDestination.PRACTICE_PAGE);
                    assertThat(piece.withheldReason()).isEqualTo(FeedbackStopReason.NOT_COMPOSED);
                }));
        verify(server.compositionAdmissions).markCompositionUnrecorded(identity(server));
        verify(server.repairs).stop(server.job.getWorkspaceId(), server.job.getReviewId(), "NO_DECISION");
        assertEnded(server, null, ReviewJobStatus.FAILED);
    }

    @ParameterizedTest
    @EnumSource(
            value = CompositionStop.class,
            names = {"INPUTS_GONE", "INPUTS_ERASED"})
    void shouldStopAPublishedRepairWhenCloseConfirmsTheInputsAreUnavailable(CompositionStop stop) throws Exception {
        var server = new ComposerReplay.Server(ComposerReplay.basis(ComposerReplay.load("resumed-private")));
        pendingRepair(server);
        when(server.continuation.requireRetained(server.job))
                .thenThrow(new ReviewCompositionContinuation.InputsUnavailableException(
                        "Inputs unavailable", stop == CompositionStop.INPUTS_ERASED));

        assertThat(server.closing().close(server.job, identity(server), Map.of(FeedbackDestination.ON_WORK, stop)))
                .isNull();
        assertThat(server.accepted)
                .noneSatisfy(batch -> assertThat(batch.publicComposition()).isTrue());
        verify(server.repairs).stop(server.job.getWorkspaceId(), server.job.getReviewId(), stop.name());
        assertEnded(server, null, ReviewJobStatus.COMPLETED);
    }

    private static ComposerReplay.Server allPending() throws Exception {
        return allPending(
                "REFUSED", Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE, CopyCapability.CONVERSATION));
    }

    private static ComposerReplay.Server allPending(String pageRouting) throws Exception {
        return allPending(
                pageRouting,
                Set.of(
                        CopyCapability.SUMMARY,
                        CopyCapability.LINE_NOTE,
                        CopyCapability.PRACTICE_PAGE,
                        CopyCapability.CONVERSATION));
    }

    private static ComposerReplay.Server allPending(String pageRouting, Set<CopyCapability> capabilities)
            throws Exception {
        return allPending(pageRouting, capabilities, true);
    }

    private static ComposerReplay.Server allPending(
            String pageRouting, Set<CopyCapability> capabilities, boolean published) throws Exception {
        var replay = ComposerReplay.load("resumed-private");
        replay.put("reviewedEarlier", published);
        replay.putObject("earlierDecisions");
        var forms = replay.putArray("copyCapabilities");
        capabilities.forEach(capability -> forms.add(capability.name()));
        var basis = ComposerReplay.basis(replay);
        var input = (ObjectNode) basis.admission();
        input.withObject("/practicePageSupport")
                .put("state", capabilities.contains(CopyCapability.PRACTICE_PAGE) ? pageRouting : "REFUSED");
        if (!capabilities.contains(CopyCapability.CONVERSATION)) {
            var conversation = input.withObject("/conversationEligibility");
            conversation.put("state", "REFUSED");
            conversation.withArray("results").removeAll();
        }
        var server = new ComposerReplay.Server(basis);
        var read = server.compositionAdmissions.compositionAdmission(server.job);
        var eligible = read.response().admitted().stream()
                .filter(row -> row.outcome() == ResultOutcome.NOT_MET)
                .toList();
        var ids = eligible.stream().map(row -> row.resultId()).toList();
        var pending = new EnumMap<FeedbackDestination, List<UUID>>(FeedbackDestination.class);
        if (capabilities.contains(CopyCapability.PRACTICE_PAGE) && !"UNAVAILABLE".equals(pageRouting))
            pending.put(FeedbackDestination.PRACTICE_PAGE, ids);
        if (capabilities.contains(CopyCapability.CONVERSATION)) pending.put(FeedbackDestination.CONVERSATION, ids);
        when(server.compositionAdmissions.compositionAdmission(server.job))
                .thenReturn(new CompositionAdmissions.CompositionAdmission(
                        read.response(),
                        eligible.stream()
                                .flatMap(row -> row.problems().stream())
                                .map(problem -> problem.id())
                                .collect(Collectors.toSet()),
                        pending,
                        null));
        return server;
    }

    private enum DestinationKind {
        PUBLISHED(true, true),
        PRACTICE_PAGE(false, false, FeedbackDestination.PRACTICE_PAGE),
        CONVERSATION(false, false, FeedbackDestination.CONVERSATION),
        PRIVATE_BOTH(false, false, FeedbackDestination.PRACTICE_PAGE, FeedbackDestination.CONVERSATION),
        MIXED(true, true, FeedbackDestination.CONVERSATION),
        PUBLISHED_PAGE(true, true, FeedbackDestination.PRACTICE_PAGE),
        PUBLISHED_BOTH(true, true, FeedbackDestination.PRACTICE_PAGE, FeedbackDestination.CONVERSATION),
        UNPUBLISHED(true, false),
        UNPUBLISHED_PAGE(true, false, FeedbackDestination.PRACTICE_PAGE),
        UNPUBLISHED_CONVERSATION(true, false, FeedbackDestination.CONVERSATION),
        UNPUBLISHED_BOTH(true, false, FeedbackDestination.PRACTICE_PAGE, FeedbackDestination.CONVERSATION);

        @SuppressWarnings("ImmutableEnumChecker") // assigned once from an unmodifiable Set.copyOf or Set.of
        final Set<CopyCapability> capabilities;

        final boolean onWork;
        final boolean published;

        @SuppressWarnings("ImmutableEnumChecker") // assigned once from an unmodifiable Set.copyOf or Set.of
        final Set<FeedbackDestination> privateRoutes;

        DestinationKind(boolean onWork, boolean published, FeedbackDestination... privateRoutes) {
            this.onWork = onWork;
            this.published = published;
            this.privateRoutes = Set.of(privateRoutes);
            var forms = EnumSet.noneOf(CopyCapability.class);
            if (onWork) forms.addAll(Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE));
            if (this.privateRoutes.contains(FeedbackDestination.PRACTICE_PAGE)) forms.add(CopyCapability.PRACTICE_PAGE);
            if (this.privateRoutes.contains(FeedbackDestination.CONVERSATION)) forms.add(CopyCapability.CONVERSATION);
            this.capabilities = Set.copyOf(forms);
        }

        Set<FeedbackDestination> openDestinations() {
            var open = EnumSet.noneOf(FeedbackDestination.class);
            if (onWork && !published) open.add(FeedbackDestination.ON_WORK);
            open.addAll(privateRoutes);
            return open;
        }
    }

    private enum ClosePath {
        NORMAL,
        CHECKS_FULL,
        RETRYABLE_REFUSAL,
        FINAL_REFUSAL,
        REPEATED,
        ABSENT_PLAN
    }

    private static Stream<Arguments> closePaths() {
        return Stream.of(DestinationKind.values())
                .flatMap(kind -> Stream.of(ClosePath.values()).map(path -> Arguments.of(kind, path)));
    }

    private enum PackageLimit {
        AUTHORED_PIECES,
        CUMULATIVE_BYTES
    }

    private static Stream<Arguments> packageLimits() {
        return Stream.of(DestinationKind.values())
                .flatMap(kind -> kind.privateRoutes.stream()
                        .flatMap(destination ->
                                Stream.of(PackageLimit.values()).map(limit -> Arguments.of(kind, destination, limit))));
    }

    @ParameterizedTest(name = "{0}, {1}, {2}")
    @MethodSource("packageLimits")
    void shouldCloseWhenTheSubmissionCannotFitButWithholdingCan(
            DestinationKind kind, FeedbackDestination privateDestination, PackageLimit limit) throws Exception {
        var replay = ComposerReplay.load("resumed-private");
        replay.put("reviewedEarlier", kind.published);
        var forms = replay.putArray("copyCapabilities");
        kind.capabilities.forEach(capability -> forms.add(capability.name()));
        var basis = ComposerReplay.basis(replay);
        var page = ((ObjectNode) basis.admission())
                .withObject("/practicePageSupport")
                .withArray("practices");
        var eligible = ((ObjectNode) page.get(0))
                .deepCopy()
                .put("practiceSlug", page.get(1).path("practiceSlug").asString());
        page.set(1, eligible);
        var server = new ComposerReplay.Server(basis);
        var read = server.compositionAdmissions.compositionAdmission(server.job).response();
        var answered = read.admitted().get(1);
        var exclude = answered.problems().stream().map(problem -> problem.id()).collect(Collectors.toSet());
        var ids = read.admitted().stream().map(result -> result.resultId()).collect(Collectors.toSet());
        var settled = new EnumMap<FeedbackDestination, Set<UUID>>(FeedbackDestination.class);
        var pending = new EnumMap<FeedbackDestination, List<UUID>>(FeedbackDestination.class);
        for (var destination : List.of(FeedbackDestination.PRACTICE_PAGE, FeedbackDestination.CONVERSATION))
            if (kind.privateRoutes.contains(destination)) pending.put(destination, List.of(answered.resultId()));
            else settled.put(destination, ids);
        when(server.compositionAdmissions.privateProgress(server.job))
                .thenReturn(new PrivateFeedbackProgress(ids, 0, 0, settled));
        when(server.compositionAdmissions.compositionAdmission(server.job))
                .thenReturn(new CompositionAdmissions.CompositionAdmission(read, exclude, pending, null));
        if (kind.published) pendingRepair(server);

        RuntimeException refused = limit == PackageLimit.AUTHORED_PIECES
                ? new IllegalArgumentException("Only 30 authored pieces fit.")
                : new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Review checks limit",
                        new FeedbackStore.ChecksFull("Composition history exceeds the review checks limit."));
        doThrow(refused).when(server.compositionAdmissions).checkPackage(eq(identity(server)), any());
        int response = privateDestination == FeedbackDestination.PRACTICE_PAGE ? 0 : 2;
        var checked = server.sessions()
                .tool(
                        server.job,
                        identity(server),
                        new CompositionSessions.ToolCall(
                                privateDestination,
                                "check",
                                "check_package",
                                replay.path("responses").path(response).path("arguments"),
                                null,
                                Instant.now().plusSeconds(60)));
        assertThat(checked.text()).contains("Package check refused");
        verify(server.compositionAdmissions)
                .checkPackage(
                        eq(identity(server)),
                        argThat(batch -> batch.composition().size() == 2
                                && batch.basisResultIds().contains(answered.resultId())));

        if (kind.published) server.sessions().stop(server.job, "NO_DECISION");
        var handOn = server.closing().close(server.job, identity(server), Map.of());
        assertThat(handOn).isNull();
        assertThat(server.job.compositionUnrecorded()).isFalse();
        assertWithheld(server, kind.openDestinations(), FeedbackStopReason.NOT_COMPOSED);
        if (kind.published)
            verify(server.repairs).stop(server.job.getWorkspaceId(), server.job.getReviewId(), "NO_DECISION");
        assertEnded(server, handOn, ReviewJobStatus.COMPLETED);
    }

    private enum ReportedPath {
        PASSING(CompositionStop.DEADLINE),
        FINAL(CompositionStop.DEADLINE),
        MISSING(CompositionStop.INPUTS_GONE),
        ERASED(CompositionStop.INPUTS_ERASED),
        CLAIM_STOP(CompositionStop.BUDGET);

        final CompositionStop cause;

        ReportedPath(CompositionStop cause) {
            this.cause = cause;
        }
    }

    private static Stream<Arguments> reportedPaths() {
        return Stream.of(DestinationKind.values())
                .flatMap(kind -> Stream.of(ReportedPath.values()).map(path -> Arguments.of(kind, path)));
    }

    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("reportedPaths")
    void shouldSettleEachReportedStopAgainstTheOriginalEligibleDestination(DestinationKind kind, ReportedPath path)
            throws Exception {
        var server = allPending("COMPLETE", kind.capabilities, kind.published);
        ReviewJobFixtures.withStatus(server.job, ReviewJobStatus.RUNNING);
        var repairPending = new AtomicBoolean(kind.published);
        when(server.repairs.pending(anyLong(), any())).thenAnswer(call -> repairPending.get());
        doAnswer(call -> {
                    repairPending.set(false);
                    return null;
                })
                .when(server.repairs)
                .stop(anyLong(), any(), any());
        var original = server.compositionAdmissions.beforeAnswers(server.job).response();
        var eligible = original.admitted().stream()
                .filter(row -> row.outcome() == ResultOutcome.NOT_MET)
                .map(row -> row.resultId())
                .collect(Collectors.toSet());
        var settled = new EnumMap<FeedbackDestination, Set<UUID>>(FeedbackDestination.class);
        for (var destination : List.of(FeedbackDestination.PRACTICE_PAGE, FeedbackDestination.CONVERSATION))
            if (!kind.privateRoutes.contains(destination)) settled.put(destination, eligible);
        when(server.compositionAdmissions.privateProgress(server.job))
                .thenReturn(new PrivateFeedbackProgress(eligible, 0, 0, settled));
        if (path == ReportedPath.FINAL) server.spent(server.capacity.reviewRetries());
        boolean inputsLost = path == ReportedPath.MISSING || path == ReportedPath.ERASED;
        if (inputsLost)
            when(server.continuation.requireRetained(server.job))
                    .thenThrow(new ReviewCompositionContinuation.InputsUnavailableException(
                            "Inputs unavailable", path == ReportedPath.ERASED));
        var stops = new EnumMap<FeedbackDestination, CompositionStop>(FeedbackDestination.class);
        var open = kind.openDestinations();
        open.forEach(destination -> stops.put(destination, path.cause));
        if (kind.published && inputsLost) stops.put(FeedbackDestination.ON_WORK, path.cause);

        var handOn = path == ReportedPath.CLAIM_STOP
                ? server.closing().withholdOpen(server.job, identity(server), path.cause)
                : server.closing().close(server.job, identity(server), stops);

        boolean retry = path == ReportedPath.PASSING && !open.isEmpty();
        assertThat(handOn).isEqualTo(retry ? path.cause : null);
        assertThat(server.job.compositionUnrecorded()).isFalse();
        if (kind.published) {
            var repairStop = inputsLost || path == ReportedPath.CLAIM_STOP ? path.cause : CompositionStop.NO_DECISION;
            verify(server.repairs).stop(server.job.getWorkspaceId(), server.job.getReviewId(), repairStop.name());
        }
        if (!open.isEmpty() && !retry) {
            assertThat(server.accepted)
                    .flatExtracting(batch -> batch.composition())
                    .extracting(piece -> piece.destination())
                    .containsOnly(open.toArray(FeedbackDestination[]::new));
            assertThat(server.accepted)
                    .allSatisfy(batch -> assertThat(batch.composition()).allSatisfy(piece -> {
                        assertThat(piece.withheldReason()).isEqualTo(CompositionClosing.reasonOf(path.cause));
                    }));
        } else {
            assertThat(server.accepted).isEmpty();
        }
        if (retry) {
            assertThat(server.job.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
            verify(server.compositionAdmissions, never()).markCompositionUnrecorded(any());
            assertEnded(server, handOn, ReviewJobStatus.QUEUED);
        } else {
            assertEnded(server, null, ReviewJobStatus.COMPLETED);
        }
    }

    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("closePaths")
    void shouldSettleEachDestinationAndKeepTheBasisOnlyForARetry(DestinationKind kind, ClosePath path)
            throws Exception {
        var server = allPending("REFUSED", kind.capabilities, kind.published);
        ReviewJobFixtures.withStatus(server.job, ReviewJobStatus.RUNNING);
        var repairPending =
                new AtomicBoolean(kind.published && path != ClosePath.REPEATED && path != ClosePath.ABSENT_PLAN);
        when(server.repairs.pending(anyLong(), any())).thenAnswer(call -> repairPending.get());
        doAnswer(call -> {
                    repairPending.set(false);
                    return null;
                })
                .when(server.repairs)
                .stop(anyLong(), any(), any());
        switch (path) {
            case CHECKS_FULL -> refuse(server, CloseRefusal.CHECKS_FULL);
            case RETRYABLE_REFUSAL -> refuse(server, CloseRefusal.RETRYABLE);
            case FINAL_REFUSAL -> refuse(server, CloseRefusal.LAST_ATTEMPT);
            case REPEATED -> server.job.markCompositionUnrecorded();
            case ABSENT_PLAN ->
                when(server.assignments.review(server.job))
                        .thenReturn(RuntimeReviewTestData.review(
                                ReviewKind.SCAN, RuntimeReviewTestData.assignment(5L, null)));
            case NORMAL -> {}
        }
        markTerminal(server);

        var handOn = server.closing().close(server.job, identity(server), Map.of());

        var open = kind.openDestinations();
        boolean retry = !open.isEmpty() && path == ClosePath.RETRYABLE_REFUSAL;
        boolean unrecorded = path == ClosePath.REPEATED
                || (!open.isEmpty() && (path == ClosePath.CHECKS_FULL || path == ClosePath.FINAL_REFUSAL));
        assertThat(handOn).isEqualTo(retry ? CompositionStop.UNEXPECTED : null);
        assertThat(server.job.compositionUnrecorded()).isEqualTo(unrecorded);
        if (kind.published && path != ClosePath.REPEATED && path != ClosePath.ABSENT_PLAN)
            verify(server.repairs).stop(server.job.getWorkspaceId(), server.job.getReviewId(), "NO_DECISION");
        if (!open.isEmpty() && path == ClosePath.NORMAL) {
            assertThat(server.accepted)
                    .flatExtracting(batch -> batch.composition())
                    .extracting(piece -> piece.destination())
                    .containsOnly(open.toArray(FeedbackDestination[]::new));
            assertThat(server.accepted)
                    .allSatisfy(batch -> assertThat(batch.composition())
                            .allSatisfy(piece ->
                                    assertThat(piece.withheldReason()).isEqualTo(FeedbackStopReason.NOTHING_NEW)));
        } else {
            assertThat(server.accepted).isEmpty();
        }
        if (retry) {
            assertThat(server.job.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
            verify(server.compositionAdmissions, never()).markCompositionUnrecorded(any());
            assertEnded(server, handOn, ReviewJobStatus.QUEUED);
        } else {
            var status = unrecorded ? ReviewJobStatus.FAILED : ReviewJobStatus.COMPLETED;
            assertEnded(
                    server, unrecorded && path == ClosePath.CHECKS_FULL ? CompositionStop.UNEXPECTED : null, status);
        }
    }

    @Test
    void shouldRetryARefusedWriteForFeedbackWithoutAModel() throws Exception {
        var destination = FeedbackDestination.PRACTICE_PAGE;
        var ids = List.of(UUID.randomUUID());
        var first = FeedbackPackageFixtures.privateServer(destination, ids, Set.of(), false);
        refuse(first, CloseRefusal.RETRYABLE);
        assertThat(first.closing().withholdOpen(first.job, identity(first), CompositionStop.NO_MODEL))
                .isEqualTo(CompositionStop.UNEXPECTED);
        verify(first.compositionAdmissions, never()).markCompositionUnrecorded(any());

        var next = FeedbackPackageFixtures.privateServer(destination, ids, Set.of(), false);
        next.spent(1);
        assertThat(next.closing().withholdOpen(next.job, identity(next), CompositionStop.NO_MODEL))
                .isNull();
        assertThat(next.reviewStops).contains(CompositionStop.NO_MODEL.name());
        assertWithheld(next, Set.of(destination), FeedbackStopReason.NOT_COMPOSED);
    }

    private static void refuse(ComposerReplay.Server server, CloseRefusal refusal) {
        if (refusal == CloseRefusal.LAST_ATTEMPT) server.spent(server.capacity.reviewRetries());
        var bound = refusal == CloseRefusal.CHECKS_FULL
                ? new FeedbackStore.ChecksFull("Composition history exceeds the review checks limit.")
                : null;
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Could not record the feedback.", bound))
                .when(server.compositionAdmissions)
                .publishPackage(any(), any());
    }

    private static void assertWithheld(
            ComposerReplay.Server server, Set<FeedbackDestination> destinations, FeedbackStopReason reason) {
        var pieces = server.accepted.stream()
                .flatMap(batch -> batch.composition().stream())
                .toList();
        if (destinations.isEmpty()) assertThat(pieces).isEmpty();
        else
            assertThat(pieces)
                    .extracting(piece -> piece.destination())
                    .containsOnly(destinations.toArray(FeedbackDestination[]::new));
        assertThat(pieces)
                .allSatisfy(piece -> assertThat(piece.withheldReason()).isEqualTo(reason));
    }

    @ParameterizedTest
    @EnumSource(
            value = FeedbackDestination.class,
            names = {"PRACTICE_PAGE", "CONVERSATION"})
    void shouldPublishTheAnsweredWithholdingInTheSamePrivatePackage(FeedbackDestination destination) throws Exception {
        var replay = ComposerReplay.load("resumed-private");
        replay.putObject("earlierDecisions");
        var basis = ComposerReplay.basis(replay);
        var input = (ObjectNode) basis.admission();
        if (destination == FeedbackDestination.PRACTICE_PAGE) {
            var conversation = input.withObject("/conversationEligibility");
            conversation.put("state", "REFUSED");
            conversation.withArray("results").removeAll();
        } else {
            input.withObject("/practicePageSupport").put("state", "REFUSED");
        }
        var server = new ComposerReplay.Server(basis);
        var read = server.compositionAdmissions.compositionAdmission(server.job);
        var answered = read.response().admitted().get(1);
        when(server.compositionAdmissions.compositionAdmission(server.job))
                .thenReturn(new CompositionAdmissions.CompositionAdmission(
                        read.response(),
                        Set.of(answered.problems().getFirst().id()),
                        Map.of(destination, List.of(answered.resultId())),
                        null));
        var identity = new ResultAdmissionService.AdmissionIdentity(
                server.job.getId(), server.job.getWorkspaceId(), server.job.getAttempt(), ComposerReplay.RUN);
        assertThat(server.closing().close(server.job, identity, Map.of(destination, CompositionStop.DEADLINE)))
                .isEqualTo(CompositionStop.DEADLINE);
        assertThat(server.accepted).isEmpty();
        var sessions = server.sessions();
        var finished = EnumSet.allOf(FeedbackDestination.class);
        finished.remove(destination);
        assertThat(sessions.next(server.job, identity, finished))
                .hasValueSatisfying(next -> assertThat(((CompositionSessions.Session) next).destination())
                        .isEqualTo(destination));
        var deadline = Instant.now().plusSeconds(60);
        int response = destination == FeedbackDestination.PRACTICE_PAGE ? 0 : 2;
        var arguments = replay.path("responses").path(response).path("arguments");
        var checked = sessions.tool(
                server.job,
                identity,
                new CompositionSessions.ToolCall(destination, "check", "check_package", arguments, null, deadline));
        verify(server.compositionAdmissions)
                .checkPackage(
                        eq(identity),
                        argThat(batch -> batch.composition().size() == 2
                                && batch.basisResultIds().contains(answered.resultId())));
        var mapper = new JsonMapper();
        var receipt = mapper.readTree(checked.text());
        var publish = JsonNodeFactory.instance
                .objectNode()
                .put("draftId", receipt.path("draftId").asString());
        var published = sessions.tool(
                server.job,
                identity,
                new CompositionSessions.ToolCall(destination, "publish", "publish_package", publish, null, deadline));

        assertThat(published.published()).as(published.text()).isTrue();
        assertThat(server.accepted).singleElement().satisfies(batch -> {
            // The authored piece keeps what the session decided: the page's card delivers, the conversation's
            // decision is a withholding. The answered result adds only the server's NOTHING_NEW row.
            assertThat(batch.composition()).hasSize(2);
            var authored = batch.composition().getFirst();
            if (destination == FeedbackDestination.PRACTICE_PAGE)
                assertThat(authored.withheldReason()).isNull();
            else assertThat(authored.withheldReason()).isEqualTo(FeedbackStopReason.COMPOSER_WITHHELD);
            assertThat(batch.composition().getLast().withheldReason()).isEqualTo(FeedbackStopReason.NOTHING_NEW);
            assertThat(batch.composition().getLast().resultIds()).containsExactly(answered.resultId());
        });
        var publishedReceipt = mapper.readTree(published.text());
        assertThat(publishedReceipt.path("feedbackIds").size()).isEqualTo(1);
        assertThat(publishedReceipt.has("digest")).isFalse();
        var prepared = List.copyOf(server.accepted);
        assertThat(server.closing().close(server.job, identity, Map.of(destination, CompositionStop.NO_DECISION)))
                .isNull();
        assertThat(server.accepted).containsExactlyElementsOf(prepared);
        assertEnded(server, null, ReviewJobStatus.COMPLETED);
    }

    @Test
    void shouldWithholdTheOpenPagePackageWhenItsReadNoLongerStandsAndTheSessionEnds() throws Exception {
        var replay = ComposerReplay.load("resumed-private");
        var basis = ComposerReplay.basis(replay);
        var conversation = ((ObjectNode) basis.admission()).withObject("/conversationEligibility");
        conversation.put("state", "REFUSED");
        conversation.withArray("results").removeAll();
        var server = new ComposerReplay.Server(basis);
        var identity = identity(server);
        var sessions = server.sessions();
        var page = FeedbackDestination.PRACTICE_PAGE;
        var deadline = Instant.now().plusSeconds(60);
        var session = (CompositionSessions.Session) sessions.next(
                        server.job, identity, Set.of(FeedbackDestination.ON_WORK, FeedbackDestination.CONVERSATION))
                .orElseThrow();
        assertThat(session.destination()).isEqualTo(page);
        var checked = sessions.tool(
                server.job,
                identity,
                new CompositionSessions.ToolCall(
                        page,
                        "check",
                        "check_package",
                        replay.path("responses").path(0).path("arguments"),
                        null,
                        deadline));
        var id = new JsonMapper().readTree(checked.text()).path("draftId").asString();
        var read = new PrivateSources(Set.of(UUID.randomUUID()), Set.of(), true);
        when(server.trace.sources(identity, page, null)).thenReturn(read);
        doThrow(new ResponseStatusException(
                        HttpStatus.CONFLICT, "A source of this composition is no longer available."))
                .when(server.compositionAdmissions)
                .publishPackage(eq(identity), argThat(batch -> read.equals(batch.sources())));

        for (String attempt : List.of("publish", "repeat")) {
            var answer = sessions.tool(
                    server.job,
                    identity,
                    new CompositionSessions.ToolCall(
                            page,
                            attempt,
                            "publish_package",
                            JsonNodeFactory.instance.objectNode().put("draftId", id),
                            null,
                            deadline));
            assertThat(answer.published()).isFalse();
            assertThat(answer.text()).contains("Publication refused", "A source of this composition");
            assertThat(answer.ending()).isNull();
        }
        assertThat(server.accepted).isEmpty();
        var handOn = server.closing().close(server.job, identity, Map.of(page, CompositionStop.NO_DECISION));
        assertThat(handOn).isNull();
        assertWithheld(server, Set.of(page), FeedbackStopReason.NOT_COMPOSED);
        assertEnded(server, handOn, ReviewJobStatus.COMPLETED);
    }

    @Test
    void shouldCheckPublishAndCloseAConversationBatchWithThirtyPendingPractices() throws Exception {
        var replay = ComposerReplay.load("resumed-private");
        replay.putObject("earlierDecisions");
        var basis = ComposerReplay.basis(replay);
        var input = (ObjectNode) basis.admission();
        input.withObject("/practicePageSupport").put("state", "REFUSED");
        var admitted = input.withArray("admitted");
        var conversation = input.withObject("/conversationEligibility").withArray("results");
        var template = (ObjectNode) admitted.get(1);
        IntStream.range(1, 30).forEach(i -> {
            var result = UUID.randomUUID().toString();
            var added = template.deepCopy().put("resultId", result).put("practiceSlug", "pending-" + i);
            ((ObjectNode) added.withArray("problems").get(0))
                    .put("id", UUID.randomUUID().toString());
            admitted.add(added);
            conversation.addObject().put("resultId", result).put("decision", "ADMIT");
        });
        var server = new ComposerReplay.Server(basis);
        var read = server.compositionAdmissions.compositionAdmission(server.job);
        var destination = FeedbackDestination.CONVERSATION;
        var pending = read.response().admitted().stream()
                .skip(1)
                .filter(row -> row.outcome() == ResultOutcome.NOT_MET)
                .toList();
        assertThat(pending).hasSize(30);
        when(server.compositionAdmissions.compositionAdmission(server.job))
                .thenReturn(new CompositionAdmissions.CompositionAdmission(
                        read.response(),
                        pending.stream()
                                .flatMap(result -> result.problems().stream())
                                .map(problem -> problem.id())
                                .collect(Collectors.toSet()),
                        Map.of(
                                destination,
                                pending.stream()
                                        .map(result -> result.resultId())
                                        .toList()),
                        null));

        var sessions = server.sessions();
        var identity = identity(server);
        var deadline = Instant.now().plusSeconds(60);
        var checked = sessions.tool(
                server.job,
                identity,
                new CompositionSessions.ToolCall(
                        destination,
                        "check",
                        "check_package",
                        replay.path("responses").path(2).path("arguments"),
                        null,
                        deadline));
        verify(server.compositionAdmissions)
                .checkPackage(eq(identity), argThat(batch -> batch.composition().size() == 31));
        var id = new JsonMapper().readTree(checked.text()).path("draftId").asString();
        assertThat(sessions.tool(
                                server.job,
                                identity,
                                new CompositionSessions.ToolCall(
                                        destination,
                                        "publish",
                                        "publish_package",
                                        JsonNodeFactory.instance.objectNode().put("draftId", id),
                                        null,
                                        deadline))
                        .published())
                .isTrue();
        assertThat(server.closing().close(server.job, identity, Map.of())).isNull();
        assertThat(server.accepted)
                .singleElement()
                .satisfies(batch -> assertThat(batch.composition()).hasSize(31));
    }

    private static ResultAdmissionService.AdmissionIdentity identity(ComposerReplay.Server server) {
        return new ResultAdmissionService.AdmissionIdentity(
                server.job.getId(), server.job.getWorkspaceId(), server.job.getAttempt(), ComposerReplay.RUN);
    }

    @Test
    void shouldStopTheSessionAndRecordRoutingUnavailableWhenTheRoutingReadFailsAfterTheSessionOpened()
            throws Exception {
        var basis = ComposerReplay.basis(ComposerReplay.load("resumed-private"));
        var server = new ComposerReplay.Server(basis);
        var sessions = server.sessions();
        var identity = new ResultAdmissionService.AdmissionIdentity(
                server.job.getId(), server.job.getWorkspaceId(), server.job.getAttempt(), ComposerReplay.RUN);
        var session =
                (CompositionSessions.Session) sessions.next(server.job, identity, Set.of(FeedbackDestination.ON_WORK))
                        .orElseThrow();
        var destination = session.destination();
        assertThat(destination).isNotEqualTo(FeedbackDestination.ON_WORK);

        // The destination's routing read fails between the session's start and its first check.
        boolean page = destination == FeedbackDestination.PRACTICE_PAGE;
        var read = (ObjectNode) basis.admission().path(page ? "practicePageSupport" : "conversationEligibility");
        read.put("state", "UNAVAILABLE");
        read.putArray(page ? "practices" : "results");
        var answer = sessions.tool(
                server.job,
                identity,
                new CompositionSessions.ToolCall(
                        destination,
                        "call-1",
                        "check_package",
                        JsonNodeFactory.instance.objectNode(),
                        session.publicationContext(),
                        Instant.now().plusSeconds(60)));

        assertThat(answer.published()).isFalse();
        assertThat(answer.text()).contains("cannot be read now");
        assertThat(server.closing().close(server.job, identity, Map.of()))
                .isEqualTo(CompositionStop.ROUTING_UNAVAILABLE);
    }

    @Test
    void shouldStopTheSessionWithUnexpectedWhenTheServerFailsDuringATool() throws Exception {
        var basis = ComposerReplay.basis(ComposerReplay.load("resumed-private"));
        var server = new ComposerReplay.Server(basis);
        var sessions = server.sessions();
        var identity = new ResultAdmissionService.AdmissionIdentity(
                server.job.getId(), server.job.getWorkspaceId(), server.job.getAttempt(), ComposerReplay.RUN);
        var session =
                (CompositionSessions.Session) sessions.next(server.job, identity, Set.of(FeedbackDestination.ON_WORK))
                        .orElseThrow();

        // A read the server cannot interpret stands in for any defect of the server during the call.
        ((ObjectNode) basis.admission().path("practicePageSupport")).put("state", "NOT_A_STATE");
        var answer = sessions.tool(
                server.job,
                identity,
                new CompositionSessions.ToolCall(
                        session.destination(),
                        "call-1",
                        "check_package",
                        JsonNodeFactory.instance.objectNode(),
                        session.publicationContext(),
                        Instant.now().plusSeconds(60)));

        assertThat(answer.published()).isFalse();
        assertThat(answer.ending()).isEqualTo(CompositionSessions.Ending.STOPPED);
        assertThat(answer.stop()).isEqualTo(CompositionStop.UNEXPECTED);
    }

    @Test
    void shouldComposeTheReviewOnTheWorkButStopBeforeAPrivateSessionWhileThePrivateReadFails() throws Exception {
        var server = new ComposerReplay.Server(ComposerReplay.basis(ComposerReplay.load("pull-request-published")));
        var failure = new IllegalStateException("The earlier feedback cannot be read");
        var failed = withoutPrivateRead(server, failure);
        when(server.compositionAdmissions.compositionAdmission(server.job)).thenReturn(failed);
        var sessions = server.sessions();

        assertThat(sessions.next(server.job, identity(server), Set.of()))
                .get()
                .isInstanceOfSatisfying(
                        CompositionSessions.Session.class,
                        session -> assertThat(session.destination()).isEqualTo(FeedbackDestination.ON_WORK));
        assertThatThrownBy(() -> sessions.next(server.job, identity(server), Set.of(FeedbackDestination.ON_WORK)))
                .isSameAs(failure);
    }

    @Test
    void shouldHandThePrivateFeedbackOnWhenItsReadFailsForTheSessionAndWorksForTheClosing() throws Exception {
        var server = new ComposerReplay.Server(ComposerReplay.basis(ComposerReplay.load("resumed-private")));
        var readable = server.compositionAdmissions.compositionAdmission(server.job);
        var failed = withoutPrivateRead(server, new IllegalStateException("The earlier feedback cannot be read"));
        when(server.compositionAdmissions.compositionAdmission(server.job)).thenReturn(failed, readable);

        var outcome = ComposerReplay.node(server, request -> new ModelAnswer(503, new byte[0], null), false);

        assertThat(outcome.calls().isEmpty()).isTrue();
        assertThat(outcome.handedOn()).isEqualTo("UNEXPECTED");
        assertThat(server.accepted).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"check_package", "publish_package"})
    void shouldAnswerAPrivateToolWithUnexpectedWhenThePrivateReadFails(String tool) throws Exception {
        var server = new ComposerReplay.Server(ComposerReplay.basis(ComposerReplay.load("resumed-private")));
        var sessions = server.sessions();
        var session = (CompositionSessions.Session)
                sessions.next(server.job, identity(server), Set.of()).orElseThrow();
        assertThat(session.destination()).isNotEqualTo(FeedbackDestination.ON_WORK);
        var failed = withoutPrivateRead(
                server,
                new IllegalArgumentException("private feedback body", new IllegalStateException("private evidence")));
        when(server.compositionAdmissions.compositionAdmission(server.job)).thenReturn(failed);

        try (var logs = new LogCapture(CompositionSessions.class)) {
            var answer = sessions.tool(
                    server.job,
                    identity(server),
                    new CompositionSessions.ToolCall(
                            session.destination(),
                            "call-1",
                            tool,
                            JsonNodeFactory.instance.objectNode(),
                            session.publicationContext(),
                            Instant.now().plusSeconds(60)));

            assertThat(answer.published()).isFalse();
            assertThat(answer.ending()).isEqualTo(CompositionSessions.Ending.STOPPED);
            assertThat(answer.stop()).isEqualTo(CompositionStop.UNEXPECTED);
            assertThat(logs.events("agent.composition.tool_failed"))
                    .singleElement()
                    .satisfies(fields ->
                            assertThat(fields).containsEntry("error.type", IllegalArgumentException.class.getName()));
            assertThat(String.join("", logs.encoded()))
                    .contains("shouldAnswerAPrivateToolWithUnexpectedWhenThePrivateReadFails")
                    .doesNotContain("private feedback body", "private evidence");
        }
    }

    /** What the server answers while the developer's private feedback cannot be read: only the public results. */
    private static CompositionAdmissions.CompositionAdmission withoutPrivateRead(
            ComposerReplay.Server server, RuntimeException failure) {
        var read = server.compositionAdmissions.compositionAdmission(server.job).response();
        return new CompositionAdmissions.CompositionAdmission(
                new AdmissionResponseDTO(
                        read.contractVersion(),
                        read.reviewId(),
                        read.jobId(),
                        read.attempt(),
                        read.admissionDigest(),
                        read.admitted(),
                        read.withheld(),
                        null,
                        null,
                        null,
                        read.publicReviewed(),
                        read.privateProgress()),
                Set.of(),
                Map.of(),
                failure);
    }
}
