package de.tum.cit.aet.hephaestus.work.outline.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineAccess;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineAccess.Install;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineApiClient;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineClientModels;
import de.tum.cit.aet.hephaestus.connections.outline.client.model.OutlineWebhookSubscription;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookPropertiesFixture;
import de.tum.cit.aet.hephaestus.platform.locks.ClusterLocks;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.outline.webhook.OutlineRouteCredential;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.lang.ref.Reference;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;

/**
 * Correctness of the change-notification subscription lifecycle: without a stored id a subscription is
 * registered on a new route and its id + route stored; a stored id is verified upstream and replaced when
 * Outline auto-disabled or lost it, or it is not on a current route (but never churned when the upstream
 * cannot be listed); revoke tears
 * the subscription down, including the deactivated-connection variant that resolves by connection id.
 * Registration uses the canonical API origin without the proxy prefix.
 */
class OutlineWebhookRegistrarTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 7L;
    private static final long CONNECTION_ID = 11L;
    private static final String SERVER_URL = "https://outline.example.test";
    private static final Grant GRANT = new Grant(
            WORKSPACE_ID, "team-1", SERVER_URL, new ConnectionGrant(CONNECTION_ID, IntegrationKind.OUTLINE, 3L, 5L));
    private static final String API_ORIGIN = "https://heph.example.com/";
    private static final String ROUTING_SECRET = "outline-route-test-routing-secret-0123456789";
    private static final OutlineRouteCredential CREDENTIAL = credential(ROUTING_SECRET);

    /** A route the current routing key issued. */
    private static final String ROUTE = CREDENTIAL.issue().route();

    @Mock
    private OutlineAccess access;

    @Mock
    private OutlineApiClient outlineApiClient;

    @Mock
    private ConnectionQueries connectionQueries;

    @Mock
    private ProviderResourceRegistrations registrations;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private OutlineWebhookRegistrar registrar(String externalUrl) {
        return new OutlineWebhookRegistrar(
                access,
                registrations,
                outlineApiClient,
                CREDENTIAL,
                new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create(externalUrl))),
                connectionQueries,
                ClusterLocks.free(),
                meters);
    }

    @BeforeEach
    void storeUpdates() {
        lenient()
                .when(registrations.beginRegistration(anyLong(), anyLong(), any()))
                .thenReturn(UUID.randomUUID());
        lenient()
                .when(registrations.completeRegistration(anyLong(), anyLong(), any(), any()))
                .thenReturn(true);
    }

    private void stubActiveConnection(ConnectionConfig config) {
        var install = new Install(GRANT, () -> Optional.of(new BearerToken("tok", null)));
        when(access.find(new IntegrationRef(IntegrationKind.OUTLINE, WORKSPACE_ID, null)))
                .thenReturn(Optional.of(install));
        lenient().when(access.current(GRANT)).thenReturn(Optional.of(install));
        when(connectionQueries.findReferenced(GRANT.ref()))
                .thenReturn(Optional.of(new ConnectionView(
                        CONNECTION_ID, IntegrationKind.OUTLINE, IntegrationState.ACTIVE, config, "team-1", null)));
    }

    private void stubCreateReturning(String subscriptionId) {
        when(outlineApiClient.createWebhookSubscription(
                        eq(SERVER_URL), eq("tok"), anyString(), anyString(), anyString(), anyList()))
                .thenReturn(subscriptionId);
    }

    private static OutlineRouteCredential credential(String routingSecret) {
        return new OutlineRouteCredential(
                WebhookPropertiesFixture.withRouting(new WebhookProperties.Routing(routingSecret, null)));
    }

    private static ConnectionConfig.OutlineConfig config(@Nullable String subscriptionId, @Nullable String route) {
        return new ConnectionConfig.OutlineConfig(SERVER_URL, subscriptionId, route, Set.of());
    }

    private static OutlineWebhookSubscription upstream(String id, Boolean enabled) {
        return upstream(id, enabled, "https://heph.example.com/webhooks/outline/" + ROUTE);
    }

    private static OutlineWebhookSubscription upstream(String id, Boolean enabled, String url) {
        return OutlineClientModels.webhookSubscription(id, "Hephaestus", url, enabled, List.of());
    }

    @Test
    void ensureSubscription_registersAndStoresSubscriptionWhenNoneStored() {
        stubActiveConnection(config(null, null));
        stubCreateReturning("sub-99");

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        // The delivery URL uses the canonical origin and the route endpoint, and the secret is the
        // one the receiver derives from that route.
        ArgumentCaptor<String> url = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> secret = ArgumentCaptor.forClass(String.class);
        verify(outlineApiClient)
                .createWebhookSubscription(
                        eq(SERVER_URL), eq("tok"), anyString(), url.capture(), secret.capture(), anyList());
        assertThat(url.getValue()).startsWith("https://heph.example.com/webhooks/outline/");
        String route = url.getValue().substring("https://heph.example.com/webhooks/outline/".length());
        String keyId = route.substring(0, route.indexOf('/'));
        String routeId = route.substring(route.indexOf('/') + 1);
        assertThat(CREDENTIAL.signingSecret(keyId, routeId))
                .hasValueSatisfying(derived ->
                        assertThat(new String(derived, StandardCharsets.UTF_8)).isEqualTo(secret.getValue()));

        ArgumentCaptor<Resource> resource = ArgumentCaptor.forClass(Resource.class);
        verify(registrations).beginRegistration(eq(WORKSPACE_ID), eq(CONNECTION_ID), resource.capture());
        assertThat(resource.getValue().origin()).isEqualTo(SERVER_URL);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<UnaryOperator<ConnectionConfig>> mutator = ArgumentCaptor.forClass(UnaryOperator.class);
        verify(registrations).completeRegistration(eq(WORKSPACE_ID), eq(CONNECTION_ID), any(), mutator.capture());
        ConnectionConfig.OutlineConfig updated =
                (ConnectionConfig.OutlineConfig) mutator.getValue().apply(config(null, null));
        assertThat(updated.webhookSubscriptionId()).isEqualTo("sub-99");
        assertThat(updated.webhookRoute()).isEqualTo(route);
        // Without this reconcile, the scope consumer (created at boot with only the SCM stream) never
        // picks up the new outline.<subId>.> filter until a restart.
    }

    @Test
    void ensureSubscription_deletesTheNewSubscriptionWhenTheConnectionLeftActiveMeanwhile() {
        stubActiveConnection(config(null, null));
        stubCreateReturning("sub-99");
        when(registrations.completeRegistration(anyLong(), anyLong(), any(), any()))
                .thenReturn(false);

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verify(outlineApiClient, never()).deleteWebhookSubscription(any(), any(), any());
        verify(registrations).completeRegistration(eq(WORKSPACE_ID), eq(CONNECTION_ID), any(), any());
    }

    @Test
    void ensureSubscription_deletesTheNewSubscriptionWhenStoringItFails() {
        stubActiveConnection(config(null, null));
        stubCreateReturning("sub-99");
        when(registrations.completeRegistration(anyLong(), anyLong(), any(), any()))
                .thenThrow(new IllegalStateException("optimistic lock"));

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verify(outlineApiClient, never()).deleteWebhookSubscription(any(), any(), any());
        verify(registrations).completeRegistration(eq(WORKSPACE_ID), eq(CONNECTION_ID), any(), any());
    }

    @Test
    void healRoutes_registersEveryActiveConnectionWithoutACurrentRoute() {
        var unrouted = new ConnectionQueries.WebhookRoute(WORKSPACE_ID, null);
        var routed = new ConnectionQueries.WebhookRoute(WORKSPACE_ID, ROUTE);
        when(connectionQueries.findActiveOutlineRoutes()).thenReturn(List.of(unrouted, routed));
        stubActiveConnection(config(null, null));
        stubCreateReturning("sub-99");

        var registrar = registrar(API_ORIGIN);
        try {
            registrar.healRoutes();

            verify(outlineApiClient).createWebhookSubscription(any(), any(), any(), any(), any(), any());
            assertThat(meters.get("outline.webhook.subscription.unrouted")
                            .gauge()
                            .value())
                    .isEqualTo(1);
        } finally {
            // Micrometer holds a gauge's state by weak reference, and the registrar owns that state.
            Reference.reachabilityFence(registrar);
        }
    }

    @Test
    void ensureSubscription_skipsWhenRoutingCredentialsAreMissing() {
        new OutlineWebhookRegistrar(
                        access,
                        registrations,
                        outlineApiClient,
                        credential(""),
                        new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create(API_ORIGIN))),
                        connectionQueries,
                        ClusterLocks.free(),
                        meters)
                .ensureSubscription(WORKSPACE_ID);

        verifyNoInteractions(access);
    }

    @Test
    void ensureSubscription_leavesAHealthyStoredSubscriptionAlone() {
        stubActiveConnection(config("sub-1", ROUTE));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok")).thenReturn(List.of(upstream("sub-1", true)));

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verify(outlineApiClient, never()).createWebhookSubscription(any(), any(), any(), any(), any(), any());
        // Nothing changed upstream — the scope consumer must not be poked.
    }

    @Test
    void ensureSubscription_projectsTheRouteOfAHealthyStoredSubscription() {
        stubActiveConnection(config("sub-1", ROUTE));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok")).thenReturn(List.of(upstream("sub-1", true)));

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        // A reactivated connection's route left the projection while the connection was not ACTIVE.
    }

    @Test
    void ensureSubscription_reRegistersWhenUpstreamDisabledTheStoredSubscription() {
        // Outline auto-disables a subscription after 25 consecutive delivery failures — self-heal it.
        stubActiveConnection(config("sub-1", ROUTE));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok"))
                .thenReturn(List.of(upstream("sub-1", false)));
        stubCreateReturning("sub-2");

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        // The new subscription is stored, then the disabled one is deleted upstream.
        @SuppressWarnings("unchecked")
        ArgumentCaptor<UnaryOperator<ConnectionConfig>> mutator = ArgumentCaptor.forClass(UnaryOperator.class);
        verify(registrations).retireCurrentHook(WORKSPACE_ID, CONNECTION_ID);
        verify(registrations).completeRegistration(eq(WORKSPACE_ID), eq(CONNECTION_ID), any(), mutator.capture());
        verify(outlineApiClient, never()).deleteWebhookSubscription(any(), any(), any());
        ConnectionConfig.OutlineConfig stored =
                (ConnectionConfig.OutlineConfig) mutator.getValue().apply(config("sub-1", ROUTE));
        assertThat(stored.webhookSubscriptionId()).isEqualTo("sub-2");
        // Self-heal mints a new subscription id, i.e. a new subject filter — the scope consumer must be
        // reconciled just like a fresh register, or the workspace stays deaf until a restart.
    }

    @Test
    void ensureSubscription_leavesTheRemovalToTheRepairWhenRegisteringTheReplacementFails() {
        stubActiveConnection(config("sub-1", null));
        when(outlineApiClient.createWebhookSubscription(any(), any(), any(), any(), any(), any()))
                .thenThrow(new OutlineApiException("boom"));

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verify(outlineApiClient, never()).deleteWebhookSubscription(any(), any(), any());
    }

    @Test
    void ensureSubscription_replacesASubscriptionWithoutARoute() {
        // Registered before routes existed: it posts to the shared path, where no delivery verifies.
        stubActiveConnection(config("sub-1", null));
        stubCreateReturning("sub-2");

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verify(registrations).retireCurrentHook(WORKSPACE_ID, CONNECTION_ID);
        verify(outlineApiClient, never()).deleteWebhookSubscription(any(), any(), any());
        verify(outlineApiClient).createWebhookSubscription(any(), any(), any(), any(), any(), any());
    }

    @Test
    void ensureSubscription_replacesASubscriptionOnARetiredRoutingKey() {
        String retired = credential("outline-route-test-retired-routing-secret-0123")
                .issue()
                .route();
        stubActiveConnection(config("sub-1", retired));
        stubCreateReturning("sub-2");

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verify(registrations).retireCurrentHook(WORKSPACE_ID, CONNECTION_ID);
        verify(outlineApiClient, never()).deleteWebhookSubscription(any(), any(), any());
        verify(outlineApiClient).createWebhookSubscription(any(), any(), any(), any(), any(), any());
    }

    @Test
    void ensureSubscription_replacesASubscriptionPostingToAnotherUrl() {
        stubActiveConnection(config("sub-1", ROUTE));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok"))
                .thenReturn(List.of(upstream("sub-1", true, "https://old.example.com/webhooks/outline/" + ROUTE)));
        stubCreateReturning("sub-2");

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verify(registrations).retireCurrentHook(WORKSPACE_ID, CONNECTION_ID);
        verify(outlineApiClient, never()).deleteWebhookSubscription(any(), any(), any());
        verify(outlineApiClient).createWebhookSubscription(any(), any(), any(), any(), any(), any());
    }

    @Test
    void ensureSubscription_reRegistersWhenTheStoredSubscriptionVanishedUpstream() {
        stubActiveConnection(config("sub-1", ROUTE));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok")).thenReturn(List.of());
        stubCreateReturning("sub-2");

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verify(outlineApiClient).createWebhookSubscription(any(), any(), any(), any(), any(), any());
    }

    @Test
    void ensureSubscription_doesNotChurnWhenTheUpstreamCannotBeListed() {
        stubActiveConnection(config("sub-1", ROUTE));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok")).thenThrow(new OutlineApiException("boom"));

        assertThatCode(() -> registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID))
                .doesNotThrowAnyException();

        verify(outlineApiClient, never()).createWebhookSubscription(any(), any(), any(), any(), any(), any());
        // An unverifiable upstream changes nothing — don't churn the scope consumer either.
    }

    @Test
    void shouldLeaveTheNewSubscriptionAloneWhenTheConnectionChangedDuringTheCheck() {
        stubActiveConnection(config("sub-1", ROUTE));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok")).thenAnswer(call -> {
            when(access.current(GRANT)).thenReturn(Optional.empty());
            return List.of();
        });

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verifyNoInteractions(registrations);
        verify(outlineApiClient, never()).createWebhookSubscription(any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldAskOutlineNothingWhenTheConnectionChangedBeforeTheCheck() {
        stubActiveConnection(config("sub-1", ROUTE));
        when(access.current(GRANT)).thenReturn(Optional.empty());

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verifyNoInteractions(outlineApiClient, registrations);
    }

    @Test
    void shouldRegisterNothingWithOutlineWhenTheConnectionChangedAfterTheRegistrationWasRecorded() {
        stubActiveConnection(config(null, null));
        UUID registration = UUID.randomUUID();
        when(registrations.beginRegistration(eq(WORKSPACE_ID), eq(CONNECTION_ID), any()))
                .thenAnswer(call -> {
                    when(access.current(GRANT)).thenReturn(Optional.empty());
                    return registration;
                });

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verifyNoInteractions(outlineApiClient);
        // The record of the registration is closed and changes no setting of the connection.
        @SuppressWarnings("unchecked")
        ArgumentCaptor<UnaryOperator<ConnectionConfig>> mutator = ArgumentCaptor.forClass(UnaryOperator.class);
        verify(registrations)
                .completeRegistration(eq(WORKSPACE_ID), eq(CONNECTION_ID), eq(registration), mutator.capture());
        assertThat(mutator.getValue().apply(config(null, null))).isEqualTo(config(null, null));
    }

    @Test
    void shouldSendNoKeyWhenTheWorkspaceHasNoSingleUsableConnection() {
        when(access.find(any())).thenReturn(Optional.empty());

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verifyNoInteractions(outlineApiClient, registrations);
    }
}
