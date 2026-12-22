package de.tum.cit.aet.hephaestus.work.conformance;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

class SlackInboundDeliveryIntegrationTest extends InboundDeliveryContract {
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
        String body = """
                {"type":"event_callback","team_id":"%s","event_id":"%s",
                 "event":{"type":"%s","channel":"C1","text":"private work"}}
                """.formatted(connection.getInstanceKey(), id, event);
        String time = Long.toString(Instant.now().getEpochSecond());
        return new Delivery(
                "/webhooks/slack",
                Map.of(
                        "X-Slack-Request-Timestamp",
                        time,
                        signatureHeader(),
                        "v0=" + hmac("test-slack-signing-secret-not-real", "v0:" + time + ":" + body)),
                body);
    }

    @Override
    String signatureHeader() {
        return "X-Slack-Signature";
    }
}
