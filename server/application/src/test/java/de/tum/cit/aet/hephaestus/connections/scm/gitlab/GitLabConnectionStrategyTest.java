package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.InitiateRequest;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabConnectionRepository.DisconnectedRow;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;

// A GitLab PAT has no provider uninstall event; disconnect must erase the mirrored content.
class GitLabConnectionStrategyTest extends BaseUnitTest {
    private static final String ORIGIN = "https://gitlab.example.test";
    private static final InitiateRequest REQUEST = new InitiateRequest(11L, IntegrationKind.GITLAB, null, "fresh", 3L);

    @Mock
    private GitLabConnectionRepository connections;

    @Mock
    private WorkspaceProviderAccounts accounts;

    @Mock
    private GitLabWorkspaceInstance instance;

    @Mock
    private GitLabPreflightService preflight;

    @InjectMocks
    private GitLabConnectionStrategy strategy;

    @Test
    void shouldReconnectTheDisconnectedGroup() {
        disconnected(row(7L, ORIGIN, 42L));
        tokenReaches(42L);

        var reconnect = strategy.initiate(REQUEST);

        assertThat(reconnect.connectionId()).isEqualTo(7L);
        assertThat(reconnect.credentials()).isEqualTo(new BearerToken("fresh", null));
    }

    @Test
    void shouldFindTheServerInAnotherSpelling() {
        disconnected(row(7L, "HTTPS://GitLab.example.test:443/", 42L));
        tokenReaches(42L);

        assertThat(strategy.initiate(REQUEST).connectionId()).isEqualTo(7L);
    }

    @ParameterizedTest
    @ValueSource(longs = {42L, 43L})
    void shouldReconnectTheGroupOfTheTokenWhenTwoAreDisconnected(long group) {
        disconnected(row(142L, ORIGIN, 42L), row(143L, ORIGIN, 43L));
        tokenReaches(group);

        assertThat(strategy.initiate(REQUEST).connectionId()).isEqualTo(100 + group);
    }

    @Test
    void shouldRefuseAGroupThatIsNotTheDisconnectedOne() {
        disconnected(row(7L, ORIGIN, 42L));
        tokenReaches(43L);

        assertThatThrownBy(() -> strategy.initiate(REQUEST))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("The GitLab group has changed. Create a workspace for the new group.");
    }

    @Test
    void shouldNotSendTheTokenWithoutADisconnectedConnectionToTheServer() {
        disconnected(row(7L, "https://other.example.test", 42L));

        assertThatThrownBy(() -> strategy.initiate(REQUEST))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageStartingWith("This workspace has no disconnected GitLab connection.");
        verifyNoInteractions(preflight);
    }

    private void disconnected(DisconnectedRow... rows) {
        when(instance.require(null)).thenReturn(ORIGIN);
        when(connections.findDisconnected(11L)).thenReturn(List.of(rows));
    }

    private void tokenReaches(long group) {
        when(accounts.providerAccount(11L))
                .thenReturn(Optional.of(new WorkspaceProviderAccounts.ProviderAccount("group", null)));
        when(preflight.resolveAccountId("fresh", ORIGIN, "group")).thenReturn(group);
    }

    private static DisconnectedRow row(long id, String serverUrl, long group) {
        return new DisconnectedRow(id, new GitLabConfig(serverUrl, group, null));
    }
}
