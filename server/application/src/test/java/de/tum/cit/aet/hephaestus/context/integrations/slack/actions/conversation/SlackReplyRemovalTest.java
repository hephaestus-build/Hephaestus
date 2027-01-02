package de.tum.cit.aet.hephaestus.context.integrations.slack.actions.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.actions.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionResult;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionRevisions;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.actions.outbox.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.context.actions.outbox.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelActivation;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSwitchFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureReplyRecord;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion.Outcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The removal of a reply runs through the adapter of the replies, because it is a wish on the row of the reply. */
class SlackReplyRemovalTest extends BaseUnitTest {
    private static final long WORKSPACE = 7L;
    private static final UUID QUESTION = UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e");
    private static final String KEY = "slack:v1:" + "a".repeat(40);
    private static final String TS = "1798098000.000100";
    private static final String FROZEN = "slack:T1/D9/" + TS + "?question=" + QUESTION + "&dm=unrecorded";
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final SlackReplyDeletion port = mock(SlackReplyDeletion.class);
    private final SlackMessageService client = mock(SlackMessageService.class);
    private final ErasureReplyRecord erasures = mock(ErasureReplyRecord.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private SlackMessageAdapter adapter(Map<String, Object> slack) {
        var beans = new StaticListableBeanFactory(slack);
        var replies = new SlackReplyRemovals(mock(ActionRevisions.class), mapper);
        return new SlackMessageContent(
                        mock(SlackNoticeContent.class),
                        beans.getBeanProvider(SlackMessageService.class),
                        replies,
                        mapper,
                        mock(Workspaces.class),
                        EgressGuards.open(),
                        new SlackReplyRemoval(beans.getBeanProvider(SlackReplyDeletion.class), erasures, meters),
                        mock(SlackChannelActivation.class),
                        List.of(MentoringSwitchFixtures.allOn()),
                        mock(MessageTeams.class))
                .adapter(SlackMessageAdapter.REMOVE);
    }

    private SlackMessageAdapter adapter() {
        return adapter(Map.of("deletion", port, "slack", client));
    }

    private JsonNode erased() {
        return mapper.valueToTree(new SlackReplyRemovals.Payload(FROZEN));
    }

    private ActionResult attempt(SlackMessageAdapter adapter, JsonNode payload, int number) {
        return adapter.execute(new ActionAttempt(
                UUID.randomUUID(),
                WORKSPACE,
                SlackMessageAdapter.REMOVE,
                SlackReplyRemovals.replyKey(QUESTION),
                KEY,
                payload,
                number,
                1L,
                false,
                true,
                null,
                proof -> true,
                null));
    }

    @Test
    void shouldStillDeleteTheReplyWhileTheWorkspaceIsNotActive() {
        assertThat(adapter().whileInactive(SlackReplyRemovals.replyKey(QUESTION), erased()))
                .isEqualTo(InactiveWorkspace.ADAPTER_DECIDES);
    }

    private static Stream<Arguments> erasureAnswers() {
        var gone = new ActionResult.Done(null);
        var hidden = new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED);
        var refused = new ActionResult.Failed(ActionStopReason.REJECTED);
        var later = new ActionResult.Retry(Duration.ofMinutes(2));
        return Stream.of(
                Arguments.of(new Outcome.Deleted(), gone, "deleted", null),
                Arguments.of(new Outcome.AlreadyGone(), gone, "already_gone", null),
                // The app may only have lost sight of the DM, or the reply is in an earlier one.
                Arguments.of(
                        new Outcome.NotDeletable("channel_not_found"),
                        hidden,
                        "not_confirmed_gone",
                        "channel_not_found"),
                Arguments.of(
                        new Outcome.NotDeletable("message_not_found"),
                        hidden,
                        "not_confirmed_gone",
                        "message_not_found"),
                Arguments.of(new Outcome.NotDeletable("token_revoked"), refused, "not_deletable", "token_revoked"),
                Arguments.of(new Outcome.NotDeletable("some_new_slack_error"), refused, "not_deletable", "other"),
                // The connection may come back while the erasure waits.
                Arguments.of(
                        new Outcome.NotDeletable("no_active_slack_connection"),
                        later,
                        "transient",
                        "no_active_slack_connection"),
                Arguments.of(
                        new Outcome.NotDeletable("credential_unreadable"), later, "transient", "credential_unreadable"),
                Arguments.of(new Outcome.Transient("restore_hold", null), later, "transient", "restore_hold"),
                Arguments.of(
                        new Outcome.Transient("ratelimited", Duration.ofSeconds(90)),
                        new ActionResult.NotWritten(Duration.ofSeconds(90)),
                        "transient",
                        "ratelimited"));
    }

    @ParameterizedTest
    @MethodSource("erasureAnswers")
    void shouldTellTheErasureWhatSlackAnswered(
            Outcome outcome, ActionResult expected, String counted, @Nullable String code) {
        when(port.delete(eq(WORKSPACE), eq(FROZEN), any())).thenReturn(outcome);

        assertThat(attempt(adapter(), erased(), 3)).isEqualTo(expected);
        if (code == null) verifyNoInteractions(erasures);
        else verify(erasures).note(WORKSPACE, QUESTION, code);
        assertThat(meters.get(SlackReplyRemoval.ERASED_REPLY_DELETES)
                        .tag("outcome", counted)
                        .tag("code", code == null ? "none" : code)
                        .counter()
                        .count())
                .isOne();
    }

    @Test
    void shouldLeaveTheRemovalOfAnErasureToTheHolderThatTheFenceNames() {
        when(port.delete(eq(WORKSPACE), eq(FROZEN), any())).thenReturn(new Outcome.Transient("not_admitted", null));

        assertThat(attempt(adapter(), erased(), 1)).isEqualTo(new ActionResult.Abandoned());
        verifyNoInteractions(erasures);
    }

    /** Slack was turned off on this server after the erasure froze the reply. */
    @Test
    void shouldTellTheErasureThatSlackIsOffOnThisServer() {
        assertThat(attempt(adapter(Map.of()), erased(), 1))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.NOT_CONFIGURED));
        verify(erasures).note(WORKSPACE, QUESTION, "not_configured");
    }

    @Test
    void shouldAskTheFenceJustBeforeAnErasedReplyLeaves() {
        when(port.delete(eq(WORKSPACE), eq(FROZEN), any()))
                .thenAnswer(
                        invocation -> invocation.<BooleanSupplier>getArgument(2).getAsBoolean()
                                ? new Outcome.Deleted()
                                : new Outcome.Transient("not_admitted", null));

        assertThat(attempt(adapter(), erased(), 1)).isEqualTo(new ActionResult.Done(null));
    }

    /** Nothing takes an erasure back, also not a connection that is newer than the question. */
    @Test
    void shouldEraseThroughAnyConnection() {
        assertThat(adapter().sourceIsCurrent(WORKSPACE, erased(), false)).isTrue();
    }
}
