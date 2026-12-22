package de.tum.cit.aet.hephaestus.connections.outline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrants;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineConnectionRepository.SubscriptionRow;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;

/** Which connection takes a delivery that the receiver verified on a route. */
class OutlineConnectionResolverTest extends BaseUnitTest {
    private static final long WORKSPACE_ID = 42L;
    private static final long CONNECTION_ID = 71L;
    private static final String SERVER_URL = "https://wiki.example.com";
    private static final String OTHER_SERVER_URL = "https://other.example.com";
    private static final String ROUTE = "key/route";

    @Mock
    private ConnectionRepository connections;

    @Mock
    private OutlineConnectionRepository outlineConnections;

    @Mock
    private ConnectionGrants grants;

    @Mock
    private CredentialReader credentials;

    @Mock
    private WorkspaceLocks workspaces;

    private OutlineConnectionResolver resolver() {
        return new OutlineConnectionResolver(
                connections,
                outlineConnections,
                grants,
                credentials,
                workspaces,
                new OutlineOriginPolicy(Set.of(SERVER_URL, OTHER_SERVER_URL)),
                WorkspaceSummaryFixtures.active(WORKSPACE_ID));
    }

    private void registered(String subscriptionId, SubscriptionRow... rows) {
        when(outlineConnections.findActiveBySubscriptionId(subscriptionId)).thenReturn(List.of(rows));
    }

    private void connected(String serverUrl) {
        Connection connection = mock(Connection.class);
        lenient().when(connection.getId()).thenReturn(CONNECTION_ID);
        lenient().when(connection.getInstanceKey()).thenReturn("team-1");
        lenient()
                .when(connection.grant())
                .thenReturn(new ConnectionGrant(CONNECTION_ID, IntegrationKind.OUTLINE, 2L, 4L));
        lenient().when(connection.getState()).thenReturn(IntegrationState.ACTIVE);
        lenient()
                .when(connection.getConfig())
                .thenReturn(new ConnectionConfig.OutlineConfig(serverUrl, "sub-1", ROUTE, Set.of()));
        when(connections.findConnected(WORKSPACE_ID, IntegrationKind.OUTLINE)).thenReturn(List.of(connection));
    }

    private static SubscriptionRow row(long workspaceId, @Nullable String serverUrl, @Nullable String route) {
        return row(CONNECTION_ID, workspaceId, serverUrl, route);
    }

    private static SubscriptionRow row(
            long connectionId, long workspaceId, @Nullable String serverUrl, @Nullable String route) {
        return new SubscriptionRow() {
            @Override
            public long getConnectionId() {
                return connectionId;
            }

            @Override
            public long getWorkspaceId() {
                return workspaceId;
            }

            @Override
            public @Nullable String getServerUrl() {
                return serverUrl;
            }

            @Override
            public @Nullable String getRoute() {
                return route;
            }
        };
    }

    @Test
    void shouldGiveTheDeliveryToTheConnectionThatRegisteredItsSubscriptionOnThisRoute() {
        registered("sub-1", row(WORKSPACE_ID, SERVER_URL, ROUTE));
        connected(SERVER_URL);

        var grant = resolver().forDelivery("sub-1", ROUTE).orElseThrow();

        assertThat(grant.workspaceId()).isEqualTo(WORKSPACE_ID);
        assertThat(grant.connectionId()).isEqualTo(CONNECTION_ID);
        assertThat(grant.serverUrl()).isEqualTo(SERVER_URL);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "key/other-route")
    void shouldDropADeliveryThatCameInOnAnotherRoute(@Nullable String route) {
        registered("sub-1", row(WORKSPACE_ID, SERVER_URL, ROUTE));

        assertThat(resolver().forDelivery("sub-1", route)).isEmpty();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = " ")
    void shouldDropADeliveryWhenTheSubscriptionHasNoStoredRoute(@Nullable String storedRoute) {
        registered("sub-1", row(WORKSPACE_ID, SERVER_URL, storedRoute));

        assertThat(resolver().forDelivery("sub-1", storedRoute)).isEmpty();
    }

    @Test
    void shouldDropADeliveryOfASubscriptionThatNoConnectionHas() {
        registered("forged");

        assertThat(resolver().forDelivery("forged", ROUTE)).isEmpty();
    }

    @Test
    void shouldDropADeliveryWhenTwoConnectionsHaveItsSubscription() {
        registered("sub-1", row(WORKSPACE_ID, SERVER_URL, ROUTE), row(43L, SERVER_URL, ROUTE));

        assertThat(resolver().forDelivery("sub-1", ROUTE)).isEmpty();
    }

    @Test
    void shouldDropADeliveryOfAServerThatTheOperatorNoLongerAllows() {
        registered("sub-1", row(WORKSPACE_ID, "https://removed.example.com", ROUTE));
        connected("https://removed.example.com");

        assertThat(resolver().forDelivery("sub-1", ROUTE)).isEmpty();
    }

    @Test
    void shouldDropADeliveryWhenTheWorkspaceHasNoUsableConnection() {
        registered("sub-1", row(WORKSPACE_ID, SERVER_URL, ROUTE));
        when(connections.findConnected(WORKSPACE_ID, IntegrationKind.OUTLINE)).thenReturn(List.of());

        assertThat(resolver().forDelivery("sub-1", ROUTE)).isEmpty();
    }

    @Test
    void shouldDropADeliveryWhenTheWorkspaceNowUsesAnotherConnection() {
        registered("sub-1", row(72L, WORKSPACE_ID, SERVER_URL, ROUTE));
        connected(SERVER_URL);

        assertThat(resolver().forDelivery("sub-1", ROUTE)).isEmpty();
    }

    /** The other server is allowed too, so only the comparison with the registered one can drop the delivery. */
    @Test
    void shouldDropADeliveryWhenTheConnectionNowUsesAnotherServer() {
        registered("sub-1", row(WORKSPACE_ID, SERVER_URL, ROUTE));
        connected(OTHER_SERVER_URL);

        assertThat(resolver().forDelivery("sub-1", ROUTE)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void shouldNotReadTheDatabaseForADeliveryWithoutASubscription(String subscriptionId) {
        assertThat(resolver().forDelivery(subscriptionId, ROUTE)).isEmpty();

        verifyNoInteractions(connections);
    }
}
