package de.tum.cit.aet.hephaestus.connections.provider.outline.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.outline.webhook.StoredOutlineWebhookSubscriptions.Created;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;

class StoredOutlineWebhookSubscriptionsTest extends BaseUnitTest {
    private static final String SERVER = "https://outline.example.test";
    private static final Grant GRANT =
            new Grant(7L, "team-1", SERVER, new ConnectionFencingToken(11L, IntegrationKind.OUTLINE, 3L, 5L));
    private static final WebhookSet STORED = ConnectionWebhookFixtures.subscription("sub-1", "key/old");
    private static final UUID HOOK = UUID.randomUUID();
    private static final String URL = "https://heph.example.test/webhooks/outline/key/new";

    @Mock
    private ProviderResourceRegistrations registrations;

    private StoredOutlineWebhookSubscriptions webhookSubscriptions;

    @Captor
    private ArgumentCaptor<UnaryOperator<WebhookSet>> update;

    @BeforeEach
    void setUp() {
        webhookSubscriptions = new StoredOutlineWebhookSubscriptions(
                mock(ConnectionQueries.class), mock(ConnectionWebhookQueries.class), registrations);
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

        assertThat(webhookSubscriptions.begin(GRANT, STORED, HOOK, URL)).isEqualTo(registration);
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

        assertThat(webhookSubscriptions.complete(GRANT, registration, new Created(HOOK, "sub-2", URL, "key/new")))
                .isTrue();

        verify(registrations).completeRegistration(eq(7L), eq(11L), eq(registration), eq(created), update.capture());
        WebhookSet stored = update.getValue().apply(STORED);
        assertThat(stored.route()).isEqualTo("key/new");
        assertThat(stored.registration()).isNotNull().isNotEqualTo(STORED.registration());
        assertThat(stored.single())
                .contains(new WebhookSet.Hook(HOOK, null, "sub-2", ProviderResourceAdapter.fingerprint(URL)));
    }

    @Test
    void shouldKeepTheStoredSubscriptionWhenARegistrationWasNeverSent() {
        UUID registration = UUID.randomUUID();

        webhookSubscriptions.abandon(GRANT, registration);

        verify(registrations).cancelRegistration(7L, 11L, registration);
        verifyNoMoreInteractions(registrations);
    }
}
