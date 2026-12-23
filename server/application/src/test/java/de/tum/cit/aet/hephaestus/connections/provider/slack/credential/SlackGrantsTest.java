package de.tum.cit.aet.hephaestus.connections.provider.slack.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Bot;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Purpose;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

class SlackGrantsTest extends BaseUnitTest {
    private static final BearerToken TOKEN = new BearerToken("synthetic-token", null);
    private static final BearerToken NEW_TOKEN = new BearerToken("replacing-token", null);

    private final ConnectionRepository connections = mock(ConnectionRepository.class);
    private final CredentialReader credentials = mock(CredentialReader.class);
    private final WorkspaceSummaryQuery workspaces = WorkspaceSummaryFixtures.active(17L);
    private final SlackGrants grants = new SlackGrants(new StoredConnectionQuery(connections), credentials, workspaces);

    private void connection(@Nullable String botUserId, ConnectionState state) {
        var connection =
                new Connection(17L, IntegrationKind.SLACK, new SlackConfig("T1", botUserId, null, "Acme", null));
        ReflectionTestUtils.setField(connection, "id", 42L);
        ConnectionFixtures.reachState(connection, state);
        lenient().when(connections.findByIdAndWorkspaceId(42L, 17L)).thenReturn(Optional.of(connection));
        lenient()
                .when(connections.findActive(17L, IntegrationKind.SLACK))
                .thenReturn(Optional.of(connection).filter(_ -> state == ConnectionState.ACTIVE));
    }

    @Test
    void shouldGiveTheTokenThatTheConnectionStoresNow() {
        connection("U1", ConnectionState.ACTIVE);
        when(credentials.findBearerToken(any(StoredConnection.class)))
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
        assertThat(grants.findBot(17L, 42L, "T1", Purpose.WORK)).isEmpty();
        assertThat(grants.findBot(17L, "T1", Purpose.WORK)).isEmpty();
        verifyNoInteractions(credentials);
    }

    @Test
    void shouldFindTheConnectionOfTheTeamOnlyForAnEligibleReply() {
        assertThat(grants.find(17L, "T1", Purpose.WORK, () -> false)).isEmpty();
        verifyNoInteractions(connections);

        connection("U1", ConnectionState.ACTIVE);
        assertThat(grants.find(17L, "T1", Purpose.WORK, () -> true)).isPresent();
    }

    @Test
    void shouldFindTheBotOfThePinnedConnection() {
        connection("U1", ConnectionState.ACTIVE);

        var bot = grants.findBot(17L, 42L, "T1", Purpose.WORK).orElseThrow();

        assertThat(bot.userId()).isEqualTo("U1");
        assertThat(grants.findBot(17L, "T1", Purpose.WORK)).contains(bot);
        assertThat(grants.find(17L)).contains(bot.connection());
    }

    @Test
    void shouldFindNoBotForAnotherTeamOrWithoutABotUser() {
        connection("U1", ConnectionState.ACTIVE);
        assertThat(grants.findBot(17L, 42L, "T2", Purpose.WORK)).isEmpty();

        connection(null, ConnectionState.ACTIVE);
        assertThat(grants.findBot(17L, 42L, "T1", Purpose.WORK)).isEmpty();
        assertThat(grants.findBot(17L, "T1", Purpose.WORK)).isEmpty();
    }

    @Test
    void shouldReadTheTokenForARestoreWithoutRecordingItsReadability() {
        connection("U1", ConnectionState.ACTIVE);
        var grant = grants.find(17L).orElseThrow();
        when(credentials.findBearerTokenWithoutRecording(any(StoredConnection.class)))
                .thenReturn(Optional.of(TOKEN));

        assertThat(grants.tokenForRestore(grant)).contains(TOKEN);
        verify(credentials, never()).findBearerToken(any(StoredConnection.class));
    }

    @Test
    void shouldReportAnUnreadableTokenToARestore() {
        connection("U1", ConnectionState.ACTIVE);
        var grant = grants.find(17L).orElseThrow();
        when(credentials.findBearerTokenWithoutRecording(any(StoredConnection.class)))
                .thenThrow(new CredentialUnreadableException(42L, IntegrationKind.SLACK, new IllegalStateException()));

        assertThatThrownBy(() -> grants.tokenForRestore(grant)).isInstanceOf(CredentialUnreadableException.class);
    }

    @Test
    void shouldFindNothingWhileTheWorkspaceIsNotActive() {
        connection("U1", ConnectionState.ACTIVE);
        WorkspaceSummaryFixtures.suspend(workspaces, 17L);

        assertThat(grants.find(17L)).isEmpty();
        assertThat(grants.find(17L, "T1", Purpose.WORK, () -> true)).isEmpty();
        assertThat(grants.findBot(17L, 42L, "T1", Purpose.WORK)).isEmpty();
        assertThat(grants.findBot(17L, "T1", Purpose.WORK)).isEmpty();
    }

    @Test
    void shouldGiveNoTokenAfterTheWorkspaceStopped() {
        connection("U1", ConnectionState.ACTIVE);
        var grant = grants.find(17L).orElseThrow();
        WorkspaceSummaryFixtures.suspend(workspaces, 17L);

        assertThat(grants.token(grant)).isEmpty();
        assertThat(grants.tokenForRestore(grant)).isEmpty();
        verifyNoInteractions(credentials);
    }

    @ParameterizedTest
    @EnumSource(value = Purpose.class, names = "WORK", mode = EnumSource.Mode.EXCLUDE)
    void shouldReachSlackForWhatAPersonIsOwedWhileTheWorkspaceIsNotActive(Purpose purpose) {
        connection("U1", ConnectionState.ACTIVE);
        when(credentials.findBearerToken(any(StoredConnection.class))).thenReturn(Optional.of(TOKEN));
        WorkspaceSummaryFixtures.suspend(workspaces, 17L);

        var grant = grants.find(17L, purpose).orElseThrow();

        assertThat(grant.purpose()).isEqualTo(purpose);
        assertThat(grants.token(grant)).contains(TOKEN);
        assertThat(grants.find(17L, "T1", purpose, () -> true)).contains(grant);
        assertThat(grants.findBot(17L, 42L, "T1", purpose)).map(Bot::connection).contains(grant);

        connection("U1", ConnectionState.DISCONNECTED);
        assertThat(grants.token(grant)).isEmpty();
        assertThat(grants.find(17L, purpose)).isEmpty();
    }
}
