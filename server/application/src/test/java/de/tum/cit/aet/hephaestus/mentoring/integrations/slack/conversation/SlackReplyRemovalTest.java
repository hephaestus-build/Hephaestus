package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyRecord;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion.Outcome;
import de.tum.cit.aet.hephaestus.actions.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.actions.action.ActionResult;
import de.tum.cit.aet.hephaestus.actions.action.ActionRevisions;
import de.tum.cit.aet.hephaestus.actions.action.ActionState;
import de.tum.cit.aet.hephaestus.actions.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys.SlackKind;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys.SlackPayload;
import de.tum.cit.aet.hephaestus.actions.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.actions.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.SlackChannelActivation;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackReplyRemovals.Removal;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService.History;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService.Matches;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.mentoring.metrics.ConversationMetrics;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The removal of a reply runs through the adapter of the replies, because it is a wish on the row of the reply. */
class SlackReplyRemovalTest extends BaseUnitTest {
    private static final long WORKSPACE = 7L;
    private static final UUID QUESTION = UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e");
    private static final String KEY = "slack:v1:" + "a".repeat(40);
    private static final String ANSWER_KEY = "slack:v1:" + "b".repeat(40);
    private static final String TS = "1798098000.000100";
    private static final String LATER = "1798098001.000200";
    private static final String FROZEN = "slack:T1/D9/" + TS + "?question=" + QUESTION + "&dm=unrecorded";
    /** Two hours after {@link #TS}. */
    private static final Instant DELETED = Instant.parse("2026-12-24T09:40:00.123456Z");

    private static final Duration BACKOFF = Duration.ofSeconds(30);

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final MessageTeams teams = mock(MessageTeams.class);
    private final SlackReplyDeletion port = mock(SlackReplyDeletion.class);
    private final SlackMessageService client = mock(SlackMessageService.class);
    private final ErasureReplyRecord erasures = mock(ErasureReplyRecord.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private SlackMessageAdapter adapter(Map<String, Object> slack) {
        var beans = new StaticListableBeanFactory(slack);
        var replies = new SlackReplyRemovals(mock(AgentActions.class), mock(ActionRevisions.class), mapper);
        return new SlackMessageContent(
                        mock(SlackNoticeContent.class),
                        beans.getBeanProvider(SlackMessageService.class),
                        replies,
                        mapper,
                        mock(Workspaces.class),
                        EgressGuards.open(),
                        new SlackReplyRemoval(
                                beans.getBeanProvider(SlackReplyDeletion.class),
                                beans.getBeanProvider(SlackMessageService.class),
                                beans.getBeanProvider(SlackNoticeActions.class),
                                teams,
                                erasures,
                                meters),
                        mock(SlackChannelActivation.class))
                .adapter(SlackMessageAdapter.POST);
    }

    private SlackMessageAdapter adapter() {
        return adapter(Map.of("deletion", port, "slack", client));
    }

    private JsonNode payload(@Nullable String ts) {
        return mapper.valueToTree(
                new SlackReplyRemovals.Payload(QUESTION, new Removal("T1", "D9", "90.1", "100.1", ts, DELETED), null));
    }

    private JsonNode erased() {
        return mapper.valueToTree(new SlackReplyRemovals.Payload(QUESTION, null, FROZEN));
    }

    private ActionResult attempt(SlackMessageAdapter adapter, @Nullable String ts) {
        return attempt(adapter, payload(ts), 1);
    }

    private ActionResult attempt(SlackMessageAdapter adapter, JsonNode payload, int number) {
        return adapter.execute(new ActionAttempt(
                UUID.randomUUID(),
                WORKSPACE,
                SlackMessageAdapter.POST,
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

    /** An earlier release queued it under the kind that only removals have now. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldEndAWaitingDigestOfAnEarlierReleaseWithoutAPost(boolean started) {
        var digest = mapper.readTree("{\"reply\":{\"kind\":\"DIGEST\",\"team\":\"T1\",\"channel\":\"D9\"}}");
        assertThat(adapter().sourceIsCurrent(WORKSPACE, digest, started)).isTrue();

        assertThat(adapter()
                        .execute(new ActionAttempt(
                                QUESTION,
                                WORKSPACE,
                                SlackMessageAdapter.POST,
                                "slack_digest:1",
                                KEY,
                                digest,
                                1,
                                1L,
                                started,
                                true,
                                null,
                                proof -> true,
                                null)))
                .isEqualTo(
                        started
                                ? new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED)
                                : new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
        verifyNoInteractions(client, port);
    }

    /** The answer of a personal session has its own row, so the removal asks there first. */
    private ActionResult afterTheAnswer(ActionState state, @Nullable String ts) {
        var notices = mock(SlackNoticeActions.class);
        when(notices.deletedAnswer(WORKSPACE, QUESTION, new Removal("T1", "D9", "90.1", "100.1", null, DELETED)))
                .thenReturn(Optional.of(new SlackNoticeActions.DeletedAnswer(state, ts, ANSWER_KEY)));
        return attempt(adapter(Map.of("deletion", port, "slack", client, "notices", notices)), null);
    }

    @ParameterizedTest
    @EnumSource(names = {"ADMITTED", "EXECUTING"})
    void shouldWaitForTheEndOfAnAnswerThatCanStillReachSlack(ActionState running) {
        assertThat(afterTheAnswer(running, null)).isEqualTo(new ActionResult.Defer(SlackMessageAdapter.REREAD));
        verifyNoInteractions(client, port);
    }

    @Test
    void shouldDeleteAnAnswerWhoseEndGaveItsTimestampAndLookForNoneThatWasNeverSent() {
        slackAnswers(TS, new Outcome.Deleted());

        assertThat(afterTheAnswer(ActionState.DONE, TS)).isEqualTo(new ActionResult.Done(null));
        verify(port).delete(anyLong(), any(), any());
        assertThat(afterTheAnswer(ActionState.CANCELLED, null)).isEqualTo(new ActionResult.Done(null));
        verifyNoInteractions(client);
    }

    @Test
    void shouldLookForAnUnconfirmedAnswerByTheKeyThatItCarries() {
        when(client.readOwnMessages(any(), any(), any())).thenAnswer(invocation -> {
            Predicate<Message> isTheAnswer = invocation.getArgument(2);
            assertThat(isTheAnswer).accepts(reply(ANSWER_KEY)).rejects(reply(KEY));
            return new Matches(List.of(TS), false);
        });
        slackAnswers(TS, new Outcome.Deleted());

        assertThat(afterTheAnswer(ActionState.UNCERTAIN, null)).isEqualTo(new ActionResult.Done(null));
        verify(port).delete(anyLong(), any(), any());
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
        var connection = new ConnectionFencingToken(1L, IntegrationKind.SLACK, 0L, 0L);
        when(teams.findActive(WORKSPACE))
                .thenReturn(
                        Optional.of(new MessageTeam(WORKSPACE, "T1", null, connection, DELETED.plusSeconds(seconds))));

        assertThat(adapter().sourceIsCurrent(WORKSPACE, payload(TS), started)).isEqualTo(current);
    }

    @Test
    void shouldStillDeleteTheReplyWhileTheWorkspaceIsNotActive() {
        assertThat(Stream.of(payload(TS), erased()))
                .allSatisfy(
                        payload -> assertThat(adapter().whileInactive(SlackReplyRemovals.replyKey(QUESTION), payload))
                                .isEqualTo(InactiveWorkspace.ADAPTER_DECIDES));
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
                Arguments.of(
                        new Outcome.Transient("silent_mode_engaged", null), later, "transient", "silent_mode_engaged"),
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
        assertThat(meters.get(ConversationMetrics.ERASED_REPLY_DELETES)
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
        verifyNoInteractions(teams);
    }
}
