package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Destination;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Effect;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.webhook.SlackMessageEvents.Channel;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.webhook.SlackMessageEvents.Direct;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class SlackMessageEventsTest extends BaseUnitTest {
    private static final String ROOT = "1790000000.000001";
    private static final String MESSAGE = "1790000001.000002";
    private final SlackMessageEvents events = new SlackMessageEvents();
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
                Optional.of("11"),
                message);
    }

    private static EventRouter.Facts facts(boolean current, boolean readable) {
        return new EventRouter.Facts(
                current, readable, false, false, true, false, true, Optional.of(7L), Set.of(), Set.of());
    }

    @Test
    void shouldAskOnceInTheAddressedThreadAndNeverFromAReplayOrAfterLosingAccess() {
        var message = events.translate(channel()).getFirst();
        assertThat(message.item()).isEqualTo("42");
        var target = message.messageAddress().orElseThrow();
        assertThat(target.kind()).isEqualTo("slack.thread");
        assertThat(target.part()).isEqualTo("messages");
        assertThat(target.member()).contains(MESSAGE);
        assertThat(target.version()).contains("version");
        assertThat(message.version()).contains("version");
        assertThat(message.thread()).contains(ROOT);
        assertThat(message.message()).contains(MESSAGE);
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
        assertThat(message.version()).contains(MESSAGE);
        assertThat(message.message()).contains(MESSAGE);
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
        assertThat(edit.kind()).isEqualTo(Observation.Kind.MESSAGE_EDITED);
        assertThat(edit.message()).contains(MESSAGE);
        assertThat(edit.occurredAt()).contains(Instant.ofEpochSecond(1790000002, 3000));
        event.remove("message");
        event.put("subtype", "message_deleted")
                .put("deleted_ts", MESSAGE)
                .putObject("previous_message")
                .put("thread_ts", ROOT);
        var deletion = events.translate(channel()).getFirst();
        assertThat(deletion.kind()).isEqualTo(Observation.Kind.MESSAGE_REMOVED);
        assertThat(deletion.thread()).contains(ROOT);
        assertThat(deletion.message()).contains(MESSAGE);
        assertThat(deletion.address()).isEqualTo(Observation.Address.SHARED);
    }
}
