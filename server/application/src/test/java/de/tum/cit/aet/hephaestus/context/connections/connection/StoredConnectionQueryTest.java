package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository.DataHolder;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks.Holder;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.ConnectionView;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Target;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;

/** Which connection a delivery or stored data belongs to. */
class StoredConnectionQueryTest extends BaseUnitTest {
    private static final long WORKSPACE = 42L;
    private static final long CONNECTION = 71L;
    private static final String WEBHOOK = "sub-1";
    private static final String ROUTE = "key/route";

    @Mock
    private ConnectionRepository connections;

    @Mock
    private ConnectionWebhooks webhooks;

    @InjectMocks
    private StoredConnectionQuery query;

    @Test
    void shouldFindTheConnectionThatRegisteredTheWebhookOnThisRoute() {
        registered(holder(CONNECTION, WORKSPACE, ROUTE));
        stored(true);
        holds(ConnectionWebhookFixtures.subscription(WEBHOOK, ROUTE));

        assertThat(find(ROUTE)).map(StoredConnection::id).contains(CONNECTION);
    }

    @Test
    void shouldFindTheConnectionOfTheRouteWhenTwoHoldTheSameWebhookId() {
        registered(holder(72L, 43L, "key/other-route"), holder(CONNECTION, WORKSPACE, ROUTE));
        stored(true);
        holds(ConnectionWebhookFixtures.subscription(WEBHOOK, ROUTE));

        assertThat(find(ROUTE)).map(StoredConnection::id).contains(CONNECTION);
        verify(webhooks, never()).find(eq(43L), anyLong());
        verify(connections, never()).findStored(43L, IntegrationKind.OUTLINE, 72L);
    }

    @Test
    void shouldNotReadEitherConnectionWhenTwoRegistrationsClaimTheSameRoute() {
        registered(holder(CONNECTION, WORKSPACE, ROUTE), holder(72L, WORKSPACE, ROUTE));

        assertThat(find(ROUTE)).isEmpty();
        verify(connections, never()).findStored(eq(WORKSPACE), eq(IntegrationKind.OUTLINE), anyLong());
    }

    @Test
    void shouldNotReadTheNewestOfTwoActiveConnections() {
        when(connections.findViewsWithData(WORKSPACE, IntegrationKind.GITLAB))
                .thenReturn(List.of(
                        new ConnectionView(72L, IntegrationKind.GITLAB, ConnectionState.ACTIVE, "8", null),
                        new ConnectionView(CONNECTION, IntegrationKind.GITLAB, ConnectionState.ACTIVE, "7", null)));

        assertThat(query.findStored(WORKSPACE, IntegrationKind.GITLAB)).isEmpty();
        verify(connections, never()).findStored(eq(WORKSPACE), eq(IntegrationKind.GITLAB), anyLong());
    }

    @Test
    void shouldFindNothingForAWebhookThatNoConnectionHas() {
        registered();

        assertThat(find(ROUTE)).isEmpty();
    }

    @Test
    void shouldFindNothingForAnotherRoute() {
        registered(holder(CONNECTION, WORKSPACE, ROUTE));

        assertThat(find("key/other-route")).isEmpty();
    }

    @Test
    void shouldFindNothingForAWebhookWithoutAStoredRoute() {
        registered(holder(CONNECTION, WORKSPACE, null));

        assertThat(find(" ")).isEmpty();
    }

    @Test
    void shouldFindNothingWhenTheConnectionEnded() {
        registered(holder(CONNECTION, WORKSPACE, ROUTE));
        stored(false);

        assertThat(find(ROUTE)).isEmpty();
    }

    @Test
    void shouldFindNothingWhenTheWorkspaceNowUsesAnotherConnection() {
        registered(holder(72L, WORKSPACE, ROUTE));

        assertThat(find(ROUTE)).isEmpty();
    }

    @Test
    void shouldFindNothingWhenTheRouteWasReplacedDuringTheRead() {
        registered(holder(CONNECTION, WORKSPACE, ROUTE));
        stored(true);
        holds(ConnectionWebhookFixtures.subscription(WEBHOOK, "key/other-route"));

        assertThat(find(ROUTE)).isEmpty();
    }

    /** A reconnect, also at another server, forgets the webhook as it changes the fencing token. */
    @Test
    void shouldFindNothingWhenAReconnectForgotTheWebhookDuringTheRead() {
        registered(holder(CONNECTION, WORKSPACE, ROUTE));
        stored(true);
        holds(WebhookSet.NONE);

        assertThat(find(ROUTE)).isEmpty();
    }

    /** The new webhook can post to the same route, so only its own ID tells it from the earlier one. */
    @Test
    void shouldFindNothingWhenTheWebhookWasReplacedDuringTheRead() {
        registered(holder(CONNECTION, WORKSPACE, ROUTE));
        stored(true);
        holds(ConnectionWebhookFixtures.subscription("sub-2", ROUTE));

        assertThat(find(ROUTE)).isEmpty();
    }

    /** The database refuses two active connections of one account, and a workspace must not be guessed if it does not. */
    @ParameterizedTest
    @CsvSource(
            nullValues = "none",
            value = {
                "ACTIVE, none, 1",
                "DISCONNECTED, none, 1",
                "DISCONNECTED, ACTIVE, 2",
                "ACTIVE, DISCONNECTED, 1",
                "ACTIVE, ACTIVE, none",
                "DISCONNECTED, DISCONNECTED, none",
                "none, none, none"
            })
    void shouldNameTheWorkspaceThatStoresTheDataOfAnAccountOnlyWhenItIsCertain(
            @Nullable ConnectionState first, @Nullable ConnectionState second, @Nullable Long workspaceId) {
        var holders = new ArrayList<DataHolder>();
        if (first != null) holders.add(new DataHolder(1L, first == ConnectionState.ACTIVE));
        if (second != null) holders.add(new DataHolder(2L, second == ConnectionState.ACTIVE));
        when(connections.findDataHolders(IntegrationKind.SLACK.name(), "T1")).thenReturn(holders);

        assertThat(query.findWorkspaceIdWithData(IntegrationKind.SLACK, "T1"))
                .isEqualTo(Optional.ofNullable(workspaceId));
    }

    private Optional<StoredConnection> find(String route) {
        return query.findActive(IntegrationKind.OUTLINE, Target.SUBSCRIPTION, WEBHOOK, route);
    }

    private void registered(Holder... holders) {
        when(webhooks.holders(Target.SUBSCRIPTION, WEBHOOK)).thenReturn(List.of(holders));
    }

    private void holds(WebhookSet held) {
        when(webhooks.find(WORKSPACE, CONNECTION)).thenReturn(held);
    }

    private void stored(boolean active) {
        when(connections.findStored(WORKSPACE, IntegrationKind.OUTLINE, CONNECTION))
                .thenReturn(Optional.of(new StoredConnection(
                        WORKSPACE,
                        new ConnectionFencingToken(CONNECTION, IntegrationKind.OUTLINE, 2L, 4L),
                        active,
                        new OutlineConfig("https://wiki.example.com", "team-1"),
                        true,
                        null,
                        false,
                        null)));
    }

    private static Holder holder(long connectionId, long workspaceId, @Nullable String route) {
        return new Holder(workspaceId, connectionId, new Hook(UUID.randomUUID(), null, WEBHOOK, null), route);
    }
}
