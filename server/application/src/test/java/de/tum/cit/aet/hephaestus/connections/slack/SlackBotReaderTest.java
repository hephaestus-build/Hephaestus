package de.tum.cit.aet.hephaestus.connections.slack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.slack.SlackBots.BoundBot;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class SlackBotReaderTest extends BaseUnitTest {
    private static final BearerToken TOKEN = new BearerToken("synthetic-token", null);

    private final ConnectionRepository connections = mock(ConnectionRepository.class);
    private final CredentialReader credentials = mock(CredentialReader.class);
    private final SlackBotReader bots = new SlackBotReader(connections, credentials);

    private Connection connection(@Nullable String botUserId, IntegrationState state) {
        var connection = new Connection(
                17L, IntegrationKind.SLACK, "T1", new SlackConfig("T1", botUserId, null, "Acme", null, Set.of()));
        ConnectionFixtures.reachState(connection, state);
        when(connections.findByIdAndWorkspaceId(42L, 17L)).thenReturn(Optional.of(connection));
        when(connections.findByWorkspaceIdAndKindAndInstanceKey(17L, IntegrationKind.SLACK, "T1"))
                .thenReturn(Optional.of(connection));
        return connection;
    }

    @Test
    void shouldReadTheBotOfThePinnedConnection() {
        var connection = connection("U1", IntegrationState.ACTIVE);
        when(credentials.credentialsOf(connection)).thenReturn(Optional.of(TOKEN));

        assertThat(bots.find(17L, 42L, "T1")).contains(new BoundBot("U1", TOKEN));
    }

    @Test
    void shouldReadTheBotForRestoreWithoutRecordingItsReadability() {
        var connection = connection("U1", IntegrationState.ACTIVE);
        when(credentials.readWithoutRecording(connection)).thenReturn(Optional.of(TOKEN));

        assertThat(bots.findForRestore(17L, "T1")).contains(new BoundBot("U1", TOKEN));
        verify(credentials, never()).credentialsOf(connection);
    }

    @Test
    void shouldReportAnUnreadableCredentialToARestore() {
        var connection = connection("U1", IntegrationState.ACTIVE);
        when(credentials.readWithoutRecording(connection))
                .thenThrow(new CredentialUnreadableException(42L, IntegrationKind.SLACK, new IllegalStateException()));

        assertThatThrownBy(() -> bots.findForRestore(17L, "T1")).isInstanceOf(CredentialUnreadableException.class);
    }

    @Test
    void shouldNotReadACredentialForAnotherTeamOrWithoutABotUser() {
        connection("U1", IntegrationState.ACTIVE);
        assertThat(bots.find(17L, 42L, "T2")).isEmpty();

        connection(null, IntegrationState.ACTIVE);
        assertThat(bots.find(17L, 42L, "T1")).isEmpty();
        assertThat(bots.findForRestore(17L, "T1")).isEmpty();
        verifyNoInteractions(credentials);
    }

    @Test
    void shouldNotReadACredentialOfADisconnectedConnection() {
        connection("U1", IntegrationState.UNINSTALLED);

        assertThat(bots.find(17L, 42L, "T1")).isEmpty();
        assertThat(bots.findForRestore(17L, "T1")).isEmpty();
        verifyNoInteractions(credentials);
    }
}
