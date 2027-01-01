package de.tum.cit.aet.hephaestus.context.commands.adapter;

import static de.tum.cit.aet.hephaestus.context.commands.adapter.ReviewCommandReplyFixture.message;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionCheck;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionRequest;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.action.CheckResult;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.contract.Message;
import de.tum.cit.aet.hephaestus.context.commands.contract.MessageOwner;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmCommentFormatter;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.WorkMarkerReader.ReadFailure;
import de.tum.cit.aet.hephaestus.context.commands.spi.RequestAnswerText;
import de.tum.cit.aet.hephaestus.context.commands.spi.ScmCommentReplySink;
import de.tum.cit.aet.hephaestus.context.commands.spi.ScmCommentReplySink.ForeignAnswerException;
import de.tum.cit.aet.hephaestus.context.commands.spi.ScmCommentReplySink.Target;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.graphql.GraphQlRequest;
import org.springframework.graphql.client.GraphQlTransportException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class ReviewCommandReplyAdapterTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");
    private static final Message.Place PLACE = new Message.Place("GITHUB", 8L, 3L, "repo#4", "45");
    private final AgentActions actions = mock(AgentActions.class);
    private final ScmCommentReplySink sink = mock(ScmCommentReplySink.class);
    private final ActionAttempt.Fence fence = mock(ActionAttempt.Fence.class);
    private final ActiveConnections connections = mock(ActiveConnections.class);
    private final ConnectionLocks locks = mock(ConnectionLocks.class);
    private final MessageOwner owner = mock(MessageOwner.class);
    private final ReviewCommandReplyAdapter adapter = adapter(List.of(sink), ScmFeedbackFixtures.formatter());

    private ReviewCommandReplyAdapter adapter(List<ScmCommentReplySink> sinks, RequestAnswerText answerText) {
        return new ReviewCommandReplyAdapter(
                actions,
                sinks,
                connections,
                locks,
                owner,
                answerText,
                JsonMapper.shared(),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static String body(String marker) {
        return ScmFeedbackFixtures.formatter().requestAnswer(2L, 3L, "Answer") + "\n" + marker;
    }

    @Test
    void shouldIdentifyTheNativeCommandAcrossRedeliveryAndRestore() {
        adapter.want(message("45", 2L, 3L, "repo#4", "First"));
        adapter.want(message("45", 2L, 19L, "renamed#4", "Second"));
        adapter.want(message("45", 7L, 3L, "repo#4", "Other workspace"));
        adapter.want(message("46", 2L, 3L, "repo#4", "Other command"));
        var requests = ArgumentCaptor.forClass(ActionRequest.class);
        verify(actions, times(4)).enqueue(requests.capture());
        var first = requests.getAllValues().getFirst();
        assertThat(first.kind()).isEqualTo(ReviewCommandReplyAdapter.KIND);
        assertThat(first.deliveryKey()).startsWith("reply:v1:");
        assertThat(first.idempotencyKey()).isEqualTo("review-command:2:GITHUB:45");
        assertThat(requests.getAllValues().get(1).idempotencyKey()).isEqualTo(first.idempotencyKey());
        assertThat(requests.getAllValues())
                .extracting(ActionRequest::deliveryKey)
                .containsOnlyOnce(
                        requests.getAllValues().get(2).deliveryKey(),
                        requests.getAllValues().get(3).deliveryKey());
        assertThat(first.payload().path("provider").asString()).isEqualTo("GITHUB");
        verifyNoInteractions(sink, fence);
    }

    @Test
    void shouldFindTheFirstPostAfterLosingItsReceipt() {
        var request = queue();
        var marker = DeliveryKeys.replyMarker(request.deliveryKey());
        var target = new Target("pr", null, true, null);
        when(sink.read(2L, 8L, ConnectionPurpose.WORK, "repo#4", "45", marker)).thenReturn(target);
        when(sink.read(2L, 8L, ConnectionPurpose.STARTED_WRITE, "repo#4", "45", marker))
                .thenReturn(new Target("pr", null, true, "comment"));
        when(fence.beginWrite()).thenReturn(true);
        var body = body(marker);
        when(sink.reply(2L, 8L, target, body)).thenThrow(new IllegalStateException("lost receipt"));
        assertThatThrownBy(() -> adapter.execute(attempt(request, false))).isInstanceOf(IllegalStateException.class);
        assertThat(adapter.execute(attempt(request, true))).isEqualTo(new ActionResult.Done("comment"));
        verify(fence).beginWrite();
        verify(sink).reply(2L, 8L, target, body);
    }

    @Test
    void shouldAnswerInPlainTextWithALinkAndItsMarker() {
        var request = queue("Nothing changed. Ask @someone");
        var marker = DeliveryKeys.replyMarker(request.deliveryKey());
        when(sink.read(2L, 8L, ConnectionPurpose.WORK, "repo#4", "45", marker))
                .thenReturn(new Target("pr", null, true, null));
        when(fence.beginWrite()).thenReturn(true);
        when(sink.reply(anyLong(), anyLong(), any(), any())).thenReturn("comment");

        assertThat(adapter.execute(attempt(request, false))).isEqualTo(new ActionResult.Done("comment"));

        var body = ArgumentCaptor.forClass(String.class);
        verify(sink).reply(eq(2L), eq(8L), any(), body.capture());
        assertThat(body.getValue())
                .startsWith("Nothing changed.")
                // Posted text: a name never notifies anyone.
                .contains("`@someone`")
                .contains("/feedback/3")
                .endsWith(ScmCommentFormatter.REQUEST_ANSWER_MARKER + "\n" + marker);
    }

    /** An answer that was never sent must not count as one that may exist. */
    @Test
    void shouldStartNoWriteWhenTheTextCannotBeBuilt() {
        var request = queue();
        when(sink.read(2L, 8L, ConnectionPurpose.WORK, "repo#4", "45", DeliveryKeys.replyMarker(request.deliveryKey())))
                .thenReturn(new Target("pr", null, true, null));
        var answerText = mock(RequestAnswerText.class);
        when(answerText.requestAnswer(2L, 3L, "Answer")).thenThrow(new IllegalStateException("no workspace"));

        assertThatThrownBy(() -> adapter(List.of(sink), answerText).execute(attempt(request, false)))
                .hasMessage("no workspace");
        verifyNoInteractions(fence);
        verify(sink, never()).reply(anyLong(), anyLong(), any(), any());
    }

    /** Somebody can delete the answer, also together with the command, before the next attempt reads. */
    @Test
    void shouldOnlyReadAgainWhenTheAnswerOfAnEarlierWriteIsNotFound() {
        var request = queue();
        when(sink.read(
                        2L,
                        8L,
                        ConnectionPurpose.STARTED_WRITE,
                        "repo#4",
                        "45",
                        DeliveryKeys.replyMarker(request.deliveryKey())))
                .thenReturn(new Target("pr", null, true, null))
                .thenReturn(new Target("pr", null, false, null));

        assertThat(adapter.execute(attempt(request, true))).isInstanceOf(ActionResult.Reread.class);
        assertThat(adapter.execute(attempt(request, true))).isInstanceOf(ActionResult.Reread.class);
        verifyNoInteractions(fence);
    }

    @Test
    void shouldNeverWriteOnAnIncompleteReadOrWithoutTheOriginalCommand() {
        var request = queue();
        when(sink.read(2L, 8L, ConnectionPurpose.WORK, "repo#4", "45", DeliveryKeys.replyMarker(request.deliveryKey())))
                .thenThrow(new IllegalStateException("partial"))
                .thenReturn(new Target("pr", null, false, null));
        assertThatThrownBy(() -> adapter.execute(attempt(request, false))).isInstanceOf(IllegalStateException.class);
        assertThat(adapter.execute(attempt(request, false)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
        verifyNoInteractions(fence);
    }

    @Test
    void shouldAbandonTheWriteWhenTheLeaseHasGone() {
        var request = queue();
        when(sink.read(2L, 8L, ConnectionPurpose.WORK, "repo#4", "45", DeliveryKeys.replyMarker(request.deliveryKey())))
                .thenReturn(new Target("pr", null, true, null));
        assertThat(adapter.execute(attempt(request, false))).isEqualTo(new ActionResult.Abandoned());
    }

    @Test
    void shouldOnlyReadTheProviderDuringRestore() {
        var request = queue();
        var check = check(request);
        when(sink.read(2L, 8L, ConnectionPurpose.WORK, "repo#4", "45", DeliveryKeys.replyMarker(request.deliveryKey())))
                .thenReturn(new Target("pr", null, true, "receipt"))
                .thenReturn(new Target("pr", null, true, null));

        assertThat(adapter.check(check)).isEqualTo(new CheckResult.Found("receipt"));
        assertThat(adapter.check(check)).isEqualTo(new CheckResult.Absent());
        var missing = adapter(List.of(), ScmFeedbackFixtures.formatter());
        assertThat(missing.check(check)).isEqualTo(new CheckResult.Unknown());
        assertThat(missing.execute(attempt(request, false)))
                .isEqualTo(new ActionResult.Failed(ActionStopReason.NOT_CONFIGURED));
        verifyNoInteractions(fence);
    }

    /** An answer of an account that the connection no longer uses. A check that repeats would hold every send. */
    @Test
    void shouldEndTheRestoreCheckWhenOnlyAnotherAccountPostedTheAnswer() {
        var request = queue();
        var check = check(request);
        when(sink.read(2L, 8L, ConnectionPurpose.WORK, "repo#4", "45", DeliveryKeys.replyMarker(request.deliveryKey())))
                .thenThrow(new ForeignAnswerException())
                .thenThrow(new ReadFailure("incomplete-page"));

        assertThat(adapter.check(check)).isEqualTo(new CheckResult.Unprovable("foreign-marker"));
        assertThatThrownBy(() -> adapter.check(check)).hasMessage("incomplete-page");
    }

    @Test
    void shouldStopWhenSilentModeBlocksTheWrite() {
        var request = queue();
        String marker = DeliveryKeys.replyMarker(request.deliveryKey());
        var target = new Target("pr", null, true, null);
        when(sink.read(2L, 8L, ConnectionPurpose.WORK, "repo#4", "45", marker)).thenReturn(target);
        when(fence.beginWrite()).thenReturn(true);
        when(sink.reply(2L, 8L, target, body(marker))).thenThrow(new OutboundEgressSuppressedException("reply"));

        assertThat(adapter.execute(attempt(request, false)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.SILENCED));
    }

    @Test
    void shouldWaitWithoutAnAttemptWhileTheProviderLimitsTheCalls() {
        var request = queue();
        String marker = DeliveryKeys.replyMarker(request.deliveryKey());
        var target = new Target("pr", null, true, null);
        when(sink.read(2L, 8L, ConnectionPurpose.WORK, "repo#4", "45", marker))
                .thenThrow(limited(NOW.plusSeconds(90)))
                .thenReturn(target);
        when(fence.beginWrite()).thenReturn(true);
        when(sink.reply(2L, 8L, target, body(marker))).thenThrow(limited(NOW.minusSeconds(1)));

        assertThat(adapter.execute(attempt(request, false)))
                .isEqualTo(new ActionResult.NotWritten(Duration.ofSeconds(90)));
        assertThat(adapter.execute(attempt(request, false)))
                .as("a limit that ended meanwhile")
                .isEqualTo(new ActionResult.NotWritten(Duration.ofSeconds(1)));
    }

    /** The readback of an earlier write spends its attempt, so the executor decides. */
    @Test
    void shouldKeepAnEarlierWriteOpenWhileTheProviderLimitsTheRead() {
        var request = queue();
        when(sink.read(
                        2L,
                        8L,
                        ConnectionPurpose.STARTED_WRITE,
                        "repo#4",
                        "45",
                        DeliveryKeys.replyMarker(request.deliveryKey())))
                .thenThrow(limited(NOW.plusSeconds(90)));

        assertThatThrownBy(() -> adapter.execute(attempt(request, true))).isInstanceOf(GraphQlTransportException.class);
    }

    /** As the GraphQL client reports it. */
    private static GraphQlTransportException limited(Instant until) {
        return new GraphQlTransportException(
                "fixture limit", new ProviderReply.ThrottleException(until), mock(GraphQlRequest.class));
    }

    @ParameterizedTest
    @CsvSource({"true, true, true", "true, false, false", "false, true, false"})
    void shouldAnswerOnlyThroughTheQueuedConnectionOnWorkThatIsStillRead(
            boolean connected, boolean monitored, boolean current) {
        var request = queue();
        when(locks.shareActive(2L, 8L)).thenReturn(connected);
        // A new connection of the same kind does not stand in for the one that brought the command.
        when(locks.shareActive(2L, 9L)).thenReturn(true);
        when(owner.mayGo(2L, PLACE)).thenReturn(monitored);

        assertThat(adapter.sourceIsCurrent(2L, request.payload(), false)).isEqualTo(current);
        assertThat(adapter.sourceIsCurrent(2L, request.payload(), true))
                .as("a second write asks again")
                .isEqualTo(current);
    }

    @Test
    void shouldPauseTheAnswerOnlyWhileItsConnectionIsSuspended() {
        var request = queue();
        var original = mock(ActiveConnection.class);
        when(connections.findActive(2L, 8L)).thenReturn(Optional.of(original));
        when(original.has(ConnectionProblemType.PROVIDER_SUSPENDED)).thenReturn(true, false);

        assertThat(adapter.toolPaused(2L, request.payload())).isTrue();
        assertThat(adapter.toolPaused(2L, request.payload())).isFalse();
    }

    @Test
    void shouldWithdrawAnUnsentReplyOnlyWhenItsConnectionHasGone() {
        var request = queue();
        var ended = new ConnectionEndedException(2L);
        when(sink.read(2L, 8L, ConnectionPurpose.WORK, "repo#4", "45", DeliveryKeys.replyMarker(request.deliveryKey())))
                .thenThrow(ended);
        when(connections.findActive(2L, 8L))
                .thenReturn(Optional.of(mock(ActiveConnection.class)))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> adapter.execute(attempt(request, false))).isSameAs(ended);
        assertThat(adapter.execute(attempt(request, false)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
        verifyNoInteractions(fence);
    }

    @Test
    void shouldRefuseToGuessTheConnectionOfAnOlderAnswer() {
        var request = queue();
        ((ObjectNode) request.payload()).remove("connectionId");
        assertThat(adapter.sourceIsCurrent(2L, request.payload(), false)).isFalse();
        assertThat(adapter.check(check(request))).isEqualTo(new CheckResult.Unknown());
        assertThat(adapter.execute(attempt(request, true)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.NOT_CONFIGURED));
        verifyNoInteractions(owner, locks, connections, fence);
        verify(sink, never()).read(anyLong(), anyLong(), any(), any(), any(), any());
    }

    private ActionRequest queue() {
        return queue("Answer");
    }

    private ActionRequest queue(String text) {
        when(sink.kind()).thenReturn(IntegrationKind.GITHUB);
        adapter.want(message("45", 2L, 3L, "repo#4", text));
        var request = ArgumentCaptor.forClass(ActionRequest.class);
        verify(actions).enqueue(request.capture());
        return request.getValue();
    }

    private static ActionCheck check(ActionRequest request) {
        return new ActionCheck(
                UUID.randomUUID(),
                2L,
                request.kind(),
                request.idempotencyKey(),
                request.deliveryKey(),
                request.payload(),
                null,
                null,
                Instant.EPOCH,
                false);
    }

    private ActionAttempt attempt(ActionRequest request, boolean started) {
        return new ActionAttempt(
                UUID.randomUUID(),
                request.workspaceId(),
                request.kind(),
                request.idempotencyKey(),
                request.deliveryKey(),
                request.payload(),
                started ? 2 : 1,
                1,
                started,
                false,
                null,
                fence,
                null);
    }
}
