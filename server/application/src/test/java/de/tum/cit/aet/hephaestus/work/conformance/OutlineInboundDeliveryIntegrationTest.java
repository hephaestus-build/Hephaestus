package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.work.outline.webhook.OutlineRouteCredential;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

class OutlineInboundDeliveryIntegrationTest extends InboundDeliveryContract {
    private static final String ORIGIN = "https://outline.example";

    @Autowired
    private OutlineRouteCredential routes;

    @Override
    IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    Connection connection(Workspace workspace) {
        return connection(
                workspace,
                ORIGIN,
                new ConnectionConfig.OutlineConfig(
                        ORIGIN, UUID.randomUUID().toString(), routes.issue().route(), Set.of()));
    }

    @Override
    String handledEvent() {
        return "documents.update";
    }

    @Override
    Map<String, String> unhandledEvents() {
        return Map.of("groups.update", "other");
    }

    @Override
    Delivery delivery(Connection connection, String event, String id) {
        return delivery(
                connection,
                Objects.requireNonNull(((ConnectionConfig.OutlineConfig) connection.getConfig()).webhookRoute()),
                event,
                id);
    }

    private Delivery delivery(Connection connection, String route, String event, String id) {
        String body = """
                {"id":"%s","webhookSubscriptionId":"%s","event":"%s",
                 "payload":{"id":"private-document","text":"private work"}}
                """.formatted(
                        id, ((ConnectionConfig.OutlineConfig) connection.getConfig()).webhookSubscriptionId(), event);
        String[] segments = route.split("/", 2);
        String secret =
                new String(routes.signingSecret(segments[0], segments[1]).orElseThrow(), StandardCharsets.UTF_8);
        String time = Long.toString(Instant.now().toEpochMilli());
        return new Delivery(
                "/webhooks/outline/" + route,
                Map.of(signatureHeader(), "t=" + time + ",s=" + hmac(secret, time + "." + body)),
                body);
    }

    @Override
    String signatureHeader() {
        return "Outline-Signature";
    }

    @Test
    void shouldStoreNothingWhenAnotherValidRouteNamesTheSubscription() {
        var connection = connect(IntegrationState.ACTIVE);
        double before = rejected("connection-route-mismatch");
        var foreign = delivery(
                connection,
                routes.issue().route(),
                handledEvent(),
                UUID.randomUUID().toString());

        assertThat(post(foreign)).isEqualTo(HttpStatus.ACCEPTED);

        assertThat(rejected("connection-route-mismatch")).isEqualTo(before + 1);
        assertThat(storedPayloads(connection)).isEmpty();
    }
}
