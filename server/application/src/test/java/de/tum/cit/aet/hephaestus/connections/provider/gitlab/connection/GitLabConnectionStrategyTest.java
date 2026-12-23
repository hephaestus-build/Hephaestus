package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.InitiateRequest;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConnectionRepository.DisconnectedRow;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.SelectedRepositoryVerifier.Account;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

// A GitLab PAT has no provider uninstall event; disconnect must erase the mirrored content.
class GitLabConnectionStrategyTest extends BaseUnitTest {
    private static final String ORIGIN = "https://gitlab.example.test";
    private static final InitiateRequest REQUEST = new InitiateRequest(11L, IntegrationKind.GITLAB, null, "fresh", 3L);
    private static final ResponseStatusException REFUSED =
            new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "refused");

    @Mock
    private GitLabConnectionRepository connections;

    @Mock
    private WorkspaceRoots workspaces;

    @Mock
    private ConfiguredGitLabInstance instance;

    @Mock
    private GitLabTokenValidationService tokenValidation;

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
    void shouldStoreThePresentPathOfTheGroupWithTheReconnect() {
        disconnected(row(7L, ORIGIN, 42L));
        tokenReaches(42L);

        strategy.reconnected(11L, strategy.initiate(REQUEST));

        verify(workspaces).renameAccount(11L, "renamed-group");
    }

    @Test
    void shouldRefuseATokenThatReachesOnlyAnotherGroup() {
        disconnected(row(7L, ORIGIN, 42L));
        tokenReaches(43L);

        assertThatThrownBy(() -> strategy.initiate(REQUEST)).isSameAs(REFUSED);
        verifyNoInteractions(workspaces);
    }

    @Test
    void shouldAskForNoOtherGroupWhenGitLabDoesNotAnswer() {
        disconnected(row(7L, ORIGIN, 42L), row(8L, ORIGIN, 43L));
        var unreachable = new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        when(tokenValidation.account("fresh", ORIGIN, 42L)).thenThrow(unreachable);

        assertThatThrownBy(() -> strategy.initiate(REQUEST)).isSameAs(unreachable);
        verify(tokenValidation, never()).account("fresh", ORIGIN, 43L);
    }

    @Test
    void shouldNotSendTheTokenWithoutADisconnectedConnectionToTheServer() {
        disconnected(row(7L, "https://other.example.test", 42L));

        assertThatThrownBy(() -> strategy.initiate(REQUEST))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageStartingWith("This workspace has no disconnected GitLab connection.");
        verifyNoInteractions(tokenValidation);
    }

    private void disconnected(DisconnectedRow... rows) {
        when(instance.require(null)).thenReturn(ORIGIN);
        when(connections.findDisconnected(11L)).thenReturn(List.of(rows));
    }

    private void tokenReaches(long group) {
        when(tokenValidation.account(eq("fresh"), eq(ORIGIN), anyLong())).thenAnswer(call -> {
            if (call.<Long>getArgument(2) != group) throw REFUSED;
            return new Account(group, "renamed-group");
        });
    }

    private static DisconnectedRow row(long id, String serverUrl, long group) {
        return new DisconnectedRow(id, new GitLabConfig(serverUrl, group, null));
    }
}
