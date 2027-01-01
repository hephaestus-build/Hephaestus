package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.NativeId;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.actions.action.ActionNames;
import de.tum.cit.aet.hephaestus.actions.action.ActionRevisions;
import de.tum.cit.aet.hephaestus.actions.action.ActionState;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.actions.action.LaneAction;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageUse;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.mentoring.runtime.PersonalSessionOperations;
import de.tum.cit.aet.hephaestus.mentoring.runtime.SessionReplies.Reply;
import de.tum.cit.aet.hephaestus.mentoring.runtime.ToolDisconnects;
import de.tum.cit.aet.hephaestus.testconfig.RecordingPrivacyJournal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class SlackConversationTest {
    private static final String TS = "1700000000.000001";
    private static final SlackConversation.Message SAID = new SlackConversation.Message("T", "D", TS);
    private static final String KEY = "a".repeat(64);
    private static final String PREFIX = "slack_notice:11:T:D:" + TS + ":personal:";
    private static final UUID ANSWER = UUID.fromString("b17d596a-2f85-4cfa-91f5-74caf77b94a7");

    private static final Instant DELETED_AT = Instant.ofEpochSecond(1_700_000_100);

    private final JsonMapper json = new JsonMapper();
    private final AgentActions actions = mock(AgentActions.class);
    private final GitProviderRegistry providers = mock(GitProviderRegistry.class);
    private final MessageTeams teams = mock(MessageTeams.class);
    private final ConnectionLocks locks = mock(ConnectionLocks.class);
    private final SlackConversationIdentityResolver identities = mock(SlackConversationIdentityResolver.class);
    private final SlackReplyRemovals replies = mock(SlackReplyRemovals.class);
    private final PersonalSessionOperations operations = mock(PersonalSessionOperations.class);
    private final ToolDisconnects sources = mock(ToolDisconnects.class);
    private final RecordingPrivacyJournal journal = new RecordingPrivacyJournal();
    private final ConnectionFencingToken token = new ConnectionFencingToken(5, IntegrationKind.SLACK, 1, 1);
    private final List<Object> published = new ArrayList<>();
    private final SlackConversation slack = new SlackConversation(
            teams,
            locks,
            identities,
            new SlackNoticeActions(
                    actions,
                    mock(ActionRevisions.class),
                    json,
                    providers,
                    mock(ActionNames.class),
                    replies,
                    published::add),
            operations,
            sources,
            journal,
            new TransactionTemplate(mock(PlatformTransactionManager.class)),
            mock(ApplicationEventPublisher.class),
            Clock.fixed(DELETED_AT, ZoneOffset.UTC));

    @BeforeEach
    void person() {
        when(operations.input(any()))
                .thenAnswer(call -> json.createObjectNode().put("kind", call.getArgument(0, String.class)));
        when(providers.resolveProviderId(any(), any())).thenReturn(3L);
        when(teams.findUse(11)).thenReturn(new MessageUse(new MessageTeam(11, "T", "B", token, null), false));
        when(locks.share(11, token)).thenReturn(true);
        when(identities.resolveSlackUserId(7, "T")).thenReturn(Optional.of("U"));
        when(identities.resolveActiveAccountId(11, "T", "U")).thenReturn(Optional.of(7L));
    }

    private void answered(@Nullable Long subject, @Nullable String receipt) {
        var row = mock(LaneAction.class);
        when(row.id()).thenReturn(ANSWER);
        when(row.idempotencyKey()).thenReturn(PREFIX + "7:answer-1:7/4");
        when(row.state()).thenReturn(ActionState.DONE);
        when(row.receipt()).thenReturn(receipt);
        when(actions.newestWithKeyPrefix(11, PREFIX)).thenReturn(Optional.of(row));
        when(actions.subjectAccount(11, ANSWER)).thenReturn(Optional.ofNullable(subject));
    }

    @Test
    void shouldPassAnEditOnOnlyForThePersonWhoHoldsTheAnswerAndLetTheAnswerGoOut() {
        answered(7L, null);
        when(identities.resolveActiveAccountId(11, "T", "U"))
                .thenReturn(Optional.of(8L))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(7L));

        slack.revise(11, SAID, "U", "1700000001.000001", "Not mine");
        slack.revise(11, SAID, "U", "1700000001.000001", "Not linked");
        verify(operations, never()).submit(anyLong(), anyLong(), any(), any(), any());

        slack.revise(11, SAID, "U", "1700000001.000001", "Corrected");
        var sent = ArgumentCaptor.forClass(ObjectNode.class);
        verify(operations).submit(eq(11L), eq(7L), eq("slack:T:D:" + TS + "/1700000001.000001"), any(), sent.capture());
        assertThat(sent.getValue()).isEqualTo(json.readTree("""
                {"kind":"edited","surface":{"kind":"tool","connection":"T","channel":"D"},
                 "nativeId":"1700000000.000001","revision":"1700000001.000001","text":"Corrected"}
                """));
        verify(actions, never()).withdrawWithKeyPrefix(anyLong(), any());
    }

    /** Slack names no sender of a deletion. A sender can also have linked another account since. */
    @ParameterizedTest
    @ValueSource(strings = {"", "U"})
    void shouldTakeADeletedMessageAndItsSentAnswerFromTheMentorThatHoldsThem(String user) {
        answered(7L, "{\"channelId\":\"D\",\"ts\":\"1700000050.000001\",\"recipient\":null}");
        when(identities.resolveActiveAccountId(11, "T", "U")).thenReturn(Optional.of(8L));

        slack.revise(11, SAID, user, null, null);

        var sent = ArgumentCaptor.forClass(ObjectNode.class);
        verify(operations).submit(eq(11L), eq(7L), eq("slack:T:D:" + TS + "/deleted"), any(), sent.capture());
        assertThat(sent.getValue().required("text").isNull()).isTrue();
        // Before the session hears of it, and again for an answer that it gave meanwhile.
        verify(actions, times(2)).withdrawWithKeyPrefix(11, PREFIX);
        verify(replies, times(2))
                .removeMentorAnswer(
                        11,
                        7,
                        ANSWER,
                        new SlackReplyRemovals.Removal("T", "D", null, TS, "1700000050.000001", DELETED_AT));
    }

    /** Slack can show the answer later, so the removal is asked for although nobody knows where the answer is. */
    @ParameterizedTest
    @EnumSource(names = {"EXECUTING", "UNCERTAIN"})
    void shouldAskForTheRemovalOfAnAnswerThatSlackDidNotConfirm(ActionState state) {
        var row = mock(LaneAction.class);
        when(row.id()).thenReturn(ANSWER);
        when(row.idempotencyKey()).thenReturn(PREFIX + "7:answer-1:7/4");
        when(row.state()).thenReturn(state);
        when(actions.newestWithKeyPrefix(11, PREFIX)).thenReturn(Optional.of(row));
        when(actions.subjectAccount(11, ANSWER)).thenReturn(Optional.of(7L));
        when(actions.payload(11, ANSWER))
                .thenReturn(Optional.of(json.writeValueAsString(
                        new SlackNotice("D", "1699999999.000001", TS, "Text", false, null, null))));

        slack.revise(11, SAID, "U", null, null);

        verify(replies, times(2))
                .removeMentorAnswer(
                        11,
                        7,
                        ANSWER,
                        new SlackReplyRemovals.Removal("T", "D", "1699999999.000001", TS, null, DELETED_AT));
        assertThat(published).isEmpty();
    }

    /** The withdrawal ends the waiting answer without an attempt, so only this tells the session about the end. */
    @ParameterizedTest
    @CsvSource({"CANCELLED,failed", "UNCERTAIN,uncertain"})
    void shouldTellTheSessionOnceHowAWithdrawnAnswerEnded(ActionState end, String told) {
        var row = mock(LaneAction.class);
        when(row.id()).thenReturn(ANSWER);
        when(row.idempotencyKey()).thenReturn(PREFIX + "7:answer-1:7/4");
        when(row.state()).thenReturn(ActionState.ADMITTED).thenReturn(end);
        when(actions.newestWithKeyPrefix(11, PREFIX)).thenReturn(Optional.of(row));
        when(actions.subjectAccount(11, ANSWER)).thenReturn(Optional.of(7L));

        slack.revise(11, SAID, "U", null, null);

        assertThat(published).containsExactly(new SlackConversation.Settlement(11, ANSWER, "answer-1", told));
    }

    @Test
    void shouldTellEachMentorOfADeletionOnlyWhenNothingNamesTheSender() {
        slack.revise(11, SAID, "", null, null);
        verify(sources).forgetMessage(11, "T", "D", TS, DELETED_AT);
        verify(operations, never()).submit(anyLong(), anyLong(), any(), any(), any());

        when(actions.newestSubjectInLane(11, "slack_dm:11:D")).thenReturn(Optional.of(7L));
        slack.revise(11, SAID, "", null, null);
        verify(operations).submit(eq(11L), eq(7L), any(), any(), any());
        verifyNoMoreInteractions(sources);
    }

    /** A restore of a backup brings the old words back, and only the journal then knows of the change. */
    @ParameterizedTest
    @CsvSource({"true,Corrected,EDITED", "true,,DELETED", "false,,DELETED"})
    void shouldRecordAChangeBeforeTheSessionHearsOfIt(boolean known, @Nullable String text, String change) {
        if (known) answered(7L, null);
        else when(identities.resolveActiveAccountId(11, "T", "U")).thenReturn(Optional.empty());
        var recorded = new ArrayList<Integer>();
        when(operations.submit(anyLong(), anyLong(), any(), any(), any())).thenAnswer(call -> {
            recorded.add(journal.facts().size());
            return new PersonalSessionOperations.ConversationPositionDTO(1);
        });
        doAnswer(call -> recorded.add(journal.facts().size()))
                .when(sources)
                .forgetMessage(anyLong(), any(), any(), any(), any());

        slack.revise(11, SAID, "U", "1700000001.000001", text);

        assertThat(recorded).containsExactly(1);
        assertThat(journal.facts()).singleElement().satisfies(fact -> {
            assertThat(fact.kind()).isEqualTo(PrivacyJournalKind.SLACK_MESSAGE_CHANGED);
            assertThat(fact.refs())
                    .containsAllEntriesOf(Map.of(
                            "workspaceId",
                            11L,
                            "slackTeamId",
                            new NativeId("T"),
                            "channelId",
                            new NativeId("D"),
                            "message",
                            new NativeId(TS),
                            "through",
                            DELETED_AT));
            assertThat(fact.refs().get("change")).hasToString(change);
        });
    }

    /** The first delivery reached the session, and the repeated one carries the words of a later edit. */
    @Test
    void shouldTakeARefusedRepetitionForDeliveredOnlyWhenTheSessionHoldsTheMessage() {
        when(operations.said(anyLong(), any(), any(), any(), any(), any()))
                .thenAnswer(call -> json.readTree("{\"message\":{}}"));
        when(operations.submit(anyLong(), anyLong(), any(), any(), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT));
        when(operations.inspect(eq(11L), eq(7L), any()))
                .thenReturn(json.readTree("{\"messages\":[]}"))
                .thenReturn(json.readTree("{\"messages\":[{\"nativeId\":\"" + TS + "\"}]}"));

        assertThatThrownBy(() -> slack.submit(11, 7, SAID, null, "Newer words", false))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(slack.submit(11, 7, SAID, null, "Newer words", false)).isTrue();
    }

    @Test
    void shouldSayThatAFileIsUnreadAndNotRepeatAMessageThatTheSessionRefusesForGood() {
        when(operations.said(anyLong(), any(), any(), any(), any(), any()))
                .thenAnswer(call -> json.readTree("{\"message\":{}}"));
        when(operations.submit(anyLong(), anyLong(), any(), any(), any()))
                .thenReturn(new PersonalSessionOperations.ConversationPositionDTO(1))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));

        assertThat(slack.submit(11, 7, SAID, null, "With a file", true)).isTrue();
        assertThat(slack.submit(11, 7, SAID, null, "Without", false)).isFalse();

        var sent = ArgumentCaptor.forClass(ObjectNode.class);
        verify(operations, times(2)).submit(eq(11L), eq(7L), any(), any(), sent.capture());
        assertThat(sent.getAllValues())
                .extracting(input -> input.at("/message/unreadFile").booleanValue(false))
                .containsExactly(true, false);
        assertThat(sent.getValue().at("/message").has("unreadFile")).isFalse();
    }

    @Test
    void shouldTellTheMentorWhoHoldsTheAnswerNowHowItsDeliveryEnded() {
        var id = UUID.randomUUID();
        var erased = UUID.randomUUID();
        when(actions.subjectAccount(11, id)).thenReturn(Optional.of(7L));
        when(actions.subjectAccount(11, erased)).thenReturn(Optional.empty());

        slack.settled(new SlackConversation.Settlement(11, erased, KEY, "confirmed"));
        slack.settled(new SlackConversation.Settlement(11, id, KEY, "confirmed"));

        verify(operations).receipt(11, 7, id + "/confirmed", KEY, "confirmed");
        verifyNoMoreInteractions(operations);
    }

    @Test
    void shouldSendAnAnswerOnlyToTheSamePersonInTheirDirectMessage() {
        slack.reply(11, 7, new Reply("reply:4", KEY, "T", "D", TS, null, "Look at the test log."));
        verify(actions).enqueue(any());

        assertThatThrownBy(() -> slack.reply(11, 7, new Reply("reply:4", KEY, "T", "C", TS, null, "Text")))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> slack.reply(11, 7, new Reply("reply:4", KEY, "T", "D", "not a time", null, "Text")))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> slack.reply(11, 8, new Reply("reply:4", KEY, "T", "D", TS, null, "Text")))
                .isInstanceOf(SecurityException.class);
        var waiting = new SlackNotice(
                "D", null, TS, "Text", false, null, new SlackNotice.ConversationSource("T", "U", 7, KEY));
        assertThat(slack.current(11, waiting)).isTrue();
        // A refused token does not take the answer from the person. The outbox lets it wait.
        when(teams.findUse(11)).thenReturn(new MessageUse(null, true));
        when(teams.findActive(11)).thenReturn(Optional.of(new MessageTeam(11, "T", "B", token, null)));
        assertThat(slack.current(11, waiting)).isTrue();
        when(teams.findActive(11)).thenReturn(Optional.empty());
        assertThat(slack.current(11, waiting)).isFalse();
        when(teams.findUse(11)).thenReturn(new MessageUse(new MessageTeam(11, "T", "B", token, null), false));
        when(identities.resolveActiveAccountId(11, "T", "U")).thenReturn(Optional.of(9L));
        assertThat(slack.current(11, waiting)).isFalse();
        when(identities.resolveActiveAccountId(11, "T", "U")).thenReturn(Optional.of(7L));
        when(teams.findUse(11))
                .thenReturn(new MessageUse(
                        new MessageTeam(11, "T", "B", token, Instant.parse("2026-01-01T00:00:00Z")), false));
        assertThat(slack.current(11, waiting)).isFalse();
    }
}
