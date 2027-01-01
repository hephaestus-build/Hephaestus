package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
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

    @Autowired
    private SystemSecrets signingKeys;

    private static final String presentKey = "test-key";
    private static final String retiredKey = "test-old-key";
    private WorkFixtures.@Nullable SlackApp app;

    @Override
    IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    Connection connection(Workspace workspace) {
        String team = "TINBOUND" + workspace.getId();
        var connection = ConnectionFixtures.slack(workspace.getId(), new SlackConfig(team, null, null));
        app = WorkFixtures.slackApp(workspace.getId());
        app.signWith(signingKeys, presentKey);
        return connection;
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
    String presentKey() {
        return presentKey;
    }

    @Override
    String retiredKey() {
        return retiredKey;
    }

    @Override
    Delivery delivery(Connection connection, String event, String id, String key) {
        return signed(key, connection, id, """
                {"type":"%s","channel":"C1","text":"private work"}""".formatted(event));
    }

    @Override
    Change change(Connection connection) {
        var channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(connection.getWorkspaceId());
        channel.setServerId(WorkFixtures.slackServer(connection.getWorkspaceId()));
        channel.setConnectionId(connection.getId());
        channel.setSlackTeamId(Objects.requireNonNull(connection.getProviderAccountId()));
        channel.setSlackChannelId("C1");
        channel.setChannelName("before");
        long row = Objects.requireNonNull(channels.saveAndFlush(channel).getId());
        return new Change() {
            @Override
            public Delivery delivery(int version, String id) {
                return signed(presentKey, connection, id, """
                        {"type":"channel_rename","channel":{"id":"C1","name":"%s"}}""".formatted(expected(version)));
            }

            @Override
            public String expected(int version) {
                return "name-" + version;
            }

            @Override
            public @Nullable String stored() {
                return jdbc.queryForObject("SELECT channel_name FROM slack.channel WHERE id = ?", String.class, row);
            }

            @Override
            public void undo() {
                jdbc.update("UPDATE slack.channel SET channel_name = 'before' WHERE id = ?", row);
            }
        };
    }

    @Override
    String olderStateReturnsBecause() {
        return "Hephaestus stores no time of a channel name; the nightly channel check reads the current name";
    }

    private Delivery signed(String key, Connection connection, String id, String event) {
        var registration = Objects.requireNonNull(app);
        String body = """
                {"api_app_id":"%s","type":"event_callback","team_id":"%s","event_id":"%s","event":%s}
                """.formatted(registration.nativeId(), connection.getProviderAccountId(), id, event);
        String time = Long.toString(Instant.now().getEpochSecond());
        return new Delivery(
                registration.path(),
                Map.of("X-Slack-Request-Timestamp", time, SIGNATURE, "v0=" + hmac(key, "v0:" + time + ":" + body)),
                body);
    }

    /** An admin stores the signing secret of each Slack app. Row security needs the organization to read it. */
    @Override
    Set<String> keyReads() {
        return Set.of("FROM organization", "hephaestus.webhook_registration", "FROM public.webhook_registration(?)");
    }

    @Override
    String signatureHeader() {
        return SIGNATURE;
    }
}
