package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging;

import static com.slack.api.model.block.Blocks.asBlocks;
import static com.slack.api.model.block.Blocks.section;
import static com.slack.api.model.block.composition.BlockCompositions.markdownText;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assumptions.assumeThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialReaders;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.client.LocalSlack;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.client.SlackProperties;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential.SlackGrants;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceSummaryFixtures;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Live end-to-end check of the app's Slack messaging path against the real Slack Web API.
 *
 * <p>Exercises the full chain the production code uses — AES-GCM encrypt of the bot token into a
 * {@link Connection}, decrypt via {@link CredentialBundleConverter}, resolution through the real
 * {@link SlackGrants}, and a real {@code chat.postMessage} via {@link SlackMessageService}.
 * The only mocked seam is the DB lookup ({@link ConnectionRepository}).
 *
 * <p>Gated behind {@code @Tag("live")} and skipped unless {@code SLACK_BOT_TOKEN} +
 * {@code SLACK_E2E_CHANNEL} are present, so it never runs in normal CI. Run with:
 * {@code SLACK_BOT_TOKEN=xoxb-… SLACK_E2E_CHANNEL=C… ./gradlew :application:liveTest --tests SlackMessageServiceLiveTest}.
 */
@Tag("live")
class SlackMessageServiceLiveTest {

    @Test
    void postsRealMessageThroughEncryptedConnection() throws Exception {
        String botToken = System.getenv("SLACK_BOT_TOKEN");
        String channelId = System.getenv("SLACK_E2E_CHANNEL");
        assumeThat(botToken).as("SLACK_BOT_TOKEN env").isNotBlank();
        assumeThat(channelId).as("SLACK_E2E_CHANNEL env").isNotBlank();

        long workspaceId = 1L;

        // Real per-row AES-GCM encryption (same converter the app wires), AAD-bound to this row.
        CredentialBundleConverter converter = new CredentialBundleConverter("a".repeat(32));
        Connection connection = new Connection(
                workspaceId, IntegrationKind.SLACK, new SlackConfig("T-live-e2e", "hephaestus-test", null));
        ReflectionTestUtils.setField(connection, "id", 42L);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection.setCredentials(new BearerToken(botToken, null), converter);

        ConnectionRepository connections = mock(ConnectionRepository.class);
        var stored = new StoredConnection(
                workspaceId, connection.fencingToken(), true, connection.getConfig(), true, null, false, null);
        when(connections.findStored(workspaceId, IntegrationKind.SLACK, ConnectionState.ACTIVE))
                .thenReturn(List.of(stored));
        when(connections.findStored(workspaceId, IntegrationKind.SLACK, 42L)).thenReturn(Optional.of(stored));
        when(connections.findByIdAndWorkspaceId(42L, workspaceId)).thenReturn(Optional.of(connection));

        var credentials = CredentialReaders.storedCredentials(
                connections, converter, WorkspaceSummaryFixtures.active(workspaceId));
        var grants =
                new SlackGrants(new StoredConnectionQuery(connections, mock(ConnectionWebhooks.class)), credentials);
        // Prove the round-trip before we ever hit Slack: the stored blob decrypts back to the token.
        assertThat(credentials
                        .require(workspaceId, connection.fencingToken(), ConnectionPurpose.WORK)
                        .token())
                .isEqualTo(new BearerToken(botToken, null));
        var calls = LocalSlack.calls(LocalSlack.configOf(SlackProperties.SLACK), grants, (_, _, _) -> {});

        // The real send: block-kit payload through the app's SlackMessageService to the live channel.
        try (var service = new LocalSlackMessages(grants, calls)) {
            assertThatCode(() -> service.postAdmitted(
                            workspaceId,
                            new SlackMessageService.Outgoing(
                                    channelId,
                                    null,
                                    asBlocks(
                                            section(
                                                    s -> s.text(
                                                            markdownText(
                                                                    ":white_check_mark: Hephaestus #1198 Slack E2E — posted via the app's SlackMessageService (encrypted Connection → decrypt → chat.postMessage).")))),
                                    "Hephaestus #1198 Slack E2E",
                                    null),
                            () -> true))
                    .doesNotThrowAnyException();
        }
    }
}
