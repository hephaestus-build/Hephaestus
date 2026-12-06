package de.tum.cit.aet.hephaestus.agent.composer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.agent.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.agent.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.agent.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.agent.job.CompositionAttemptEnded;
import de.tum.cit.aet.hephaestus.agent.job.CompositionInputsRelease;
import de.tum.cit.aet.hephaestus.agent.job.ReviewCompositionBasisRepository;
import de.tum.cit.aet.hephaestus.agent.job.ReviewCompositionContinuation;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobTerminal;
import de.tum.cit.aet.hephaestus.agent.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.agent.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.agent.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agent.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agent.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agent.run.AgentRuns;
import de.tum.cit.aet.hephaestus.integration.core.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStore;
import de.tum.cit.aet.hephaestus.practices.spi.PrivateFeedbackProgress;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewJobStatus;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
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
        verify(server.admission).markCompositionUnrecorded(identity(server));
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
        var outcome = ComposerReplay.node(server, request -> new ModelAnswer(503, new byte[0], null), false);

        assertThat(outcome.calls().isEmpty()).isTrue();
        assertThat(outcome.packages().isEmpty()).isTrue();
        if (refusal == CloseRefusal.RETRYABLE) {
            assertThat(outcome.handedOn()).isEqualTo("UNEXPECTED");
            verify(server.admission, never()).markCompositionUnrecorded(any());
        } else {
            assertThat(outcome.handedOn()).isNull();
            verify(server.admission).markCompositionUnrecorded(identity(server));
        }
    }

    @Test
    void shouldGiveTheRetryableRefusalPrecedenceOverEarlierUnavailableRouting() throws Exception {
        var server = allPending("UNAVAILABLE");
        refuse(server, CloseRefusal.RETRYABLE);

        assertThat(server.closing().close(server.job, identity(server), Map.of()))
                .isEqualTo(CompositionStop.UNEXPECTED);
        var outcome = ComposerReplay.node(server, request -> new ModelAnswer(503, new byte[0], null), false);
        assertThat(outcome.calls().isEmpty()).isTrue();
        assertThat(outcome.handedOn()).isEqualTo("UNEXPECTED");
        verify(server.admission, never()).markCompositionUnrecorded(any());
    }

    @Test
    void shouldStopThePublishedRepairAndReleaseItsBasisWhenAPrivateWriteFillsTheHistory() throws Exception {
        var server = allPending("UNAVAILABLE");
        // The last attempt writes the unavailable practice-page stop before visiting the published work repair.
        RuntimeJobTestData.spent(server.job, server.capacity.reviewRetries());
        refuse(server, CloseRefusal.CHECKS_FULL);
        var repairPending = new AtomicBoolean(true);
        when(server.repairs.pending(anyLong(), any())).thenAnswer(call -> repairPending.get());
        doAnswer(call -> {
                    repairPending.set(false);
                    return null;
                })
                .when(server.repairs)
                .stop(anyLong(), any(), eq("NO_DECISION"));
        doAnswer(call -> {
                    server.job.markCompositionUnrecorded();
                    return null;
                })
                .when(server.admission)
                .markCompositionUnrecorded(identity(server));

        assertThat(server.closing().close(server.job, identity(server), Map.of()))
                .isNull();
        verify(server.repairs).stop(server.job.getWorkspaceId(), server.job.getReviewId(), "NO_DECISION");
        assertThat(server.job.compositionUnrecorded()).isTrue();
        assertBasisReleased(server, ReviewJobStatus.FAILED, Optional.of("[{}]"));
    }

    private static void assertBasisReleased(
            ComposerReplay.Server server, ReviewJobStatus status, Optional<String> trace) {
        var bases = mock(ReviewCompositionBasisRepository.class);
        var jobs = mock(ReviewJobRepository.class);
        var runs = mock(AgentRuns.class);
        var reviewRuns = mock(ReviewRunKind.class);
        var continuation = new ReviewCompositionContinuation(
                bases,
                mock(JobEvidenceFiles.class),
                mock(AttemptCopyReceipts.class),
                new JsonMapper(),
                mock(ReviewAssignmentStore.class),
                server.repairs,
                server.capacity,
                reviewRuns);
        var release = new CompositionInputsRelease(jobs, continuation);
        var events = mock(ApplicationEventPublisher.class);
        doAnswer(call -> {
                    release.ended(call.getArgument(0));
                    return null;
                })
                .when(events)
                .publishEvent(any(CompositionAttemptEnded.class));
        long ws = server.job.getWorkspaceId();
        UUID jobId = server.job.getId();
        var fence = new AgentRunFence(ComposerReplay.RUN, ws, ReviewRunKind.epoch(server.job.getAttempt()));
        when(jobs.findById(jobId)).thenReturn(Optional.of(server.job));
        when(jobs.transitionStatusOwnedBy(
                        eq(jobId), eq(status), any(), isNull(), eq(fence.runId()), eq(server.job.getAttempt())))
                .thenAnswer(call -> {
                    server.job.setStatus(status);
                    return 1;
                });
        var endReason = status == ReviewJobStatus.FAILED ? AgentRunStopReason.FAILED : AgentRunStopReason.COMPLETED;
        when(runs.end(fence, endReason)).thenReturn(AgentRuns.EndOutcome.ENDED);
        when(bases.findTrace(ws, jobId)).thenReturn(trace);
        var continuations = new StaticListableBeanFactory(Map.of("continuation", continuation))
                .getBeanProvider(ReviewCompositionContinuation.class);
        assertThat(new ReviewJobTerminal(jobs, runs, continuations, events).completeComposed(jobId, fence))
                .isTrue();
        assertThat(server.job.getStatus()).isEqualTo(status);
        verify(reviewRuns, never()).resumeComposition(anyLong(), any());
        verify(bases).deleteForJob(ws, jobId);
    }

    @Test
    void shouldSettleEarlierPassingStopsIfALaterWriteClosesTheAttempt() throws Exception {
        var server = allPending("UNAVAILABLE");
        var destination = FeedbackDestination.CONVERSATION;
        var bound = new FeedbackStore.ChecksFull("Composition history exceeds the review checks limit.");
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Could not record the feedback.", bound))
                .when(server.admission)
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
        verify(server.admission).markCompositionUnrecorded(identity(server));
    }

    @ParameterizedTest
    @EnumSource(
            value = CompositionStop.class,
            names = {"INPUTS_GONE", "INPUTS_ERASED"})
    void shouldStopAPublishedRepairWhenCloseConfirmsTheInputsAreUnavailable(CompositionStop stop) throws Exception {
        var server = new ComposerReplay.Server(ComposerReplay.basis(ComposerReplay.load("resumed-private")));
        when(server.repairs.pending(anyLong(), any())).thenReturn(true);
        when(server.continuation.requireRetained(server.job))
                .thenThrow(new ReviewCompositionContinuation.InputsUnavailableException(
                        "Inputs unavailable", stop == CompositionStop.INPUTS_ERASED));

        assertThat(server.closing().close(server.job, identity(server), Map.of(FeedbackDestination.ON_WORK, stop)))
                .isNull();
        assertThat(server.accepted)
                .noneSatisfy(batch -> assertThat(batch.publicComposition()).isTrue());
        verify(server.repairs).stop(server.job.getWorkspaceId(), server.job.getReviewId(), stop.name());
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
        var replay = ComposerReplay.load("resumed-private");
        replay.putObject("earlierDecisions");
        var forms = replay.putArray("copyCapabilities");
        capabilities.forEach(capability -> forms.add(capability.name()));
        var basis = ComposerReplay.basis(replay);
        ((ObjectNode) basis.admission()).withObject("/practicePageSupport").put("state", pageRouting);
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
                        pending));
        return server;
    }

    private enum DestinationKind {
        PUBLISHED(Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE), true, null),
        PRACTICE_PAGE(Set.of(CopyCapability.PRACTICE_PAGE), false, FeedbackDestination.PRACTICE_PAGE),
        CONVERSATION(Set.of(CopyCapability.CONVERSATION), false, FeedbackDestination.CONVERSATION),
        MIXED(
                Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE, CopyCapability.CONVERSATION),
                true,
                FeedbackDestination.CONVERSATION);

        final Set<CopyCapability> capabilities;
        final boolean published;
        final @Nullable FeedbackDestination privateDestination;

        DestinationKind(
                Set<CopyCapability> capabilities, boolean published, @Nullable FeedbackDestination privateDestination) {
            this.capabilities = capabilities;
            this.published = published;
            this.privateDestination = privateDestination;
        }
    }

    private enum ClosePath {
        NORMAL,
        CHECKS_FULL,
        RETRYABLE_REFUSAL,
        FINAL_REFUSAL,
        REPEATED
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
                .flatMap(kind -> Stream.of(PackageLimit.values()).map(limit -> Arguments.of(kind, limit)));
    }

    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("packageLimits")
    void shouldCloseWhenTheSubmissionCannotFitButWithholdingCan(DestinationKind kind, PackageLimit limit)
            throws Exception {
        var replay = ComposerReplay.load("resumed-private");
        replay.put("reviewedEarlier", kind.published);
        var forms = replay.putArray("copyCapabilities");
        kind.capabilities.forEach(capability -> forms.add(capability.name()));
        var server = new ComposerReplay.Server(ComposerReplay.basis(replay));
        server.job.setStatus(ReviewJobStatus.RUNNING);
        var privateDestination = kind.privateDestination;
        var admitted = server.compositionAdmissions
                .compositionAdmission(server.job)
                .response()
                .admitted();
        var ids = admitted.stream().map(result -> result.resultId()).collect(Collectors.toSet());
        var settled = new EnumMap<FeedbackDestination, Set<UUID>>(FeedbackDestination.class);
        for (var destination : List.of(FeedbackDestination.PRACTICE_PAGE, FeedbackDestination.CONVERSATION))
            settled.put(
                    destination,
                    destination == privateDestination ? Set.of(admitted.get(1).resultId()) : ids);
        when(server.admission.privateProgress(server.job)).thenReturn(new PrivateFeedbackProgress(ids, 0, 0, settled));

        if (privateDestination != null) {
            RuntimeException refused = limit == PackageLimit.AUTHORED_PIECES
                    ? new IllegalArgumentException("Only 30 authored pieces fit.")
                    : new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Review checks limit",
                            new FeedbackStore.ChecksFull("Composition history exceeds the review checks limit."));
            doThrow(refused).when(server.admission).checkPackage(eq(identity(server)), any());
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
            verify(server.admission).checkPackage(eq(identity(server)), any());
        }

        assertThat(server.closing().close(server.job, identity(server), Map.of()))
                .isNull();
        assertThat(server.job.compositionUnrecorded()).isFalse();
        if (privateDestination != null) {
            assertThat(server.accepted)
                    .singleElement()
                    .satisfies(batch -> assertThat(batch.composition())
                            .singleElement()
                            .satisfies(piece -> {
                                assertThat(piece.destination()).isEqualTo(privateDestination);
                                assertThat(piece.withheldReason()).isEqualTo(FeedbackStopReason.NOT_COMPOSED);
                            }));
        } else {
            assertThat(server.accepted).isEmpty();
        }
        assertBasisReleased(server, ReviewJobStatus.COMPLETED, Optional.empty());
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
        var server = allPending("COMPLETE", kind.capabilities);
        server.job.setStatus(ReviewJobStatus.RUNNING);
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
            if (destination != kind.privateDestination) settled.put(destination, eligible);
        when(server.admission.privateProgress(server.job))
                .thenReturn(new PrivateFeedbackProgress(eligible, 0, 0, settled));
        if (path == ReportedPath.FINAL) RuntimeJobTestData.spent(server.job, server.capacity.reviewRetries());
        boolean inputsLost = path == ReportedPath.MISSING || path == ReportedPath.ERASED;
        if (inputsLost)
            when(server.continuation.requireRetained(server.job))
                    .thenThrow(new ReviewCompositionContinuation.InputsUnavailableException(
                            "Inputs unavailable", path == ReportedPath.ERASED));
        var stops = new EnumMap<FeedbackDestination, CompositionStop>(FeedbackDestination.class);
        var privateDestination = kind.privateDestination;
        if (privateDestination != null) stops.put(privateDestination, path.cause);
        if (kind.published && inputsLost) stops.put(FeedbackDestination.ON_WORK, path.cause);

        var handOn = path == ReportedPath.CLAIM_STOP
                ? server.closing().withholdOpen(server.job, identity(server), path.cause)
                : server.closing().close(server.job, identity(server), stops);

        boolean retry = path == ReportedPath.PASSING && privateDestination != null;
        assertThat(handOn).isEqualTo(retry ? path.cause : null);
        assertThat(server.job.compositionUnrecorded()).isFalse();
        if (kind.published) {
            var repairStop = inputsLost || path == ReportedPath.CLAIM_STOP ? path.cause : CompositionStop.NO_DECISION;
            verify(server.repairs).stop(server.job.getWorkspaceId(), server.job.getReviewId(), repairStop.name());
        }
        if (privateDestination != null && !retry) {
            assertThat(server.accepted)
                    .isNotEmpty()
                    .allSatisfy(batch -> assertThat(batch.composition()).allSatisfy(piece -> {
                        assertThat(piece.destination()).isEqualTo(privateDestination);
                        assertThat(piece.withheldReason()).isEqualTo(path.cause.reason());
                    }));
        } else {
            assertThat(server.accepted).isEmpty();
        }
        if (retry) {
            assertThat(server.job.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
            verify(server.admission, never()).markCompositionUnrecorded(any());
        } else {
            assertBasisReleased(server, ReviewJobStatus.COMPLETED, Optional.empty());
        }
    }

    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("closePaths")
    void shouldSettleEachDestinationAndKeepTheBasisOnlyForARetry(DestinationKind kind, ClosePath path)
            throws Exception {
        var server = allPending("REFUSED", kind.capabilities);
        server.job.setStatus(ReviewJobStatus.RUNNING);
        var repairPending = new AtomicBoolean(kind.published && path != ClosePath.REPEATED);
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
            case NORMAL -> {}
        }
        doAnswer(call -> {
                    server.job.markCompositionUnrecorded();
                    return null;
                })
                .when(server.admission)
                .markCompositionUnrecorded(identity(server));

        var handOn = server.closing().close(server.job, identity(server), Map.of());

        boolean hasPrivate = kind.privateDestination != null;
        boolean retry = hasPrivate && path == ClosePath.RETRYABLE_REFUSAL;
        boolean unrecorded = path == ClosePath.REPEATED
                || hasPrivate && (path == ClosePath.CHECKS_FULL || path == ClosePath.FINAL_REFUSAL);
        assertThat(handOn).isEqualTo(retry ? CompositionStop.UNEXPECTED : null);
        assertThat(server.job.compositionUnrecorded()).isEqualTo(unrecorded);
        if (kind.published && path != ClosePath.REPEATED)
            verify(server.repairs).stop(server.job.getWorkspaceId(), server.job.getReviewId(), "NO_DECISION");
        if (hasPrivate && path == ClosePath.NORMAL) {
            assertThat(server.accepted)
                    .singleElement()
                    .satisfies(batch -> assertThat(batch.composition())
                            .hasSize(2)
                            .allSatisfy(piece -> {
                                assertThat(piece.destination()).isEqualTo(kind.privateDestination);
                                assertThat(piece.withheldReason()).isEqualTo(FeedbackStopReason.NOTHING_NEW);
                            }));
        } else {
            assertThat(server.accepted).isEmpty();
        }
        if (retry) {
            assertThat(server.job.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
            verify(server.admission, never()).markCompositionUnrecorded(any());
        } else {
            var status = unrecorded ? ReviewJobStatus.FAILED : ReviewJobStatus.COMPLETED;
            assertBasisReleased(server, status, unrecorded ? Optional.of("[{}]") : Optional.empty());
        }
    }

    private static void refuse(ComposerReplay.Server server, CloseRefusal refusal) {
        if (refusal == CloseRefusal.LAST_ATTEMPT) RuntimeJobTestData.spent(server.job, server.capacity.reviewRetries());
        var bound = refusal == CloseRefusal.CHECKS_FULL
                ? new FeedbackStore.ChecksFull("Composition history exceeds the review checks limit.")
                : null;
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Could not record the feedback.", bound))
                .when(server.admission)
                .publishPackage(any(), any());
    }

    @Test
    void shouldPublishTheAnsweredWithholdingInTheSamePrivatePackage() throws Exception {
        var replay = ComposerReplay.load("resumed-private");
        replay.putObject("earlierDecisions");
        var server = new ComposerReplay.Server(ComposerReplay.basis(replay));
        var read = server.compositionAdmissions.compositionAdmission(server.job);
        var answered = read.response().admitted().get(1);
        var destination = FeedbackDestination.CONVERSATION;
        when(server.compositionAdmissions.compositionAdmission(server.job))
                .thenReturn(new CompositionAdmissions.CompositionAdmission(
                        read.response(),
                        Set.of(answered.problems().getFirst().id()),
                        Map.of(destination, List.of(answered.resultId()))));
        var identity = new ResultAdmissionService.AdmissionIdentity(
                server.job.getId(), server.job.getWorkspaceId(), server.job.getAttempt(), ComposerReplay.RUN);
        assertThat(server.closing()
                        .close(
                                server.job,
                                identity,
                                Map.of(
                                        destination,
                                        CompositionStop.DEADLINE,
                                        FeedbackDestination.PRACTICE_PAGE,
                                        CompositionStop.DEADLINE)))
                .isEqualTo(CompositionStop.DEADLINE);
        assertThat(server.accepted).isEmpty();
        var sessions = server.sessions();
        assertThat(sessions.next(
                        server.job, identity, Set.of(FeedbackDestination.ON_WORK, FeedbackDestination.PRACTICE_PAGE)))
                .hasValueSatisfying(next -> assertThat(((CompositionSessions.Session) next).destination())
                        .isEqualTo(destination));
        var deadline = Instant.now().plusSeconds(60);
        var arguments = replay.path("responses").path(2).path("arguments");
        var checked = sessions.tool(
                server.job,
                identity,
                new CompositionSessions.ToolCall(destination, "check", "check_package", arguments, null, deadline));
        verify(server.admission)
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
            assertThat(batch.composition())
                    .extracting(piece -> piece.withheldReason())
                    .containsExactly(FeedbackStopReason.COMPOSER_WITHHELD, FeedbackStopReason.NOTHING_NEW);
            assertThat(batch.composition().getLast().resultIds()).containsExactly(answered.resultId());
        });
        var publishedReceipt = mapper.readTree(published.text());
        assertThat(publishedReceipt.path("feedbackIds").size()).isEqualTo(1);
        assertThat(publishedReceipt.has("digest")).isFalse();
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
                                        .toList())));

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
        verify(server.admission)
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
}
