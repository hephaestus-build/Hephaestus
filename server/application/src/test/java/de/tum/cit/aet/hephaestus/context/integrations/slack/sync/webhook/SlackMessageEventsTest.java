package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageUse;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DeliveryId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DirectReplies;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Destination;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Effect;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.PartRef;
import de.tum.cit.aet.hephaestus.context.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook.SlackMessageEvents.Channel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook.SlackMessageEvents.Direct;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class SlackMessageEventsTest extends BaseUnitTest {
    private static final String ROOT = "1790000000.000001";
    private static final String MESSAGE = "1790000001.000002";
    private final MessageTeams teams = mock();
    private final AccountIdentityQuery identities = mock();
    private final AccountMembershipQuery members = mock();
    private final SlackMessageEvents events =
            new SlackMessageEvents(teams, identities, members, workspaceId -> Set.of());
    private final ObjectNode event = JsonMapper.builder().build().readValue("""
            {"type":"message","channel":"C1","channel_type":"channel","user":"ULEE",
             "ts":"1790000001.000002","thread_ts":"1790000000.000001",
             "text":"<@UHEPH> Why did we choose this approach?"}
            """, ObjectNode.class);

    private Channel channel() {
        return new Channel(event, "UHEPH", 42, "version");
    }

    private static Observation.Observed observed(Observation message) {
        return new Observation.Observed(
                new Observation.Cause(new Receiver(3, 5), Optional.empty(), "inbox:11:0", Instant.EPOCH),
                Optional.of(new DeliveryId("11")),
                message);
    }

    private static EventRouter.Facts facts(boolean current, boolean readable) {
        return new EventRouter.Facts(
                current, readable, Optional.empty(), false, true, false, true, Optional.of(7L), Set.of(), Set.of());
    }

    @Test
    void shouldAskOnceInTheAddressedThreadAndNeverFromAReplayOrAfterLosingAccess() {
        var message = events.translate(channel()).getFirst();
        assertThat(message.item()).isEqualTo("42");
        var target = message.messageAddress().orElseThrow();
        assertThat(target.kind()).isEqualTo("slack.thread");
        assertThat(target.part()).contains(PartRef.of(PartType.COMMENT, MESSAGE));
        assertThat(target.version()).contains("version");
        assertThat(message.version()).contains(new ProviderVersion("version"));
        assertThat(message.thread()).contains(ROOT);
        assertThat(message.message()).contains(new MessageId(MESSAGE));
        assertThat(message.subject()).contains("ULEE");
        var source = observed(message);
        assertThat(EventRouter.decide(source, facts(true, true)))
                .filteredOn(route -> route.effect() == Effect.TURN)
                .singleElement()
                .satisfies(route -> {
                    assertThat(route.to()).isEqualTo(Destination.SHARED);
                    assertThat(route.acknowledge()).isTrue();
                });
        assertThat(EventRouter.decide(source, facts(false, true))).allMatch(route -> route.effect() == Effect.NOTE);
        assertThat(EventRouter.decide(source, facts(true, true), true))
                .allMatch(route -> route.effect() == Effect.NOTE);
        assertThat(EventRouter.decide(source, facts(true, false))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"Why?", "Ask <@UHEPH> later", "> <@UHEPH> why?", "`<@UHEPH>`", "<@UHEPH2> why?", "&lt;@UHEPH&gt;"
            })
    void shouldNotAnswerOrReactToTalkBetweenPeople(String text) {
        event.put("text", text);
        var source = observed(events.translate(channel()).getFirst());
        assertThat(EventRouter.decide(source, facts(true, true)))
                .allMatch(route -> route.effect() == Effect.NOTE && !route.acknowledge());
    }

    @Test
    void shouldRouteADirectMessageOnlyToTheLinkedPersonInThatChannelWithoutAnItem() {
        event.put("channel", "D1").put("channel_type", "im").put("text", "What did I ask earlier?");
        var direct = new Direct(event, "UHEPH");
        var message = events.translate(direct).getFirst();
        assertThat(message.item()).isNull();
        assertThat(message.messageAddress()).isEmpty();
        var input = events.direct(direct, message);
        assertThat(input.text()).isEqualTo("What did I ask earlier?");
        assertThat(input.toString()).doesNotContain(input.text());
        assertThat(message.thread()).contains("D1");
        assertThat(message.version()).contains(new ProviderVersion(MESSAGE));
        assertThat(message.message()).contains(new MessageId(MESSAGE));
        assertThat(EventRouter.decide(observed(message), facts(true, true)))
                .singleElement()
                .satisfies(route -> {
                    assertThat(route.to()).isEqualTo(Destination.PERSONAL);
                    assertThat(route.account()).contains(7L);
                    assertThat(route.effect()).isEqualTo(Effect.TURN);
                });
        assertThat(events.translate(channel())).isEmpty();
        event.put("user", "UHEPH");
        assertThat(events.translate(direct)).isEmpty();
    }

    @Test
    void refusesPersonalRepliesAfterAChangedLinkLostMembershipOrReconnection() {
        var principal = new Principal(9, 3, 5, "slack", "T1", "UHEPH");
        var token = new ConnectionFencingToken(3, IntegrationKind.SLACK, 1, 1);
        var team = new MessageTeam(9, "T1", "UHEPH", token, Instant.EPOCH);
        when(teams.findUse(9, 3)).thenReturn(new MessageUse(team, false));
        when(members.isActiveMember(9, 7)).thenReturn(true);
        var place = place("D1");
        when(identities.resolveActiveAccountId(5L, "ULEE", "T1")).thenReturn(Optional.of(7L));
        assertThat(events.linked(principal, place)).isTrue();
        assertThat(events.linked(principal, place("C1"))).isFalse();
        when(identities.resolveActiveAccountId(5L, "ULEE", "T1")).thenReturn(Optional.of(8L));
        assertThat(events.linked(principal, place)).isFalse();
        when(identities.resolveActiveAccountId(5L, "ULEE", "T1")).thenReturn(Optional.empty());
        assertThat(events.linked(principal, place)).isFalse();
        when(identities.resolveActiveAccountId(5L, "ULEE", "T1")).thenReturn(Optional.of(7L));
        when(members.isActiveMember(9, 7)).thenReturn(false);
        assertThat(events.linked(principal, place)).isFalse();
        when(members.isActiveMember(9, 7)).thenReturn(true);
        var later = new MessageTeam(9, "T1", "UHEPH", token, Instant.ofEpochSecond(1790000100));
        when(teams.findUse(9, 3)).thenReturn(new MessageUse(later, false));
        assertThat(events.linked(principal, place)).isFalse();
    }

    private static DirectReplies.Place place(String channel) {
        return new DirectReplies.Place(
                UUID.randomUUID(), new Receiver(9, 3), 7, "ULEE", channel, MESSAGE, Optional.empty(), MESSAGE, false);
    }

    @Test
    void aPersonalCorrectionCannotTargetTheQuestionItselfOrAChannel() {
        for (String channel : List.of("D1", "C1")) {
            var delivery =
                    new DirectReplies.Delivery("key", place(channel), Optional.of(MESSAGE), Optional.of("Correction"));
            assertThatThrownBy(() -> events.send(mock(), delivery)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void reportsAnUnreadFileEvenWhenSlackOmitsTheFlag() {
        event.put("channel", "D1").put("channel_type", "im").put("subtype", "file_share");
        var direct = new Direct(event, "UHEPH");
        var message = events.translate(direct).getFirst();
        assertThat(events.direct(direct, message).unreadFile()).isTrue();
        event.remove("subtype");
        event.putArray("files").addObject().put("id", "F1");
        assertThat(events.direct(direct, message).unreadFile()).isTrue();
        event.remove("files");
        assertThat(events.direct(direct, message).unreadFile()).isFalse();
    }

    @Test
    void shouldNotStartATurnForABotOrAnEditOfTheThreadSummary() {
        event.put("user", "UHEPH");
        assertThat(events.translate(channel())).isEmpty();
        event.put("user", "UOTHER").put("bot_id", "B1");
        assertThat(events.translate(channel())).isEmpty();
        event.remove("bot_id");
        var edited = event.deepCopy();
        event.put("subtype", "message_changed").set("message", edited);
        assertThat(events.translate(channel())).isEmpty();
        edited.putObject("edited").put("ts", "1790000002.000003");
        var edit = events.translate(channel()).getFirst();
        assertThat(edit.type()).isEqualTo(EventType.COMMENT_EDITED);
        assertThat(edit.message()).contains(new MessageId(MESSAGE));
        assertThat(edit.occurredAt()).contains(Instant.ofEpochSecond(1790000002, 3000));
        event.remove("message");
        event.put("subtype", "message_deleted")
                .put("deleted_ts", MESSAGE)
                .putObject("previous_message")
                .put("thread_ts", ROOT);
        var deletion = events.translate(channel()).getFirst();
        assertThat(deletion.type()).isEqualTo(EventType.COMMENT_REMOVED);
        assertThat(deletion.thread()).contains(ROOT);
        assertThat(deletion.message()).contains(new MessageId(MESSAGE));
        assertThat(deletion.address()).isEqualTo(Observation.Address.SHARED);
    }
}
