package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectInitiation.Disconnected;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.InitiateRequest;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

// A GitLab PAT has no provider uninstall event; disconnect must erase the mirrored content.
class GitLabConnectionStrategyTest extends BaseUnitTest {
    private static final String ORIGIN = "https://gitlab.example.test";
    private static final InitiateRequest REQUEST = new InitiateRequest(11L, IntegrationKind.GITLAB, null, "fresh", 3L);

    @Mock
    private StoredConnectionQuery connections;

    @Mock
    private WorkspaceRoots workspaces;

    @Mock
    private ConfiguredGitLabInstance instance;

    @InjectMocks
    private GitLabConnectionStrategy strategy;

    @Test
    void shouldAskForEachDisconnectedGroupByItsIdTheNewestFirst() {
        disconnected(row(142L, ORIGIN, 42L), row(143L, ORIGIN, 43L));

        assertThat(strategy.initiate(REQUEST).candidates())
                .containsExactly(new Disconnected(142L, question(42L)), new Disconnected(143L, question(43L)));
    }

    /** The token goes to the address that the operator configured, however the connection spelled it. */
    @Test
    void shouldFindTheServerInAnotherSpelling() {
        disconnected(row(7L, "HTTPS://GitLab.example.test:443/", 42L));

        assertThat(strategy.initiate(REQUEST).candidates()).containsExactly(new Disconnected(7L, question(42L)));
    }

    @Test
    void shouldStoreThePresentPathOfTheGroupWithTheReconnect() {
        strategy.reconnected(11L, "renamed-group");

        verify(workspaces).renameAccount(11L, "renamed-group");
    }

    @Test
    void shouldAskForNoGroupWithoutADisconnectedConnectionToTheServer() {
        disconnected(row(7L, "https://other.example.test", 42L));

        assertThatThrownBy(() -> strategy.initiate(REQUEST))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageStartingWith("This workspace has no disconnected GitLab connection.");
    }

    private void disconnected(StoredConnection... rows) {
        when(instance.require(null)).thenReturn(ORIGIN);
        when(connections.findAll(11L, IntegrationKind.GITLAB)).thenReturn(List.of(rows));
    }

    private static Question question(long group) {
        return new Question(ORIGIN, "fresh", Long.toString(group), List.of());
    }

    private static StoredConnection row(long id, String serverUrl, long group) {
        return new StoredConnection(
                11L,
                new ConnectionFencingToken(id, IntegrationKind.GITLAB, 1L, 1L),
                false,
                new GitLabConfig(serverUrl, group, null),
                false,
                null);
    }
}
