package de.tum.cit.aet.hephaestus.connections.provider.slack.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.access.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.access.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackBots;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.CredentialReaders;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

class SlackCredentialProviderTest extends BaseUnitTest {

    @Mock
    private ConnectionService connectionService;

    private CredentialBundleConverter converter;
    private SlackCredentialProvider provider;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        converter = new CredentialBundleConverter("0123456789abcdef0123456789abcdef");
        provider = new SlackCredentialProvider(
                connectionService, CredentialReaders.forTests(converter), mock(SlackBots.class));
    }

    @Test
    void activeConnection_decryptsBotToken() {
        long workspaceId = 17L;
        Connection connection =
                new Connection(workspaceId, IntegrationKind.SLACK, new SlackConfig("T12345", "Acme", null));
        connection.setCredentials(new BearerToken("xoxb-secret-bot-token", null), converter);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        WorkspaceConnectionRef ref = new WorkspaceConnectionRef(IntegrationKind.SLACK, workspaceId, "T12345", 1L);
        when(connectionService.findReferenced(ref)).thenReturn(Optional.of(connection));

        Optional<CredentialBundle> resolved = provider.resolve(ref);

        assertThat(resolved).contains(new BearerToken("xoxb-secret-bot-token", null));
    }

    @Test
    void shouldReadTheTokenOfTheConnectionThatIsActiveNow() {
        long workspaceId = 17L;
        Connection connection =
                new Connection(workspaceId, IntegrationKind.SLACK, new SlackConfig("T12345", "Acme", null));
        connection.setCredentials(new BearerToken("xoxb-secret-bot-token", null), converter);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        when(connectionService.findActive(workspaceId, IntegrationKind.SLACK))
                .thenReturn(Optional.of(connection))
                .thenReturn(Optional.empty());

        assertThat(provider.resolveActive(workspaceId)).contains(new BearerToken("xoxb-secret-bot-token", null));
        assertThat(provider.resolveActive(workspaceId)).isEmpty();
    }

    @Test
    void shouldReadOnlyTheOriginalTeamsCredentialForAnEligibleReply() {
        long workspaceId = 17L;
        var reader = mock(CredentialReader.class);
        var deferredProvider = new SlackCredentialProvider(connectionService, reader, mock(SlackBots.class));
        var originalToken = new BearerToken("old-installation-token", null);
        assertThat(deferredProvider.resolveActiveTeam(workspaceId, "TOLD", () -> false))
                .isEmpty();
        verifyNoInteractions(connectionService, reader);

        when(reader.findActiveBearerToken(workspaceId, IntegrationKind.SLACK, "TOLD"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(originalToken));
        assertThat(deferredProvider.resolveActiveTeam(workspaceId, "TOLD", () -> true))
                .isEmpty();
        assertThat(deferredProvider.resolveActiveTeam(workspaceId, "TOLD", () -> true))
                .contains(originalToken);
    }
}
