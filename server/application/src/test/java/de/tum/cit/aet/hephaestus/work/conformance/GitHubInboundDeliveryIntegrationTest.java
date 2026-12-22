package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

class GitHubInboundDeliveryIntegrationTest extends InboundDeliveryContract {
    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private WebhookProperties webhookProperties;

    @Override
    IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    Connection connection(Workspace workspace) {
        long installation = Objects.requireNonNull(workspace.getId());
        var monitor = new RepositoryToMonitor();
        monitor.setWorkspace(workspace);
        monitor.setNativeId(installation);
        monitor.setNameWithOwner(workspace.getAccountLogin() + "/app");
        monitors.saveAndFlush(monitor);
        return installation(workspace, installation);
    }

    private Connection installation(Workspace workspace, long id) {
        return connection(
                workspace,
                Long.toString(id),
                new ConnectionConfig.GitHubAppConfig(id, workspace.getAccountLogin(), "https://github.com", Set.of()));
    }

    @Override
    String handledEvent() {
        return "issues";
    }

    @Override
    Map<String, String> unhandledEvents() {
        return Map.of("workflow_job", "workflow_job", "future_event", "other");
    }

    @Override
    Delivery delivery(Connection connection, String event, String id) {
        String body = """
                {"action":"opened","installation":{"id":%s},"repository":{"name":"app","owner":{"login":"%s"}},"private":"%s"}
                """.formatted(
                        connection.getInstanceKey(), connection.getWorkspace().getAccountLogin(), id);
        return new Delivery(
                "/webhooks/github",
                Map.of(
                        "X-GitHub-Event",
                        event,
                        "X-GitHub-Delivery",
                        id,
                        signatureHeader(),
                        "sha256=" + hmac(Objects.requireNonNull(webhookProperties.secret()), body)),
                body);
    }

    @Override
    String signatureHeader() {
        return "X-Hub-Signature-256";
    }

    @ParameterizedTest
    @CsvSource({"ACTIVE,UNINSTALLED", "UNINSTALLED,ACTIVE"})
    void shouldFollowTheInstallationInTheSignedBodyWhenAHeaderNamesAnother(
            IntegrationState signedState, IntegrationState headerState) {
        var connection = connect(signedState);
        long other = Long.parseLong(Objects.requireNonNull(connection.getInstanceKey())) + 1_000_000;
        var named = installation(connection.getWorkspace(), other);
        ConnectionFixtures.reachState(named, headerState);
        connections.saveAndFlush(named);
        var signed = delivery(connection, handledEvent(), UUID.randomUUID().toString());
        var headers = new LinkedHashMap<>(signed.headers());
        // Only the signed body names the installation. A header of the sender must not.
        headers.put("Hephaestus-GitHub-Installation-Id", Long.toString(other));

        assertThat(post(new Delivery(signed.path(), headers, signed.body()))).isEqualTo(HttpStatus.ACCEPTED);

        assertThat(storedPayloads(connection))
                .isEqualTo(signedState == IntegrationState.ACTIVE ? List.of(signed.body()) : List.of());
    }

    @Test
    void shouldRefuseAWorkEventThatIsRetaggedAsAnInstallationEvent() {
        var connection = connect(IntegrationState.ACTIVE);
        String id = UUID.randomUUID().toString();
        double before = rejected("invalid-event-route");

        assertThat(post(delivery(connection, "installation", id))).isEqualTo(HttpStatus.BAD_REQUEST);

        assertThat(rejected("invalid-event-route")).isEqualTo(before + 1);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE delivery_key = ?", Integer.class, "github-" + id))
                .isZero();
    }
}
