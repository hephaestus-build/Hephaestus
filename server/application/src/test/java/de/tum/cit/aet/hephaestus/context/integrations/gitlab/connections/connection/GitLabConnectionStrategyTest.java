package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.ConnectInitiation.Disconnected;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.InitiateRequest;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

// A GitLab PAT has no provider uninstall event; disconnect must erase the mirrored content.
class GitLabConnectionStrategyTest extends BaseUnitTest {
    private static final String ORIGIN = "https://gitlab.example.test";
    private static final String FURTHER = "https://gitlab.example.org";
    private static final InitiateRequest REQUEST = new InitiateRequest(11L, IntegrationKind.GITLAB, null, "fresh", 3L);

    @Mock
    private StoredConnectionQuery connections;

    private GitLabConnectionStrategy strategy;

    @BeforeEach
    void setUp() {
        strategy = new GitLabConnectionStrategy(
                connections, new GitLabServers(new GitLabInstanceProperties(ORIGIN, List.of(FURTHER)), true));
    }

    @Test
    void shouldAskForEachDisconnectedGroupByItsIdTheNewestFirst() {
        disconnected(row(142L, ORIGIN, 42L), row(143L, ORIGIN, 43L));

        assertThat(strategy.initiate(REQUEST).candidates())
                .containsExactly(
                        new Disconnected(142L, question(ORIGIN, 42L)), new Disconnected(143L, question(ORIGIN, 43L)));
    }

    /** The token goes to the address that the operator configured, however the connection spelled it. */
    @Test
    void shouldFindTheServerInAnotherSpelling() {
        disconnected(row(7L, "HTTPS://GitLab.example.test:443/", 42L));

        assertThat(strategy.initiate(REQUEST).candidates())
                .containsExactly(new Disconnected(7L, question(ORIGIN, 42L)));
    }

    /** Two servers can give two groups the same id, so each question goes to the server of its own connection. */
    @Test
    void shouldAskForEachGroupAtItsOwnServer() {
        disconnected(row(142L, ORIGIN, 42L), row(143L, FURTHER, 42L));

        assertThat(strategy.initiate(REQUEST).candidates())
                .containsExactly(
                        new Disconnected(142L, question(ORIGIN, 42L)), new Disconnected(143L, question(FURTHER, 42L)));
    }

    @Test
    void shouldAskForNoGroupWithoutADisconnectedConnectionToTheServer() {
        disconnected(row(7L, "https://other.example.test", 42L));

        assertThatThrownBy(() -> strategy.initiate(REQUEST))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageStartingWith("This workspace has no disconnected GitLab connection.");
    }

    private void disconnected(StoredConnection... rows) {
        when(connections.findAll(11L, IntegrationKind.GITLAB)).thenReturn(List.of(rows));
    }

    private static Question question(String server, long group) {
        return new Question(server, "fresh", Long.toString(group), List.of());
    }

    private static StoredConnection row(long id, String serverUrl, long group) {
        return new StoredConnection(
                11L,
                new ConnectionFencingToken(id, IntegrationKind.GITLAB, 1L, 1L),
                false,
                new GitLabConfig(serverUrl, group, null),
                false,
                null,
                false,
                null);
    }
}
