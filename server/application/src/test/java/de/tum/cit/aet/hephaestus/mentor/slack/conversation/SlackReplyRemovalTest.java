package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion.Outcome;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys.SlackKind;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys.SlackPayload;
import de.tum.cit.aet.hephaestus.delivery.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.delivery.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackMessages;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies.Removal;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService.History;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService.Matches;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.ModelLinkHosts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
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
    private static final String LATER = "1798098001.000200";
    /** Two hours after {@link #TS}. */
    private static final Instant DELETED = Instant.parse("2026-12-24T09:40:00.123456Z");

    private static final Duration BACKOFF = Duration.ofSeconds(30);

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final ConnectionQueries connections = mock(ConnectionQueries.class);
    private final SlackReplyDeletion port = mock(SlackReplyDeletion.class);
    private final SlackMessageService client = mock(SlackMessageService.class);

    private SlackPostAdapter adapter(Map<String, Object> slack) {
        var beans = new StaticListableBeanFactory(slack);
        var replies = mock(ConversationSlackReplies.class);
        when(replies.payload(any()))
                .thenAnswer(invocation -> mapper.treeToValue(
                        invocation.<JsonNode>getArgument(0), ConversationSlackReplies.Payload.class));
        return new SlackPostAdapter(
                beans.getBeanProvider(SlackMessageService.class),
                replies,
                mock(ConversationSlackMessages.class),
                mock(ConversationTurnCompletion.class),
                mock(ModelLinkHosts.class),
                mapper,
                mock(WorkspaceSummaryQuery.class),
                EgressGuards.open(),
                new SlackReplyRemoval(
                        beans.getBeanProvider(SlackReplyDeletion.class),
                        beans.getBeanProvider(SlackMessageService.class),
                        connections));
    }

    private SlackPostAdapter adapter() {
        return adapter(Map.of("deletion", port, "slack", client));
    }

    private JsonNode payload(@Nullable String ts) {
        return mapper.valueToTree(new ConversationSlackReplies.Payload(
                QUESTION, null, null, new Removal("T1", "D9", "90.1", "100.1", ts, DELETED)));
    }

    private ActionResult attempt(SlackPostAdapter adapter, @Nullable String ts) {
        return adapter.execute(new ActionAttempt(
                UUID.randomUUID(),
                WORKSPACE,
                ActionKind.SLACK_POST,
                ConversationSlackReplies.replyKey(QUESTION),
                KEY,
                payload(ts),
                1,
                1L,
                false,
                true,
                null,
                proof -> true,
                null));
    }

    private void slackAnswers(String ts, Outcome outcome) {
        when(port.delete(eq(WORKSPACE), eq("slack:T1/D9/" + ts + "?question=" + QUESTION), any()))
                .thenReturn(outcome);
    }

    private static Stream<Arguments> answers() {
        return Stream.of(
                Arguments.of(new Outcome.Deleted(), new ActionResult.Done(null)),
                Arguments.of(new Outcome.AlreadyGone(), new ActionResult.Done(null)),
                Arguments.of(
                        new Outcome.NotDeletable("cant_delete_message"),
                        new ActionResult.Failed(ActionStopReason.REJECTED)),
                Arguments.of(
                        new Outcome.NotDeletable("no_active_slack_connection"),
                        new ActionResult.Cancelled(ActionStopReason.RECIPIENT_UNAVAILABLE)),
                Arguments.of(new Outcome.NotDeletable("credential_unreadable"), new ActionResult.Retry(BACKOFF)),
                Arguments.of(new Outcome.Transient("silent_mode_engaged", null), new ActionResult.Retry(BACKOFF)),
                Arguments.of(
                        new Outcome.Transient("ratelimited", Duration.ofSeconds(90)),
                        new ActionResult.NotWritten(Duration.ofSeconds(90))),
                Arguments.of(new Outcome.Transient("not_admitted", null), new ActionResult.Abandoned()));
    }

    @ParameterizedTest
    @MethodSource("answers")
    void shouldEndTheDeleteByTheAnswerOfSlack(Outcome outcome, ActionResult expected) {
        slackAnswers(TS, outcome);

        assertThat(attempt(adapter(), TS)).isEqualTo(expected);
    }

    /** What the DM shows when nobody knows the timestamp of the reply. */
    private static Stream<Arguments> histories() {
        return Stream.of(
                Arguments.of("found", new Matches(List.of(TS), false), new ActionResult.Done(null)),
                Arguments.of("found, not complete", new Matches(List.of(TS), true), new ActionResult.Retry(BACKOFF)),
                Arguments.of("complete, nothing found", new Matches(List.of(), false), new ActionResult.Done(null)),
                Arguments.of("not complete", new Matches(List.of(), true), new ActionResult.Retry(BACKOFF)),
                Arguments.of(
                        "found twice, the second delete refused",
                        new Matches(List.of(TS, LATER), false),
                        new ActionResult.Failed(ActionStopReason.REJECTED)),
                Arguments.of(
                        "posted more than a day before the delete",
                        new Matches(List.of("1798000000.000100"), false),
                        new ActionResult.Cancelled(ActionStopReason.WITHDRAWN)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("histories")
    void shouldLookForAReplyWhoseTimestampNobodyKnows(String name, Matches matches, ActionResult expected) {
        when(client.readOwnMessages(
                        eq(new History(WORKSPACE, "T1", "D9", "90.1", "100.1")),
                        eq(ConnectionPurpose.PERSON_ERASURE),
                        any()))
                .thenAnswer(invocation -> {
                    Predicate<Message> isTheReply = invocation.getArgument(2);
                    assertThat(isTheReply)
                            .accepts(reply(KEY))
                            .rejects(reply("slack:v1:" + "b".repeat(40)), new Message());
                    return matches;
                });
        slackAnswers(TS, new Outcome.Deleted());
        slackAnswers(LATER, new Outcome.NotDeletable("cant_delete_message"));

        assertThat(attempt(adapter(), null)).isEqualTo(expected);
    }

    private static Message reply(String key) {
        var message = new Message();
        message.setMetadata(
                SlackConversationPosts.metadata(new SlackPayload(SlackKind.ANSWER, key, List.of(TS), null)));
        return message;
    }

    private static Stream<Arguments> unreadable() {
        return Stream.of(
                Arguments.of(
                        new SlackSendException(WORKSPACE, "D9", "no_active_slack_connection"),
                        new ActionResult.Cancelled(ActionStopReason.RECIPIENT_UNAVAILABLE)),
                Arguments.of(
                        new SlackSendException(WORKSPACE, "D9", "ratelimited", 90_000),
                        new ActionResult.Retry(Duration.ofSeconds(90))),
                Arguments.of(
                        new SlackSendException(WORKSPACE, "D9", "channel_not_found"), new ActionResult.Retry(BACKOFF)));
    }

    @ParameterizedTest
    @MethodSource("unreadable")
    void shouldNotTakeAReplyForGoneWhenTheHistoryCannotBeRead(SlackSendException failure, ActionResult expected) {
        when(client.readOwnMessages(any(), any(), any())).thenThrow(failure);

        assertThat(attempt(adapter(), null)).isEqualTo(expected);
    }

    @Test
    void shouldCancelTheDeleteWhenSlackIsOffOnThisServer() {
        assertThat(attempt(adapter(Map.of()), TS))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.NOT_CONFIGURED));
    }

    /** Also after an earlier attempt started a delete: a new connection can come between two attempts. */
    @ParameterizedTest(name = "active {0} seconds after the delete of the question, started {1}")
    @CsvSource({"-1, false, true", "0, false, true", "1, false, false", "1, true, false"})
    void shouldDeleteOnlyThroughAConnectionThatWasActiveAtTheDeleteOfTheQuestion(
            int seconds, boolean started, boolean current) {
        when(connections.activeSince(WORKSPACE, IntegrationKind.SLACK))
                .thenReturn(Optional.of(DELETED.plusSeconds(seconds)));

        assertThat(adapter().sourceIsCurrent(WORKSPACE, payload(TS), started)).isEqualTo(current);
    }

    @Test
    void shouldStillDeleteTheReplyWhileTheWorkspaceIsNotActive() {
        assertThat(adapter().whileInactive(ConversationSlackReplies.replyKey(QUESTION), payload(TS)))
                .isEqualTo(InactiveWorkspace.ADAPTER_DECIDES);
    }
}
