package de.tum.cit.aet.hephaestus.context.integrations.slack.declaration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelLifecycleService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook.SlackEventHandler;
import de.tum.cit.aet.hephaestus.context.sync.inbox.PayloadParsingException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import java.time.Instant;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Each event type reaches its decision of {@link SlackChannelLifecycleService}. */
class SlackChannelEventsConfigurationTest extends BaseUnitTest {

    private static final Instant DELETED_AT = Instant.ofEpochSecond(1_700_000_000L);
    private static final SlackChannelEventsConfiguration HANDLERS = new SlackChannelEventsConfiguration();

    private final SlackChannelLifecycleService channels = mock(SlackChannelLifecycleService.class);
    private final EventSteps attempt = mock(EventSteps.class);

    private static Stream<Arguments> routing() {
        Decision left =
                (channels, event, attempt) -> channels.onBotRemoved(new Receiver(42L, 1L), "T1", event, attempt);
        Decision archived =
                (channels, event, attempt) -> channels.onArchived(new Receiver(42L, 1L), "T1", event, attempt);
        Decision deleted = (channels, event, attempt) ->
                channels.onDeleted(new Receiver(42L, 1L), "T1", event, DELETED_AT, attempt);
        Decision renamed =
                (channels, event, attempt) -> channels.onRenamed(new Receiver(42L, 1L), "T1", event, attempt);
        return Stream.of(
                route("channel_left", HANDLERS::slackChannelLeft, left),
                route("group_left", HANDLERS::slackGroupLeft, left),
                route("channel_archive", HANDLERS::slackChannelArchive, archived),
                route("group_archive", HANDLERS::slackGroupArchive, archived),
                route("channel_deleted", HANDLERS::slackChannelDeleted, deleted),
                route("group_deleted", HANDLERS::slackGroupDeleted, deleted),
                route("channel_rename", HANDLERS::slackChannelRename, renamed),
                route("group_rename", HANDLERS::slackGroupRename, renamed));
    }

    private static Arguments route(
            String eventType, Function<SlackChannelLifecycleService, SlackEventHandler> handler, Decision decision) {
        return Arguments.of(eventType, handler, decision);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("routing")
    void shouldAskForTheDecisionOfTheEventType(
            String eventType, Function<SlackChannelLifecycleService, SlackEventHandler> build, Decision decision) {
        var handler = build.apply(channels);
        assertThat(handler.eventName()).isEqualTo(eventType);
        var root = json("""
                {"team_id":"T1","event_time":1700000000,"event":{"type":"%s","channel":"C1"}}
                """.formatted(eventType));

        TestEventAttempt.handleIn(42L, 1L, handler, root, attempt);

        decision.ask(verify(channels), root.path("event"), attempt);
        verifyNoMoreInteractions(channels);
    }

    @Test
    void shouldTakeTheTimeOfADeletionFromTheEventBeforeTheDelivery() {
        var root = json("""
                {"team_id":"T1","event_time":1700000000,
                 "event":{"type":"channel_deleted","channel":"C1","event_ts":"1699999990.250000"}}
                """);

        TestEventAttempt.handleIn(42L, 1L, HANDLERS.slackChannelDeleted(channels), root, attempt);

        verify(channels)
                .onDeleted(
                        new Receiver(42L, 1L),
                        "T1",
                        root.path("event"),
                        Instant.parse("2023-11-14T22:13:10.250Z"),
                        attempt);
    }

    @Test
    void shouldLeaveADeletionWithoutATimeForAReplay() {
        var root = json("{\"team_id\":\"T1\",\"event\":{\"type\":\"channel_deleted\",\"channel\":\"C1\"}}");

        assertThatThrownBy(
                        () -> TestEventAttempt.handleIn(42L, 1L, HANDLERS.slackChannelDeleted(channels), root, attempt))
                .isInstanceOf(PayloadParsingException.class);

        verifyNoInteractions(channels);
    }

    private interface Decision {
        void ask(SlackChannelLifecycleService channels, JsonNode event, EventSteps attempt);
    }

    private static JsonNode json(String body) {
        return JsonMapper.shared().readTree(body);
    }
}
