package de.tum.cit.aet.hephaestus.connections.outline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.HookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.api.HookSet.Target;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHookFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHooks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHooks.Holder;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventSubscriptions.Subscription;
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
    private static final OutlineConfig CONFIG = new OutlineConfig("https://wiki.example.com");
    private static final IntegrationRef REF =
            new IntegrationRef(IntegrationKind.OUTLINE, WORKSPACE, "team-1", CONNECTION);

    private final ConnectionHooks hooks = mock(ConnectionHooks.class);
    private final OutlineDeliveryRoute deliveries = new OutlineDeliveryRoute(hooks);

    /** Two workspaces can hold the same subscription ID, because two Outline servers issue their IDs separately. */
    @Test
    void shouldStoreAnEventOnlyForTheConnectionThatRegisteredItsRoute() {
        when(hooks.holders(Target.SUBSCRIPTION, "sub-1"))
                .thenReturn(List.of(holder(43L, 72L, "key/other-route"), holder(WORKSPACE, CONNECTION, ROUTE)));

        assertThat(deliveries.holders(SUBJECT, Map.of(OutlineDeliveryRoute.ROUTE, ROUTE)))
                .contains(List.of(new Subscription(WORKSPACE, CONNECTION)));
    }

    @Test
    void shouldStoreAnEventForNoConnectionWithoutAVerifiedRouteOrASubscription() {
        assertThat(deliveries.holders(SUBJECT, Map.of())).contains(List.of());
        assertThat(deliveries.holders("outline.sub-1", Map.of(OutlineDeliveryRoute.ROUTE, ROUTE)))
                .contains(List.of());

        verifyNoInteractions(hooks);
    }

    @Test
    void shouldKeepAnEventWhileItsRouteIsTheStoredOne() {
        stored(ConnectionHookFixtures.subscription("sub-1", ROUTE));

        assertThat(deliveries.matches(CONFIG, REF, Map.of(OutlineDeliveryRoute.ROUTE, ROUTE)))
                .isTrue();
    }

    @Test
    void shouldDropAnEventOfASubscriptionThatWasReplaced() {
        stored(ConnectionHookFixtures.subscription("sub-2", "key/new-route"));

        assertThat(deliveries.matches(CONFIG, REF, Map.of(OutlineDeliveryRoute.ROUTE, ROUTE)))
                .isFalse();
    }

    @Test
    void shouldDropAnEventWhenTheConnectionHasNoSubscriptionAnymore() {
        stored(HookSet.NONE);

        assertThat(deliveries.matches(CONFIG, REF, Map.of(OutlineDeliveryRoute.ROUTE, ROUTE)))
                .isFalse();
        assertThat(deliveries.matches(CONFIG, REF, Map.of())).isFalse();
    }

    private void stored(HookSet held) {
        when(hooks.find(WORKSPACE, CONNECTION)).thenReturn(held);
    }

    private static Holder holder(long workspaceId, long connectionId, String route) {
        return new Holder(workspaceId, connectionId, new Hook(UUID.randomUUID(), null, "sub-1", null), route);
    }
}
