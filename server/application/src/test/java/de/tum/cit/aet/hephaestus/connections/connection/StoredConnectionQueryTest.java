package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks.Holder;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Target;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

/** Which connection a delivery belongs to, by the webhook that it names and the route that received it. */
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
        verify(connections, never()).findStored(43L, IntegrationKind.OUTLINE);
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
        stored(true);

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
        when(connections.findStored(WORKSPACE, IntegrationKind.OUTLINE))
                .thenReturn(List.of(new StoredConnection(
                        WORKSPACE,
                        new ConnectionFencingToken(CONNECTION, IntegrationKind.OUTLINE, 2L, 4L),
                        active,
                        new OutlineConfig("https://wiki.example.com", "team-1"),
                        true,
                        null)));
    }

    private static Holder holder(long connectionId, long workspaceId, @Nullable String route) {
        return new Holder(workspaceId, connectionId, new Hook(UUID.randomUUID(), null, WEBHOOK, null), route);
    }
}
