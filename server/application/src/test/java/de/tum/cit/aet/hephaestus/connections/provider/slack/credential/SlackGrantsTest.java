package de.tum.cit.aet.hephaestus.connections.provider.slack.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class SlackGrantsTest extends BaseUnitTest {
    private static final BearerToken TOKEN = new BearerToken("synthetic-token", null);
    private static final BearerToken NEW_TOKEN = new BearerToken("replacing-token", null);

    private final ConnectionService connections = mock(ConnectionService.class);
    private final CredentialReader credentials = mock(CredentialReader.class);
    private final SlackGrants grants = new SlackGrants(connections, credentials);

    private Connection connection(@Nullable String botUserId, ConnectionState state) {
        var connection =
                new Connection(17L, IntegrationKind.SLACK, new SlackConfig("T1", botUserId, null, "Acme", null));
        ReflectionTestUtils.setField(connection, "id", 42L);
        ConnectionFixtures.reachState(connection, state);
        lenient().when(connections.findInWorkspace(17L, 42L)).thenReturn(Optional.of(connection));
        lenient()
                .when(connections.findByProviderAccountId(17L, IntegrationKind.SLACK, "T1"))
                .thenReturn(Optional.of(connection));
        lenient().when(connections.findActive(17L, IntegrationKind.SLACK)).thenReturn(Optional.of(connection));
        return connection;
    }

    @Test
    void shouldGiveTheTokenThatTheConnectionStoresNow() {
        var connection = connection("U1", ConnectionState.ACTIVE);
        when(credentials.credentialsOf(connection))
                .thenReturn(Optional.of(TOKEN))
                .thenReturn(Optional.of(NEW_TOKEN));

        var grant = grants.find(17L).orElseThrow();

        assertThat(grant.teamId()).isEqualTo("T1");
        assertThat(grants.token(grant)).contains(TOKEN);
        assertThat(grants.token(grant)).contains(NEW_TOKEN);
    }

    @Test
    void shouldGiveNoTokenOfAConnectionThatWasMadeAgain() {
        connection("U1", ConnectionState.ACTIVE);
        var grant = grants.find(17L).orElseThrow();
        var older = new Grant(17L, 42L, "T1", grant.lifecycleGeneration() - 1);

        assertThat(grants.token(older)).isEmpty();
        assertThat(grants.tokenForRestore(older)).isEmpty();
        verifyNoInteractions(credentials);
    }

    @Test
    void shouldGiveNoTokenAfterTheConnectionEnded() {
        connection("U1", ConnectionState.ACTIVE);
        var grant = grants.find(17L).orElseThrow();
        connection("U1", ConnectionState.DISCONNECTED);

        assertThat(grants.token(grant)).isEmpty();
        assertThat(grants.findBot(17L, 42L, "T1")).isEmpty();
        assertThat(grants.findBot(17L, "T1")).isEmpty();
        verifyNoInteractions(credentials);
    }

    @Test
    void shouldFindTheConnectionOfTheTeamOnlyForAnEligibleReply() {
        assertThat(grants.find(17L, "T1", () -> false)).isEmpty();
        verifyNoInteractions(connections);

        connection("U1", ConnectionState.ACTIVE);
        assertThat(grants.find(17L, "T1", () -> true)).isPresent();
    }

    @Test
    void shouldFindTheBotOfThePinnedConnection() {
        connection("U1", ConnectionState.ACTIVE);

        var bot = grants.findBot(17L, 42L, "T1").orElseThrow();

        assertThat(bot.userId()).isEqualTo("U1");
        assertThat(grants.findBot(17L, "T1")).contains(bot);
        assertThat(grants.find(17L)).contains(bot.connection());
    }

    @Test
    void shouldFindNoBotForAnotherTeamOrWithoutABotUser() {
        connection("U1", ConnectionState.ACTIVE);
        assertThat(grants.findBot(17L, 42L, "T2")).isEmpty();

        connection(null, ConnectionState.ACTIVE);
        assertThat(grants.findBot(17L, 42L, "T1")).isEmpty();
        assertThat(grants.findBot(17L, "T1")).isEmpty();
    }

    @Test
    void shouldReadTheTokenForARestoreWithoutRecordingItsReadability() {
        var connection = connection("U1", ConnectionState.ACTIVE);
        var grant = grants.find(17L).orElseThrow();
        when(credentials.readWithoutRecording(connection)).thenReturn(Optional.of(TOKEN));

        assertThat(grants.tokenForRestore(grant)).contains(TOKEN);
        verify(credentials, never()).credentialsOf(connection);
    }

    @Test
    void shouldReportAnUnreadableTokenToARestore() {
        var connection = connection("U1", ConnectionState.ACTIVE);
        var grant = grants.find(17L).orElseThrow();
        when(credentials.readWithoutRecording(connection))
                .thenThrow(new CredentialUnreadableException(42L, IntegrationKind.SLACK, new IllegalStateException()));

        assertThatThrownBy(() -> grants.tokenForRestore(grant)).isInstanceOf(CredentialUnreadableException.class);
    }
}
