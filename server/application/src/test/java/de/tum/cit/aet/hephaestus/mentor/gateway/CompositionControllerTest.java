package de.tum.cit.aet.hephaestus.mentor.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.mentor.composer.ComposerConversations;
import de.tum.cit.aet.hephaestus.mentor.composer.ComposerTranscript;
import de.tum.cit.aet.hephaestus.mentor.composer.CompositionClosing;
import de.tum.cit.aet.hephaestus.mentor.composer.CompositionSessions;
import de.tum.cit.aet.hephaestus.mentor.composer.ReviewComposeSandboxKind;
import de.tum.cit.aet.hephaestus.mentor.job.ReviewCompositionClaim;
import de.tum.cit.aet.hephaestus.mentor.job.ReviewCompositionContinuation;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.node.JsonNodeFactory;

/** The composer's routes act on the run's own job, fenced on its claim, and answer a stale claim or gone inputs. */
@Tag("unit")
class CompositionControllerTest {
    private static final Instant RUN_ENDS = Instant.now().plus(Duration.ofMinutes(20));
    private static final Instant WORK_ENDS = RUN_ENDS.minus(Duration.ofMinutes(1));

    private final ReviewComposeSandboxKind kind = mock(ReviewComposeSandboxKind.class);
    private final CompositionSessions sessions = mock(CompositionSessions.class);
    private final CompositionClosing closing = mock(CompositionClosing.class);
    private final ComposerTranscript transcript = mock(ComposerTranscript.class);
    private final CompositionController controller = new CompositionController(kind, sessions, closing, transcript);
    private final AgentRunFence fence = new AgentRunFence(UUID.randomUUID(), 7L, 2);
    private final SandboxRun run = new SandboxRun(
            new AgentSandboxes.LiveSandbox(UUID.randomUUID(), 7L, "review:1", AgentSandboxKind.REVIEW),
            fence,
            AgentRunKind.REVIEW_COMPOSE,
            1);
    private final ResultAdmissionService.Composing composing = new ResultAdmissionService.Composing(
            RuntimeReviewTestData.job(),
            new ResultAdmissionService.AdmissionIdentity(UUID.randomUUID(), 7L, 1, fence.runId()),
            RUN_ENDS);
    private final ReviewComposeSandboxKind.Prepared prepared = new ReviewComposeSandboxKind.Prepared(
            composing, new ReviewCompositionClaim.Decision(Instant.EPOCH, null, false, null));

    {
        // The run's model wrote each call, unless a test says otherwise.
        when(transcript.useCall(eq(fence), any(), any(), any(), any())).thenReturn(true);
    }

    @Test
    void shouldRunNoToolCallThatTheRunsModelDidNotWrite() {
        when(kind.prepare(run)).thenReturn(prepared);
        var call = request(RUN_ENDS);
        when(transcript.useCall(fence, "ON_WORK", call.callId(), "publish_package", call.arguments()))
                .thenReturn(false);

        assertThatThrownBy(() -> controller.tool(run, "publish_package", call))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(sessions, never()).tool(any(), any(), any());
    }

    @Test
    void shouldAnswerTheStaleClaimWhenTheRunNoLongerHoldsItsLease() {
        when(kind.prepare(run)).thenThrow(new StaleRunException(fence));

        assertThatThrownBy(() -> controller.next(run, new CompositionController.NextRequest(List.of())))
                .isInstanceOf(StaleRunException.class);
        verifyNoInteractions(sessions, closing);
    }

    @Test
    void shouldAnswerTheStaleClaimWhenAWriteFindsTheAttemptMovedOn() {
        when(kind.prepare(run)).thenReturn(prepared);
        when(sessions.tool(eq(composing.job()), eq(composing.identity()), any()))
                .thenThrow(new ResultAdmissionService.StaleAttemptException());

        assertThatThrownBy(() -> controller.tool(run, "publish_package", request(RUN_ENDS)))
                .isInstanceOf(StaleRunException.class);
    }

    @Test
    void shouldAnswerNotFoundWhenARunOfAnotherKindCallsTheComposer() {
        var review = new SandboxRun(run.sandbox(), fence, AgentRunKind.REVIEW, 1);

        assertThatThrownBy(() -> controller.next(review, new CompositionController.NextRequest(List.of())))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verifyNoInteractions(kind, sessions, closing);
    }

    @Test
    void shouldAnswerGoneWithTheStopWhenTheInputsWereErased() {
        when(kind.prepare(run)).thenReturn(prepared);
        when(sessions.tool(eq(composing.job()), eq(composing.identity()), any()))
                .thenThrow(new ReviewCompositionContinuation.InputsUnavailableException("erased", true));

        assertThatThrownBy(() -> controller.tool(run, "check_package", request(RUN_ENDS)))
                .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.GONE);
                    assertThat(refused.getReason()).isEqualTo("INPUTS_ERASED");
                });
    }

    @Test
    void shouldGiveNoScopedPromptToAnOlderLoopAndRejectAnUnknownToolKey() {
        when(kind.prepare(run)).thenReturn(prepared);
        var session = ComposerConversations.privateSession("scope", "A private result.");
        when(sessions.next(composing.job(), composing.identity(), Set.of())).thenReturn(Optional.of(session));
        assertThatThrownBy(() -> controller.next(run, new CompositionController.NextRequest(List.of())))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verifyNoInteractions(transcript);
        var call = new CompositionController.ToolRequest(
                FeedbackDestination.CONVERSATION,
                "call-1",
                JsonNodeFactory.instance.objectNode(),
                null,
                RUN_ENDS,
                "unknown",
                "session");
        assertThatThrownBy(() -> controller.tool(run, "check_package", call))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(sessions, never()).tool(any(), any(), any());
    }

    @Test
    void shouldRefuseAValidSessionIdWithAnotherPersonsScopeBeforeConsumingTheCall() {
        when(kind.prepare(run)).thenReturn(prepared);
        String first = "a".repeat(64);
        String second = "b".repeat(64);
        String firstId = "1".repeat(64);
        String secondId = "2".repeat(64);
        when(transcript.issuedTo(fence, firstId, "CONVERSATION", first)).thenReturn(true);
        when(transcript.issuedTo(fence, secondId, "CONVERSATION", second)).thenReturn(true);
        var arguments = JsonNodeFactory.instance.objectNode();
        var mixed = new CompositionController.ToolRequest(
                FeedbackDestination.CONVERSATION, "call-1", arguments, null, RUN_ENDS, first, secondId);

        assertThatThrownBy(() -> controller.tool(run, "check_package", mixed))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(transcript).issuedTo(fence, secondId, "CONVERSATION", first);
        verify(transcript, never()).useCall(any(), any(), any(), any(), any());
        verifyNoInteractions(sessions);

        var accepted = new CompositionSessions.ToolResult("checked", false, null, null);
        when(sessions.tool(eq(composing.job()), eq(composing.identity()), any()))
                .thenReturn(accepted);
        for (var pair : Map.of(first, firstId, second, secondId).entrySet()) {
            var valid = new CompositionController.ToolRequest(
                    FeedbackDestination.CONVERSATION,
                    "call-1",
                    arguments,
                    null,
                    RUN_ENDS,
                    pair.getKey(),
                    pair.getValue());
            assertThat(controller.tool(run, "check_package", valid)).isSameAs(accepted);
            verify(transcript).useCall(fence, pair.getValue(), "call-1", "check_package", arguments);
        }
    }

    @Test
    void shouldKeepOneWorkDeadlineAndReserveTimeToClose() {
        when(kind.prepare(run)).thenReturn(prepared);
        when(sessions.next(composing.job(), composing.identity(), Set.of()))
                .thenReturn(Optional.of(new CompositionSessions.Unavailable(CompositionStop.INPUTS_GONE)));

        var first = controller.next(run, new CompositionController.NextRequest(List.of()));
        var second = controller.next(run, new CompositionController.NextRequest(List.of()));

        assertThat(first.getBody())
                .isNotNull()
                .extracting(CompositionController.NextAnswer::deadline)
                .isEqualTo(WORK_ENDS);
        assertThat(second.getBody()).isEqualTo(first.getBody());
    }

    @Test
    void shouldNeverLetAToolWaitPastTheRunsDeadline() {
        when(kind.prepare(run)).thenReturn(prepared);
        var calls = ArgumentCaptor.forClass(CompositionSessions.ToolCall.class);
        when(sessions.tool(eq(composing.job()), eq(composing.identity()), calls.capture()))
                .thenReturn(new CompositionSessions.ToolResult("ok", false, null, null));

        controller.tool(run, "publish_package", request(RUN_ENDS.plus(Duration.ofHours(1))));

        assertThat(calls.getValue().deadline()).isEqualTo(WORK_ENDS);
        assertThat(calls.getValue().name()).isEqualTo("publish_package");
    }

    @Test
    void shouldRefuseAStopThatOnlyTheServerObserves() {
        assertThatThrownBy(() -> new CompositionController.StopRequest("RETRIES_EXHAUSTED"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CompositionController.CloseRequest(
                        Map.of(FeedbackDestination.ON_WORK, CompositionStop.ROUTING_UNAVAILABLE)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new CompositionController.StopRequest("COMPLETE").reason()).isEqualTo("COMPLETE");
    }

    private static CompositionController.ToolRequest request(Instant deadline) {
        return new CompositionController.ToolRequest(
                FeedbackDestination.ON_WORK,
                "call-1",
                JsonNodeFactory.instance.objectNode(),
                null,
                deadline,
                null,
                null);
    }
}
