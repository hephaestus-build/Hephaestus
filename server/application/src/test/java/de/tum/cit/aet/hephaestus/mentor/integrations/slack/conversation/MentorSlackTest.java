package de.tum.cit.aet.hephaestus.mentor.integrations.slack.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.actions.action.ActionRevisions;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.actions.action.LaneAction;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageUse;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorOperations;
import de.tum.cit.aet.hephaestus.mentor.runtime.SessionReplies.Reply;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class MentorSlackTest {
    private static final String TS = "1700000000.000001";
    private static final String KEY = "a".repeat(64);

    private final JsonMapper json = new JsonMapper();
    private final AgentActions actions = mock(AgentActions.class);
    private final GitProviderRegistry providers = mock(GitProviderRegistry.class);
    private final MessageTeams teams = mock(MessageTeams.class);
    private final ConnectionLocks locks = mock(ConnectionLocks.class);
    private final SlackConversationIdentityResolver identities = mock(SlackConversationIdentityResolver.class);
    private final MentorOperations operations = mock(MentorOperations.class);
    private final ConnectionFencingToken token = new ConnectionFencingToken(5, IntegrationKind.SLACK, 1, 1);
    private final MentorSlack slack = new MentorSlack(
            teams,
            locks,
            identities,
            new SlackNoticeActions(actions, mock(ActionRevisions.class), json, providers),
            operations,
            mock(ApplicationEventPublisher.class));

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

    @Test
    void shouldTakeBackTheAnswerAndPassAnEditOnOnlyForThePersonWhoHoldsIt() {
        String prefix = "slack_notice:11:T:D:" + TS + ":mentor:";
        var id = UUID.randomUUID();
        var row = mock(LaneAction.class);
        when(row.id()).thenReturn(id);
        when(actions.newestWithKeyPrefix(11, prefix)).thenReturn(Optional.of(row));
        when(actions.subjectAccount(11, id)).thenReturn(Optional.of(7L));
        when(identities.resolveActiveAccountId(11, "T", "U"))
                .thenReturn(Optional.of(8L))
                .thenReturn(Optional.of(7L));

        slack.revise(11, new MentorSlack.Message("T", "D", TS), "U", "1700000001.000001", "Not mine");
        verify(actions, never()).withdrawWithKeyPrefix(11, prefix);
        verify(operations, never()).submit(anyLong(), anyLong(), any(), any(), any());

        slack.revise(11, new MentorSlack.Message("T", "D", TS), "U", "1700000001.000001", "Corrected");
        slack.revise(11, new MentorSlack.Message("T", "D", TS), "", null, null);
        var sent = ArgumentCaptor.forClass(ObjectNode.class);
        var keys = ArgumentCaptor.forClass(String.class);
        verify(operations, times(2)).submit(eq(11L), eq(7L), keys.capture(), any(), sent.capture());
        assertThat(keys.getAllValues()).doesNotHaveDuplicates();
        assertThat(sent.getAllValues().getFirst()).isEqualTo(json.readTree("""
                {"kind":"edited","surface":{"kind":"tool","connection":"T","channel":"D"},
                 "nativeId":"1700000000.000001","revision":"1700000001.000001","text":"Corrected"}
                """));
        assertThat(sent.getAllValues().getLast().required("text").isNull()).isTrue();
    }

    @Test
    void shouldTellTheMentorWhoHoldsTheAnswerNowHowItsDeliveryEnded() {
        var id = UUID.randomUUID();
        var erased = UUID.randomUUID();
        when(actions.subjectAccount(11, id)).thenReturn(Optional.of(7L));
        when(actions.subjectAccount(11, erased)).thenReturn(Optional.empty());

        slack.settled(new MentorSlack.Settlement(11, erased, KEY, "confirmed"));
        slack.settled(new MentorSlack.Settlement(11, id, KEY, "confirmed"));

        verify(operations).receipt(11, 7, id + "/confirmed", KEY, "confirmed");
        verifyNoMoreInteractions(operations);
    }

    @Test
    void shouldSendAnAnswerOnlyToTheSamePersonInTheirDirectMessage() {
        slack.reply(11, 7, new Reply(KEY, "T", "D", TS, null, "Look at the test log."));
        verify(actions).enqueue(any());

        assertThatThrownBy(() -> slack.reply(11, 7, new Reply(KEY, "T", "C", TS, null, "Text")))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> slack.reply(11, 7, new Reply(KEY, "T", "D", "not a time", null, "Text")))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> slack.reply(11, 8, new Reply(KEY, "T", "D", TS, null, "Text")))
                .isInstanceOf(SecurityException.class);
        var waiting =
                new SlackNotice("D", null, TS, "Text", false, null, new SlackNotice.MentorSource("T", "U", 7, KEY));
        assertThat(slack.current(11, waiting)).isTrue();
        when(identities.resolveActiveAccountId(11, "T", "U")).thenReturn(Optional.of(9L));
        assertThat(slack.current(11, waiting)).isFalse();
        when(identities.resolveActiveAccountId(11, "T", "U")).thenReturn(Optional.of(7L));
        when(teams.findUse(11))
                .thenReturn(new MessageUse(
                        new MessageTeam(11, "T", "B", token, Instant.parse("2026-01-01T00:00:00Z")), false));
        assertThat(slack.current(11, waiting)).isFalse();
    }
}
