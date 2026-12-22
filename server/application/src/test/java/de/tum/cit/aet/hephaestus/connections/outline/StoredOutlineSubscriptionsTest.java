package de.tum.cit.aet.hephaestus.connections.outline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Set;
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
    private static final ConnectionConfig.OutlineConfig STORED =
            new ConnectionConfig.OutlineConfig(SERVER, "sub-1", "key/old", Set.of());

    @Mock
    private ProviderResourceRegistrations registrations;

    private StoredOutlineSubscriptions subscriptions;

    @Captor
    private ArgumentCaptor<UnaryOperator<ConnectionConfig>> update;

    @BeforeEach
    void setUp() {
        subscriptions = new StoredOutlineSubscriptions(mock(ConnectionQueries.class), registrations);
    }

    @Test
    void shouldRecordTheMarkerAndTheUrlThatFindALostRegistration() {
        UUID registration = UUID.randomUUID();
        String url = "https://heph.example.test/webhooks/outline/key/new";
        when(registrations.beginRegistration(
                        7L,
                        11L,
                        new Resource(
                                IntegrationKind.OUTLINE,
                                SERVER,
                                ResourceType.REGISTRATION,
                                "",
                                "marker",
                                ProviderResourceAdapter.fingerprint(url))))
                .thenReturn(registration);

        assertThat(subscriptions.begin(GRANT, "marker", url)).isEqualTo(registration);
    }

    @Test
    void shouldStoreTheSubscriptionWithItsRoute() {
        UUID registration = UUID.randomUUID();
        when(registrations.completeRegistration(eq(7L), eq(11L), eq(registration), any()))
                .thenReturn(true);

        assertThat(subscriptions.complete(GRANT, registration, "sub-2", "key/new"))
                .isTrue();

        verify(registrations).completeRegistration(eq(7L), eq(11L), eq(registration), update.capture());
        assertThat(update.getValue().apply(STORED))
                .isEqualTo(new ConnectionConfig.OutlineConfig(SERVER, "sub-2", "key/new", Set.of()));
    }

    @Test
    void shouldKeepTheStoredSubscriptionWhenARegistrationWasNeverSent() {
        UUID registration = UUID.randomUUID();

        subscriptions.abandon(GRANT, registration);

        verify(registrations).completeRegistration(eq(7L), eq(11L), eq(registration), update.capture());
        assertThat(update.getValue().apply(STORED)).isEqualTo(STORED);
    }
}
