package de.tum.cit.aet.hephaestus.delivery.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.spi.ScmCommentReplySink;
import de.tum.cit.aet.hephaestus.delivery.spi.ScmCommentReplySink.Target;
import de.tum.cit.aet.hephaestus.delivery.spi.WorkDeliveryTarget;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

class ReviewCommandReplyAdapterTest extends BaseUnitTest {
    private final AgentActions actions = mock(AgentActions.class);
    private final ScmCommentReplySink sink = mock(ScmCommentReplySink.class);
    private final ActionAttempt.Fence fence = mock(ActionAttempt.Fence.class);
    private final ConnectionQueries.Activity connections = mock(ConnectionQueries.Activity.class);
    private final WorkDeliveryTarget targets = mock(WorkDeliveryTarget.class);
    private final ReviewCommandReplyAdapter adapter =
            new ReviewCommandReplyAdapter(actions, List.of(sink), connections, targets, JsonMapper.shared());

    @Test
    void shouldIdentifyTheNativeCommandAcrossRedeliveryAndRestore() {
        adapter.reply(IntegrationKind.GITHUB, "45", 2L, 3L, "repo#4", "First");
        adapter.reply(IntegrationKind.GITHUB, "45", 2L, 19L, "renamed#4", "Second");
        adapter.reply(IntegrationKind.GITHUB, "45", 7L, 3L, "repo#4", "Other workspace");
        adapter.reply(IntegrationKind.GITHUB, "46", 2L, 3L, "repo#4", "Other command");
        var requests = ArgumentCaptor.forClass(ActionRequest.class);
        verify(actions, times(4)).enqueue(requests.capture());
        var first = requests.getAllValues().getFirst();
        assertThat(first.kind()).isEqualTo(ActionKind.REVIEW_COMMAND_REPLY);
        assertThat(first.deliveryKey()).startsWith("reply:v1:");
        assertThat(requests.getAllValues().get(1).idempotencyKey()).isEqualTo(first.idempotencyKey());
        assertThat(requests.getAllValues())
                .extracting(ActionRequest::deliveryKey)
                .containsOnlyOnce(
                        requests.getAllValues().get(2).deliveryKey(),
                        requests.getAllValues().get(3).deliveryKey());
        assertThat(adapter.variants()).isNotNull();
        verifyNoInteractions(sink, fence);
    }

    @Test
    void shouldFindTheFirstPostAfterLosingItsReceipt() {
        var request = queue();
        var marker = DeliveryKeys.replyMarker(request.deliveryKey());
        var target = new Target("pr", null, true, null);
        when(sink.read(2L, "repo#4", "45", marker)).thenReturn(target, new Target("pr", null, true, "comment"));
        when(fence.beginWrite()).thenReturn(true);
        when(sink.reply(2L, 3L, target, "Answer", marker)).thenThrow(new IllegalStateException("lost receipt"));
        assertThatThrownBy(() -> adapter.execute(attempt(request, false))).isInstanceOf(IllegalStateException.class);
        assertThat(adapter.execute(attempt(request, true))).isEqualTo(new ActionResult.Done("comment"));
        verify(fence).beginWrite();
        verify(sink).reply(2L, 3L, target, "Answer", marker);
    }

    @Test
    void shouldNeverWriteOnAnIncompleteReadOrWithoutTheOriginalCommand() {
        var request = queue();
        when(sink.read(2L, "repo#4", "45", DeliveryKeys.replyMarker(request.deliveryKey())))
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
        when(sink.read(2L, "repo#4", "45", DeliveryKeys.replyMarker(request.deliveryKey())))
                .thenReturn(new Target("pr", null, true, null));
        assertThat(adapter.execute(attempt(request, false))).isEqualTo(new ActionResult.Abandoned());
    }

    @Test
    void shouldOnlyReadTheProviderDuringRestore() {
        var request = queue();
        var check = new ActionCheck(
                UUID.randomUUID(),
                2L,
                request.kind(),
                request.idempotencyKey(),
                request.deliveryKey(),
                request.payload(),
                null,
                null,
                Instant.EPOCH);
        when(sink.read(2L, "repo#4", "45", DeliveryKeys.replyMarker(request.deliveryKey())))
                .thenReturn(new Target("pr", null, true, "receipt"))
                .thenReturn(new Target("pr", null, true, null));

        assertThat(adapter.check(check)).isEqualTo(new CheckResult.Found("receipt"));
        assertThat(adapter.check(check)).isEqualTo(new CheckResult.Absent());
        var missing = new ReviewCommandReplyAdapter(actions, List.of(), connections, targets, JsonMapper.shared());
        assertThat(missing.check(check)).isEqualTo(new CheckResult.Unknown());
        assertThat(missing.execute(attempt(request, false)))
                .isEqualTo(new ActionResult.Failed(ActionStopReason.NOT_CONFIGURED));
        verifyNoInteractions(fence);
    }

    @Test
    void shouldStopWhenSilentModeBlocksTheWrite() {
        var request = queue();
        String marker = DeliveryKeys.replyMarker(request.deliveryKey());
        var target = new Target("pr", null, true, null);
        when(sink.read(2L, "repo#4", "45", marker)).thenReturn(target);
        when(fence.beginWrite()).thenReturn(true);
        when(sink.reply(2L, 3L, target, "Answer", marker)).thenThrow(new OutboundEgressSuppressedException("reply"));

        assertThat(adapter.execute(attempt(request, false)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.SILENCED));
    }

    @ParameterizedTest
    @CsvSource({"true, true, true", "true, false, false", "false, true, false"})
    void shouldAnswerOnlyThroughTheQueuedConnectionOnWorkThatIsStillRead(
            boolean connected, boolean monitored, boolean current) {
        when(connections.findActiveId(2L, IntegrationKind.GITHUB))
                .thenReturn(Optional.of(8L))
                .thenReturn(Optional.of(9L));
        var request = queue();
        when(connections.holdForActivity(2L, 8L)).thenReturn(connected);
        // A new connection of the same kind does not stand in for the one that brought the command.
        when(connections.holdForActivity(2L, 9L)).thenReturn(true);
        when(targets.find(2L, 3L)).thenReturn(monitored ? Optional.of("github:1#4") : Optional.empty());

        assertThat(adapter.sourceIsCurrent(2L, request.payload(), false)).isEqualTo(current);
        assertThat(adapter.sourceIsCurrent(2L, request.payload(), true))
                .as("a second write asks again")
                .isEqualTo(current);
    }

    @Test
    void shouldAskTheActiveConnectionForAnAnswerThatWasQueuedWithoutOne() {
        when(connections.findActiveId(2L, IntegrationKind.GITHUB)).thenReturn(Optional.empty());
        var request = queue();
        when(targets.find(2L, 3L)).thenReturn(Optional.of("github:1#4"));
        assertThat(adapter.sourceIsCurrent(2L, request.payload(), false)).isFalse();

        when(connections.findActiveId(2L, IntegrationKind.GITHUB)).thenReturn(Optional.of(9L));
        when(connections.holdForActivity(2L, 9L)).thenReturn(true);
        assertThat(adapter.sourceIsCurrent(2L, request.payload(), false)).isTrue();
    }

    private ActionRequest queue() {
        when(sink.kind()).thenReturn(IntegrationKind.GITHUB);
        adapter.reply(IntegrationKind.GITHUB, "45", 2L, 3L, "repo#4", "Answer");
        var request = ArgumentCaptor.forClass(ActionRequest.class);
        verify(actions).enqueue(request.capture());
        return request.getValue();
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
                null,
                fence,
                null);
    }
}
