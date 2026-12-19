package de.tum.cit.aet.hephaestus.integration.slack.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.core.privacy.spi.SlackReplyDeletion.Outcome;
import de.tum.cit.aet.hephaestus.integration.core.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.slack.SlackProperties;
import de.tum.cit.aet.hephaestus.integration.slack.credentials.SlackCredentialProvider;
import de.tum.cit.aet.hephaestus.integration.slack.metrics.SlackMetrics;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * A locator delete uses only the connection that its own workspace holds for the locator's team. The connection rows and
 * the Slack gateway are real; Slack is a stand-in.
 */
class SlackReplyDeletionIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionService connectionService;

    @Autowired
    private CredentialReader credentialReader;

    @Autowired
    private CredentialBundleConverter converter;

    @Test
    void shouldDeleteOnlyThroughTheOwningWorkspacesConnection() throws IOException {
        String team = "T" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT);
        long owner = workspace();
        long other = workspace();
        connect(owner, team);
        connect(other, team + "OTHER");
        String locator = "slack:" + team + "/D1/110.000001?question=" + UUID.randomUUID();
        var deletes = new CopyOnWriteArrayList<String>();

        try (MockWebServer slackApi = slackApi(deletes);
                var messages = new SlackMessageService(
                        new SlackCredentialProvider(connectionService, credentialReader),
                        new SlackRateLimitTracker(new SimpleMeterRegistry()),
                        new OutboundEgressGuard(() -> false, () -> false),
                        new SlackMetrics(new SimpleMeterRegistry()),
                        new SlackProperties(slackApi.url("/").toString()))) {
            var deletion = new SlackReplyDeletionAdapter(messages);

            assertThat(deletion.delete(other, locator, () -> true))
                    .isEqualTo(new Outcome.NotDeletable("no_active_slack_connection"));
            assertThat(deletes).isEmpty();
            assertThat(deletion.delete(owner, locator, () -> true)).isEqualTo(new Outcome.Deleted());
        }

        assertThat(deletes).containsExactly("Bearer xoxb-" + team);
    }

    private long workspace() {
        Workspace saved = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("delete-" + UUID.randomUUID()));
        return Objects.requireNonNull(saved.getId());
    }

    private void connect(long workspaceId, String team) {
        var connection = new Connection(
                workspaces.findById(workspaceId).orElseThrow(),
                IntegrationKind.SLACK,
                team,
                new ConnectionConfig.SlackConfig(team, "UBOT", null, Set.of()));
        connection.setCredentials(new BearerToken("xoxb-" + team, null), converter);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        connections.saveAndFlush(connection);
    }

    /** Records the token of each delete. */
    private static MockWebServer slackApi(CopyOnWriteArrayList<String> deletes) throws IOException {
        var server = new MockWebServer();
        server.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                if (!request.getUrl().encodedPath().equals("/api/chat.delete")) {
                    return new MockResponse.Builder().code(404).build();
                }
                deletes.add(Objects.requireNonNull(request.getHeaders().get("Authorization")));
                return new MockResponse.Builder()
                        .addHeader("Content-Type", "application/json")
                        .body("{\"ok\":true}")
                        .build();
            }
        });
        server.start();
        return server;
    }
}
