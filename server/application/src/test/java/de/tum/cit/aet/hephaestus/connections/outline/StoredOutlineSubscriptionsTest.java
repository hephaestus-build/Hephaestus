package de.tum.cit.aet.hephaestus.connections.outline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionHookQueries;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHookFixtures;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.connections.outline.StoredOutlineSubscriptions.Created;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;

class StoredOutlineSubscriptionsTest extends BaseUnitTest {
    private static final String SERVER = "https://outline.example.test";
    private static final Grant GRANT =
            new Grant(7L, "team-1", SERVER, new ConnectionGrant(11L, IntegrationKind.OUTLINE, 3L, 5L));
    private static final HookSet STORED = ConnectionHookFixtures.subscription("sub-1", "key/old");
    private static final UUID HOOK = UUID.randomUUID();
    private static final String URL = "https://heph.example.test/webhooks/outline/key/new";

    @Mock
    private ProviderResourceRegistrations registrations;

    private StoredOutlineSubscriptions subscriptions;

    @Captor
    private ArgumentCaptor<UnaryOperator<HookSet>> update;

    @BeforeEach
    void setUp() {
        subscriptions = new StoredOutlineSubscriptions(
                mock(ConnectionQueries.class), mock(ConnectionHookQueries.class), registrations);
    }

    @Test
    void shouldRecordTheMarkerAndTheUrlThatFindALostRegistration() {
        UUID registration = UUID.randomUUID();
        when(registrations.beginRegistration(
                        7L,
                        11L,
                        3L,
                        5L,
                        STORED,
                        new Resource(
                                IntegrationKind.OUTLINE,
                                SERVER,
                                ResourceType.REGISTRATION,
                                "",
                                HOOK.toString(),
                                ProviderResourceAdapter.fingerprint(URL))))
                .thenReturn(registration);

        assertThat(subscriptions.begin(GRANT, STORED, HOOK, URL)).isEqualTo(registration);
    }

    @Test
    void shouldStoreTheSubscriptionWithItsRoute() {
        UUID registration = UUID.randomUUID();
        var created = new Resource(
                IntegrationKind.OUTLINE,
                SERVER,
                ResourceType.SUBSCRIPTION,
                "",
                "sub-2",
                ProviderResourceAdapter.fingerprint(URL));
        when(registrations.completeRegistration(eq(7L), eq(11L), eq(registration), eq(created), any()))
                .thenReturn(true);

        assertThat(subscriptions.complete(GRANT, registration, new Created(HOOK, "sub-2", URL, "key/new")))
                .isTrue();

        verify(registrations).completeRegistration(eq(7L), eq(11L), eq(registration), eq(created), update.capture());
        HookSet stored = update.getValue().apply(STORED);
        assertThat(stored.route()).isEqualTo("key/new");
        assertThat(stored.registration()).isNotNull().isNotEqualTo(STORED.registration());
        assertThat(stored.single())
                .contains(new HookSet.Hook(HOOK, null, "sub-2", ProviderResourceAdapter.fingerprint(URL)));
    }

    @Test
    void shouldKeepTheStoredSubscriptionWhenARegistrationWasNeverSent() {
        UUID registration = UUID.randomUUID();

        subscriptions.abandon(GRANT, registration);

        verify(registrations).cancelRegistration(7L, 11L, registration);
        verifyNoMoreInteractions(registrations);
    }
}
