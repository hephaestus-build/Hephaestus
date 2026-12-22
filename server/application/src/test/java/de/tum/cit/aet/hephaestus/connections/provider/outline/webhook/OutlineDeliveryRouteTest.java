package de.tum.cit.aet.hephaestus.connections.provider.outline.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks.Holder;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventSubscriptions.Subscription;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Target;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Which connections an Outline event is stored for, and whether it still belongs to one under the lock. */
class OutlineDeliveryRouteTest extends BaseUnitTest {

    private static final long WORKSPACE = 42L;
    private static final long CONNECTION = 71L;
    private static final String SUBJECT = "outline.sub-1.documents~update";
    private static final String ROUTE = "key/route";
    private static final OutlineConfig CONFIG = new OutlineConfig("https://wiki.example.com", null);
    private static final WorkspaceConnectionRef REF =
            new WorkspaceConnectionRef(IntegrationKind.OUTLINE, WORKSPACE, "team-1", CONNECTION);

    private final ConnectionWebhooks webhooks = mock(ConnectionWebhooks.class);
    private final OutlineDeliveryRoute deliveries = new OutlineDeliveryRoute(webhooks);

    /** Two workspaces can hold the same subscription ID, because two Outline servers issue their IDs separately. */
    @Test
    void shouldStoreAnEventOnlyForTheConnectionThatRegisteredItsRoute() {
        when(webhooks.holders(Target.SUBSCRIPTION, "sub-1"))
                .thenReturn(List.of(holder(43L, 72L, "key/other-route"), holder(WORKSPACE, CONNECTION, ROUTE)));

        assertThat(deliveries.holders(SUBJECT, Map.of(OutlineDeliveryRoute.ROUTE, ROUTE)))
                .contains(List.of(new Subscription(WORKSPACE, CONNECTION)));
    }

    @Test
    void shouldStoreAnEventForNoConnectionWithoutAVerifiedRouteOrASubscription() {
        assertThat(deliveries.holders(SUBJECT, Map.of())).contains(List.of());
        assertThat(deliveries.holders("outline.sub-1", Map.of(OutlineDeliveryRoute.ROUTE, ROUTE)))
                .contains(List.of());

        verifyNoInteractions(webhooks);
    }

    @Test
    void shouldKeepAnEventWhileItsRouteIsTheStoredOne() {
        stored(ConnectionWebhookFixtures.subscription("sub-1", ROUTE));

        assertThat(deliveries.matches(CONFIG, REF, Map.of(OutlineDeliveryRoute.ROUTE, ROUTE)))
                .isTrue();
    }

    @Test
    void shouldDropAnEventOfASubscriptionThatWasReplaced() {
        stored(ConnectionWebhookFixtures.subscription("sub-2", "key/new-route"));

        assertThat(deliveries.matches(CONFIG, REF, Map.of(OutlineDeliveryRoute.ROUTE, ROUTE)))
                .isFalse();
    }

    @Test
    void shouldDropAnEventWhenTheConnectionHasNoSubscriptionAnymore() {
        stored(WebhookSet.NONE);

        assertThat(deliveries.matches(CONFIG, REF, Map.of(OutlineDeliveryRoute.ROUTE, ROUTE)))
                .isFalse();
        assertThat(deliveries.matches(CONFIG, REF, Map.of())).isFalse();
    }

    private void stored(WebhookSet held) {
        when(webhooks.find(WORKSPACE, CONNECTION)).thenReturn(held);
    }

    private static Holder holder(long workspaceId, long connectionId, String route) {
        return new Holder(workspaceId, connectionId, new Hook(UUID.randomUUID(), null, "sub-1", null), route);
    }
}
