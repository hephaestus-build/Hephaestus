package de.tum.cit.aet.hephaestus.work.conformance;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;

class SlackInboundDeliveryIntegrationTest extends InboundDeliveryContract {
    private static final String SIGNATURE = "X-Slack-Signature";

    @Autowired
    private SlackMonitoredChannelRepository channels;

    @Override
    IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    Connection connection(Workspace workspace) {
        String team = "TINBOUND" + workspace.getId();
        return connection(workspace, team, new ConnectionConfig.SlackConfig(team, null, null, Set.of()));
    }

    @Override
    String handledEvent() {
        return "app_home_opened";
    }

    @Override
    Map<String, String> unhandledEvents() {
        return Map.of("app_mention", "other");
    }

    @Override
    Delivery delivery(Connection connection, String event, String id) {
        return signed(connection, id, """
                {"type":"%s","channel":"C1","text":"private work"}""".formatted(event));
    }

    @Override
    Change change(Connection connection) {
        var channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(Objects.requireNonNull(connection.getWorkspace().getId()));
        channel.setSlackTeamId(Objects.requireNonNull(connection.getInstanceKey()));
        channel.setSlackChannelId("C1");
        channel.setChannelName("before");
        long row = Objects.requireNonNull(channels.saveAndFlush(channel).getId());
        return new Change() {
            @Override
            public Delivery delivery(int version, String id) {
                return signed(connection, id, """
                        {"type":"channel_rename","channel":{"id":"C1","name":"%s"}}""".formatted(expected(version)));
            }

            @Override
            public String expected(int version) {
                return "name-" + version;
            }

            @Override
            public @Nullable String stored() {
                return jdbc.queryForObject(
                        "SELECT channel_name FROM slack_monitored_channel WHERE id = ?", String.class, row);
            }

            @Override
            public void undo() {
                jdbc.update("UPDATE slack_monitored_channel SET channel_name = 'before' WHERE id = ?", row);
            }
        };
    }

    @Override
    String olderStateReturnsBecause() {
        return "Hephaestus stores no time of a channel name; the nightly channel check reads the current name";
    }

    private static Delivery signed(Connection connection, String id, String event) {
        String body = """
                {"type":"event_callback","team_id":"%s","event_id":"%s","event":%s}
                """.formatted(connection.getInstanceKey(), id, event);
        String time = Long.toString(Instant.now().getEpochSecond());
        return new Delivery(
                "/webhooks/slack",
                Map.of(
                        "X-Slack-Request-Timestamp",
                        time,
                        SIGNATURE,
                        "v0=" + hmac("test-slack-signing-secret-not-real", "v0:" + time + ":" + body)),
                body);
    }

    @Override
    String signatureHeader() {
        return SIGNATURE;
    }
}
