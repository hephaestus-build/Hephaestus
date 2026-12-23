package de.tum.cit.aet.hephaestus.connections.provider.outline.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookQueries;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookRoutingProperties;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Target;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineApiClient;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineClientModels;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineKeys;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineWebhookSubscription;
import de.tum.cit.aet.hephaestus.connections.provider.outline.webhook.StoredOutlineWebhookSubscriptions.Created;
import de.tum.cit.aet.hephaestus.platform.errors.PublicAddressNotConfirmedException;
import de.tum.cit.aet.hephaestus.platform.locks.ClusterLocks;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.http.HttpHeaders;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * Correctness of the webhook subscription lifecycle: without a stored id a subscription is
 * registered on a new route and its id + route stored; a stored id is verified upstream and replaced when
 * Outline auto-disabled or lost it, or it is not on a current route (but never churned when the upstream
 * cannot be listed); revoke tears
 * the subscription down, including the deactivated-connection variant that resolves by connection id.
 * Registration uses the canonical API origin without the proxy prefix.
 */
class OutlineWebhookSubscriptionRegistrarTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 7L;
    private static final long CONNECTION_ID = 11L;
    private static final String SERVER_URL = "https://outline.example.test";
    private static final Grant GRANT = new Grant(
            WORKSPACE_ID,
            "team-1",
            SERVER_URL,
            new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.OUTLINE, 3L, 5L));
    private static final String OLD_ORIGIN = "https://old.example.com";
    private static final String API_ORIGIN = "https://heph.example.com/";
    private static final String ROUTING_SECRET = "outline-route-test-routing-secret-0123456789";
    private static final OutlineWebhookSigningSecret CREDENTIAL = credential(ROUTING_SECRET);

    /** A route the current routing key issued. */
    private static final String ROUTE = CREDENTIAL.issue().route();

    @Mock
    private OutlineAccess access;

    @Mock
    private OutlineKeys keys;

    @Mock
    private OutlineApiClient outlineApiClient;

    @Mock
    private ConnectionQueries connectionQueries;

    @Mock
    private StoredOutlineWebhookSubscriptions webhookSubscriptions;

    @Mock
    private ConnectionWebhookQueries hooks;

    @Mock
    private ConnectionProblemRecorder recorder;

    private final InstanceWebhooksFixture installation =
            new InstanceWebhooksFixture(new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create(API_ORIGIN))));

    private OutlineWebhookSubscriptionRegistrar registrar(String externalUrl) {
        return new OutlineWebhookSubscriptionRegistrar(
                access,
                keys,
                webhookSubscriptions,
                outlineApiClient,
                CREDENTIAL,
                new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create(externalUrl))),
                installation,
                connectionQueries,
                hooks,
                recorder,
                ClusterLocks.free());
    }

    @BeforeEach
    void storeUpdates() {
        lenient()
                .when(webhookSubscriptions.begin(any(), any(), any(), anyString()))
                .thenReturn(UUID.randomUUID());
        lenient().when(webhookSubscriptions.complete(any(), any(), any())).thenReturn(true);
    }

    private void stubActiveConnection(WebhookSet stored) {
        when(keys.keyOf(GRANT)).thenReturn(Optional.of(new BearerToken("tok", null)));
        when(access.findActive(WORKSPACE_ID)).thenReturn(Optional.of(GRANT));
        lenient().when(access.current(GRANT)).thenReturn(Optional.of(GRANT));
        when(webhookSubscriptions.find(GRANT)).thenReturn(Optional.of(stored));
    }

    private static ConnectionView snapshot(long connectionId) {
        return new ConnectionView(connectionId, IntegrationKind.OUTLINE, ConnectionState.ACTIVE, null, null);
    }

    private void stubCreateReturning(String subscriptionId) {
        when(outlineApiClient.createWebhookSubscription(
                        eq(SERVER_URL), eq("tok"), anyString(), anyString(), anyString(), anyList()))
                .thenReturn(subscriptionId);
    }

    private static OutlineWebhookSigningSecret credential(String routingSecret) {
        return new OutlineWebhookSigningSecret(new WebhookRoutingProperties(routingSecret, null));
    }

    /** What the connection holds: one subscription, on a route once routes existed. */
    private static WebhookSet held(String subscriptionId, @Nullable String route) {
        return new WebhookSet(
                UUID.randomUUID(),
                Target.SUBSCRIPTION,
                route,
                List.of(new Hook(UUID.randomUUID(), null, subscriptionId, null)));
    }

    private static Created created(String subscriptionId) {
        return argThat(created -> created != null && subscriptionId.equals(created.subscriptionId()));
    }

    private static OutlineWebhookSubscription upstream(String id, Boolean enabled) {
        return upstream(id, enabled, "https://heph.example.com/webhooks/outline/" + ROUTE);
    }

    private static OutlineWebhookSubscription upstream(String id, Boolean enabled, String url) {
        return OutlineClientModels.webhookSubscription(id, "Hephaestus", url, enabled, List.of());
    }

    @Test
    void ensureSubscription_registersAndStoresSubscriptionWhenNoneStored() {
        stubActiveConnection(WebhookSet.NONE);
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

        // The grant is the one admitted before the first call to Outline.
        ArgumentCaptor<UUID> hook = ArgumentCaptor.forClass(UUID.class);
        verify(webhookSubscriptions).begin(eq(GRANT), eq(WebhookSet.NONE), hook.capture(), eq(url.getValue()));
        verify(webhookSubscriptions)
                .complete(eq(GRANT), any(), eq(new Created(hook.getValue(), "sub-99", url.getValue(), route)));
        // The marker in the subscription's name at Outline is the id of the stored webhook.
        verify(outlineApiClient)
                .createWebhookSubscription(
                        eq(SERVER_URL),
                        eq("tok"),
                        contains(hook.getValue().toString()),
                        anyString(),
                        anyString(),
                        anyList());
        // Without this reconcile, the scope consumer (created at boot with only the SCM stream) never
        // picks up the new outline.<subId>.> filter until a restart.
    }

    @Test
    void ensureSubscription_leavesTheRemovalToTheCompletionWhenTheConnectionLeftActiveMeanwhile() {
        stubActiveConnection(WebhookSet.NONE);
        stubCreateReturning("sub-99");
        when(webhookSubscriptions.complete(any(), any(), any())).thenReturn(false);

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verify(outlineApiClient, never()).deleteWebhookSubscription(any(), any(), any());
        verify(webhookSubscriptions).complete(eq(GRANT), any(), created("sub-99"));
    }

    @Test
    void ensureSubscription_deletesNothingAtOutlineWhenStoringTheNewSubscriptionFails() {
        stubActiveConnection(WebhookSet.NONE);
        stubCreateReturning("sub-99");
        when(webhookSubscriptions.complete(any(), any(), any()))
                .thenThrow(new IllegalStateException("optimistic lock"));

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verify(outlineApiClient, never()).deleteWebhookSubscription(any(), any(), any());
        verify(webhookSubscriptions).complete(eq(GRANT), any(), created("sub-99"));
    }

    @Test
    void healRoutes_registersEveryActiveConnectionWithoutACurrentRoute() {
        long routedWorkspace = 8L;
        when(connectionQueries.findWorkspaceIdsByKindAndState(IntegrationKind.OUTLINE, ConnectionState.ACTIVE))
                .thenReturn(List.of(WORKSPACE_ID, routedWorkspace));
        when(connectionQueries.findActive(WORKSPACE_ID, IntegrationKind.OUTLINE))
                .thenReturn(Optional.of(snapshot(CONNECTION_ID)));
        when(connectionQueries.findActive(routedWorkspace, IntegrationKind.OUTLINE))
                .thenReturn(Optional.of(snapshot(12L)));
        when(hooks.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(WebhookSet.NONE);
        when(hooks.find(routedWorkspace, 12L)).thenReturn(held("sub-1", ROUTE));
        stubActiveConnection(WebhookSet.NONE);
        stubCreateReturning("sub-99");

        var registrar = registrar(API_ORIGIN);
        registrar.healRoutes();

        verify(outlineApiClient).createWebhookSubscription(any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldRegisterTheSubscriptionWhenTheConnectionStarts() {
        stubActiveConnection(WebhookSet.NONE);
        stubCreateReturning("sub-99");

        registrar(API_ORIGIN)
                .onActivated(
                        new ConnectionLifecycleEvent.Activated(CONNECTION_ID, WORKSPACE_ID, IntegrationKind.OUTLINE));

        verify(outlineApiClient).createWebhookSubscription(any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldLeaveTheStartOfAnotherToolAlone() {
        registrar(API_ORIGIN)
                .onActivated(
                        new ConnectionLifecycleEvent.Activated(CONNECTION_ID, WORKSPACE_ID, IntegrationKind.GITLAB));

        verifyNoInteractions(access, outlineApiClient);
    }

    /** The heal sees a current route in the database and asks Outline nothing, so only this check can find the loss. */
    @Test
    void shouldReplaceASubscriptionThatWasDeletedInOutlineAtTheCheckAndGoOnAfterAFailure() {
        long failing = 6L;
        when(connectionQueries.findWorkspaceIdsByKindAndState(IntegrationKind.OUTLINE, ConnectionState.ACTIVE))
                .thenReturn(List.of(failing, WORKSPACE_ID));
        when(access.findActive(failing)).thenThrow(new IllegalStateException("unreadable"));
        stubActiveConnection(held("sub-1", ROUTE));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok")).thenReturn(List.of());
        stubCreateReturning("sub-99");

        registrar(API_ORIGIN).checkSubscriptions();

        verify(outlineApiClient).createWebhookSubscription(any(), any(), any(), any(), any(), any());
    }

    @Test
    void ensureSubscription_skipsWhenRoutingCredentialsAreMissing() {
        new OutlineWebhookSubscriptionRegistrar(
                        access,
                        keys,
                        webhookSubscriptions,
                        outlineApiClient,
                        credential(""),
                        new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create(API_ORIGIN))),
                        installation,
                        connectionQueries,
                        hooks,
                        recorder,
                        ClusterLocks.free())
                .ensureSubscription(WORKSPACE_ID);

        verifyNoInteractions(access);
    }

    @Test
    void ensureSubscription_leavesAHealthyStoredSubscriptionAlone() {
        stubActiveConnection(held("sub-1", ROUTE));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok")).thenReturn(List.of(upstream("sub-1", true)));

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verify(outlineApiClient, never()).createWebhookSubscription(any(), any(), any(), any(), any(), any());
        verify(recorder).report(CONNECTION_ID, WORKSPACE_ID, ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS, true);
    }

    @Test
    void ensureSubscription_reRegistersWhenUpstreamDisabledTheStoredSubscription() {
        // Outline auto-disables a subscription after 25 consecutive delivery failures — self-heal it.
        stubActiveConnection(held("sub-1", ROUTE));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok"))
                .thenReturn(List.of(upstream("sub-1", false)));
        stubCreateReturning("sub-2");

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        // Storing the new subscription captures the removal of the disabled one.
        verify(webhookSubscriptions).complete(eq(GRANT), any(), created("sub-2"));
        verify(outlineApiClient, never()).deleteWebhookSubscription(any(), any(), any());
        // Self-heal mints a new subscription id, i.e. a new subject filter — the scope consumer must be
        // reconciled just like a fresh register, or the workspace stays deaf until a restart.
    }

    static Stream<Arguments> failedRegistrations() {
        return Stream.of(
                arguments("timeout", new OutlineApiException("unreachable", new TimeoutException()), false),
                arguments("timeout answer", failure(408), false),
                arguments("conflict", failure(409), false),
                arguments("server error", failure(502), false),
                arguments("invalid request", failure(400), true),
                arguments("unknown key", failure(401), true),
                arguments("refusal", failure(403), true),
                arguments("rate limit", new ThrottleException(Instant.parse("2026-12-22T12:00:00Z")), true));
    }

    private static OutlineApiException failure(int status) {
        var answer = WebClientResponseException.create(status, "", HttpHeaders.EMPTY, new byte[0], null);
        return new OutlineApiException("Outline failed", answer);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("failedRegistrations")
    void shouldKeepTheStoredSubscriptionAndCloseTheRegistrationOnlyWhenOutlineCreatedNothing(
            String name, RuntimeException failure, boolean createdNothing) {
        stubActiveConnection(held("sub-1", null));
        UUID registration = UUID.randomUUID();
        when(webhookSubscriptions.begin(any(), any(), any(), anyString())).thenReturn(registration);
        when(outlineApiClient.createWebhookSubscription(any(), any(), any(), any(), any(), any()))
                .thenThrow(failure);

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verify(outlineApiClient, never()).deleteWebhookSubscription(any(), any(), any());
        verify(webhookSubscriptions, never()).complete(any(), any(), any());
        verify(webhookSubscriptions, times(createdNothing ? 1 : 0)).abandon(GRANT, registration);
    }

    @Test
    void shouldAskOutlineForNoSubscriptionWhenTheConnectionChangedBeforeTheRegistration() {
        stubActiveConnection(held("sub-1", null));
        when(webhookSubscriptions.begin(any(), any(), any(), anyString()))
                .thenThrow(new ObjectOptimisticLockingFailureException("Connection", CONNECTION_ID));

        assertThatCode(() -> registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID))
                .doesNotThrowAnyException();

        verify(outlineApiClient, never()).createWebhookSubscription(any(), any(), any(), any(), any(), any());
        verify(webhookSubscriptions, never()).complete(any(), any(), any());
    }

    @Test
    void ensureSubscription_replacesASubscriptionWithoutARoute() {
        // Registered before routes existed: it posts to the shared path, where no delivery verifies.
        stubActiveConnection(held("sub-1", null));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok"))
                .thenReturn(List.of(upstream("sub-1", true, "https://heph.example.com/webhooks/outline")));
        stubCreateReturning("sub-2");

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verify(outlineApiClient, never()).deleteWebhookSubscription(any(), any(), any());
        verify(outlineApiClient).createWebhookSubscription(any(), any(), any(), any(), any(), any());
    }

    @Test
    void ensureSubscription_replacesASubscriptionOnARetiredRoutingKey() {
        String retired = credential("outline-route-test-retired-routing-secret-0123")
                .issue()
                .route();
        stubActiveConnection(held("sub-1", retired));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok"))
                .thenReturn(List.of(upstream("sub-1", true, "https://heph.example.com/webhooks/outline/" + retired)));
        stubCreateReturning("sub-2");

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verify(outlineApiClient, never()).deleteWebhookSubscription(any(), any(), any());
        verify(outlineApiClient).createWebhookSubscription(any(), any(), any(), any(), any(), any());
    }

    @Test
    void ensureSubscription_replacesASubscriptionPostingToAnotherUrl() {
        stubActiveConnection(held("sub-1", ROUTE));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok"))
                .thenReturn(List.of(upstream("sub-1", true, "https://heph.example.com/hooks/outline/" + ROUTE)));
        stubCreateReturning("sub-2");

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verify(outlineApiClient, never()).deleteWebhookSubscription(any(), any(), any());
        verify(outlineApiClient).createWebhookSubscription(any(), any(), any(), any(), any(), any());
    }

    static Stream<Arguments> storedRoutes() {
        return Stream.of(
                arguments("current route", ROUTE),
                arguments(
                        "route of another key",
                        credential("outline-route-test-original-routing-secret-012")
                                .issue()
                                .route()),
                arguments("no route", null));
    }

    /** A restored copy of the database holds the subscription and the token of the original installation. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("storedRoutes")
    void shouldLeaveASubscriptionAtAnotherPublicAddressUntilItIsDeletedInOutline(String name, @Nullable String route) {
        stubActiveConnection(held("sub-1", route));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok"))
                .thenReturn(List.of(upstream(
                        "sub-1",
                        false,
                        "https://original.example.com/webhooks/outline/" + (route == null ? "" : route))))
                .thenReturn(List.of());
        var registrar = registrar(API_ORIGIN);

        registrar.ensureSubscription(WORKSPACE_ID);

        verify(outlineApiClient, never()).createWebhookSubscription(any(), any(), any(), any(), any(), any());
        verify(outlineApiClient, never()).deleteWebhookSubscription(any(), any(), any());
        verify(webhookSubscriptions).find(GRANT);
        verifyNoMoreInteractions(webhookSubscriptions);
        verify(recorder).report(CONNECTION_ID, WORKSPACE_ID, ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS, false);
        verifyNoMoreInteractions(recorder);

        // The way out without a move: an admin deletes the subscription in Outline.
        stubCreateReturning("sub-2");
        registrar.ensureSubscription(WORKSPACE_ID);

        verify(webhookSubscriptions).complete(eq(GRANT), any(), created("sub-2"));
        verify(recorder).report(CONNECTION_ID, WORKSPACE_ID, ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS, true);
    }

    @Test
    void shouldReplaceTheSubscriptionAtTheOldAddressOnlyAfterTheMoveIsConfirmedAndAllowed() {
        installation.belongTo(OLD_ORIGIN);
        stubActiveConnection(held("sub-1", ROUTE));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok"))
                .thenReturn(List.of(upstream("sub-1", true, OLD_ORIGIN + "/webhooks/outline/" + ROUTE)));
        var registrar = registrar(API_ORIGIN);

        registrar.ensureSubscription(WORKSPACE_ID);
        installation.confirmMove();
        installation.hold();
        registrar.ensureSubscription(WORKSPACE_ID);

        verify(webhookSubscriptions, never()).begin(any(), any(), any(), any());

        installation.confirmMove();
        stubCreateReturning("sub-2");
        registrar.ensureSubscription(WORKSPACE_ID);

        verify(webhookSubscriptions).complete(eq(GRANT), any(), created("sub-2"));
    }

    /** A heal skips a subscription on a current route, but an undecided instance learns its address from one. */
    @ParameterizedTest
    @ValueSource(strings = {"https://heph.example.com", OLD_ORIGIN})
    void shouldReadASubscriptionOnACurrentRouteWhileTheInstallationIsUndecided(String address) {
        installation.becomeUndecided();
        when(connectionQueries.findWorkspaceIdsByKindAndState(IntegrationKind.OUTLINE, ConnectionState.ACTIVE))
                .thenReturn(List.of(WORKSPACE_ID));
        when(connectionQueries.findActive(WORKSPACE_ID, IntegrationKind.OUTLINE))
                .thenReturn(Optional.of(snapshot(CONNECTION_ID)));
        when(hooks.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(held("sub-1", ROUTE));
        stubActiveConnection(held("sub-1", ROUTE));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok"))
                .thenReturn(List.of(upstream("sub-1", true, address + "/webhooks/outline/" + ROUTE)));

        var registrar = registrar(API_ORIGIN);
        registrar.healRoutes();
        registrar.healRoutes();

        assertThat(installation.storedAddress()).isEqualTo(address);
        verify(outlineApiClient).listWebhookSubscriptions(SERVER_URL, "tok");
        verify(webhookSubscriptions, never()).begin(any(), any(), any(), any());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("storedRoutes")
    void shouldChangeNothingWhenTheStoredSubscriptionCannotBeRead(String name, @Nullable String route) {
        stubActiveConnection(held("sub-1", route));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok")).thenThrow(new OutlineApiException("boom"));

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verify(outlineApiClient, never()).createWebhookSubscription(any(), any(), any(), any(), any(), any());
        verify(webhookSubscriptions).find(GRANT);
        verifyNoMoreInteractions(webhookSubscriptions);
        verifyNoInteractions(recorder);
    }

    @Test
    void shouldKeepADisabledSubscriptionWithoutAFailureUntilTheAddressIsConfirmed() {
        stubActiveConnection(held("sub-1", ROUTE));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok"))
                .thenReturn(List.of(upstream("sub-1", false, API_ORIGIN + "webhooks/outline/" + ROUTE)));
        when(webhookSubscriptions.begin(any(), any(), any(), anyString()))
                .thenThrow(new PublicAddressNotConfirmedException());

        assertThatCode(() -> registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID))
                .doesNotThrowAnyException();

        verify(webhookSubscriptions, never()).complete(any(), any(), any());
        verify(outlineApiClient, never()).createWebhookSubscription(any(), any(), any(), any(), any(), any());
    }

    @Test
    void ensureSubscription_reRegistersWhenTheStoredSubscriptionVanishedUpstream() {
        stubActiveConnection(held("sub-1", ROUTE));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok")).thenReturn(List.of());
        stubCreateReturning("sub-2");

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verify(outlineApiClient).createWebhookSubscription(any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldLeaveTheNewSubscriptionAloneWhenTheConnectionChangedDuringTheCheck() {
        stubActiveConnection(held("sub-1", ROUTE));
        when(outlineApiClient.listWebhookSubscriptions(SERVER_URL, "tok")).thenAnswer(call -> {
            when(access.current(GRANT)).thenReturn(Optional.empty());
            return List.of();
        });

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verify(webhookSubscriptions).find(GRANT);
        verifyNoMoreInteractions(webhookSubscriptions);
        verify(outlineApiClient, never()).createWebhookSubscription(any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldAskOutlineNothingWhenTheConnectionChangedBeforeTheCheck() {
        stubActiveConnection(held("sub-1", ROUTE));
        when(access.current(GRANT)).thenReturn(Optional.empty());

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verify(webhookSubscriptions).find(GRANT);
        verifyNoMoreInteractions(webhookSubscriptions);
        verifyNoInteractions(outlineApiClient);
    }

    @Test
    void shouldRegisterNothingWithOutlineWhenTheConnectionChangedAfterTheRegistrationWasRecorded() {
        stubActiveConnection(WebhookSet.NONE);
        UUID registration = UUID.randomUUID();
        when(webhookSubscriptions.begin(eq(GRANT), any(), any(), anyString())).thenAnswer(call -> {
            when(access.current(GRANT)).thenReturn(Optional.empty());
            return registration;
        });

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verifyNoInteractions(outlineApiClient);
        // Nothing was sent, so the record is closed, and no other resource of the connection changes.
        verify(webhookSubscriptions).abandon(GRANT, registration);
        verify(webhookSubscriptions, never()).complete(any(), any(), any());
    }

    @Test
    void shouldSendNoKeyWhenTheWorkspaceHasNoSingleUsableConnection() {
        when(access.findActive(WORKSPACE_ID)).thenReturn(Optional.empty());

        registrar(API_ORIGIN).ensureSubscription(WORKSPACE_ID);

        verifyNoInteractions(outlineApiClient, webhookSubscriptions);
    }
}
