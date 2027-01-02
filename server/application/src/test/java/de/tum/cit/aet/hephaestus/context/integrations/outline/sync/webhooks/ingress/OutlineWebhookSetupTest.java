package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.WebhookRegistrar.Outcome;
import de.tum.cit.aet.hephaestus.context.connections.connection.WebhookRegistrarFixture;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookRoutingProperties;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineApiClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineKeys;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConnectionResolver;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineHeldResources;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookClient.Subscription;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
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
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** The subscription of one Outline connection, from the comparison with Outline to what the connection stores. */
class OutlineWebhookSetupTest extends BaseUnitTest {
    private static final WorkspaceConnectionRef REF =
            new WorkspaceConnectionRef(IntegrationKind.OUTLINE, 7L, "team-1", 11L);
    private static final String SERVER_URL = "https://outline.example.test";
    private static final String OLD_ORIGIN = "https://old.example.com";
    private static final String ORIGIN = "https://heph.example.com";
    private static final PublicApiUrls URLS =
            new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create(ORIGIN + "/api")));
    private static final OutlineWebhookSigningSecret SECRET = secret("outline-route-test-routing-secret-0123456789");

    /** A route that the present routing key issued. */
    private static final String ROUTE = SECRET.issue().route();

    @Mock
    private OutlineConnectionResolver access;

    @Mock
    private OutlineKeys keys;

    @Mock
    private OutlineApiClient outline;

    private final InstanceWebhooksFixture instance = new InstanceWebhooksFixture(URLS);
    private final WebhookRegistrarFixture connection = new WebhookRegistrarFixture(
            REF, new OutlineConfig(SERVER_URL, null), new OutlineHeldResources(URLS), instance);
    private OutlineWebhookSetup setup;
    private Access grant;

    @BeforeEach
    void setUp() {
        setup = new OutlineWebhookSetup(access, keys, outline, SECRET, URLS, instance);
        grant = OutlineClientFixture.access(REF.workspaceId(), "team-1", SERVER_URL, connection.token());
        lenient().when(keys.keyOf(grant)).thenReturn(Optional.of(new BearerToken("tok", null)));
        lenient().when(access.find(REF)).thenReturn(Optional.of(grant));
    }

    private static OutlineWebhookSigningSecret secret(String routingSecret) {
        return new OutlineWebhookSigningSecret(new WebhookRoutingProperties(routingSecret, null));
    }

    private void store(String subscriptionId, @Nullable String route) {
        connection.held = new WebhookSet(
                UUID.randomUUID(),
                WebhookSet.Target.SUBSCRIPTION,
                route,
                List.of(new Hook(UUID.randomUUID(), null, subscriptionId, null)));
    }

    private void outlineHas(Subscription... subscriptions) {
        when(outline.listWebhookSubscriptions(SERVER_URL, "tok")).thenReturn(List.of(subscriptions));
    }

    private void outlineCreates(String subscriptionId) {
        when(outline.createWebhookSubscription(
                        eq(SERVER_URL), eq("tok"), anyString(), anyString(), anyString(), anyList()))
                .thenReturn(subscriptionId);
    }

    private void verifyNothingCreated() {
        verify(outline, never()).createWebhookSubscription(any(), any(), any(), any(), any(), any());
    }

    private static Subscription listed(String id, boolean enabled, String url) {
        return new Subscription(id, "Hephaestus", url, enabled);
    }

    private @Nullable String storedId() {
        return connection.held.single().map(Hook::nativeId).orElse(null);
    }

    @Test
    void shouldStoreTheSubscriptionWithTheRouteThatItsSecretComesFrom() {
        outlineCreates("sub-99");

        assertThat(connection.isDue(setup)).isTrue();
        assertThat(connection.check(setup)).isEqualTo(Outcome.COMPLETE);

        var url = ArgumentCaptor.forClass(String.class);
        var signingSecret = ArgumentCaptor.forClass(String.class);
        Hook stored = connection.held.single().orElseThrow();
        // The name of the subscription at Outline carries the ID of the stored webhook.
        verify(outline)
                .createWebhookSubscription(
                        eq(SERVER_URL),
                        eq("tok"),
                        contains(stored.id().toString()),
                        url.capture(),
                        signingSecret.capture(),
                        anyList());
        String route = url.getValue().substring((ORIGIN + "/webhooks/outline/").length());
        assertThat(url.getValue()).startsWith(ORIGIN + "/webhooks/outline/");
        assertThat(SECRET.signingSecret(
                        route.substring(0, route.indexOf('/')), route.substring(route.indexOf('/') + 1)))
                .hasValueSatisfying(derived ->
                        assertThat(new String(derived, StandardCharsets.UTF_8)).isEqualTo(signingSecret.getValue()));
        assertThat(stored.nativeId()).isEqualTo("sub-99");
        assertThat(stored.ownershipHash()).isEqualTo(ProviderResource.fingerprint(url.getValue()));
        assertThat(connection.held.route()).isEqualTo(route);
        assertThat(connection.isDue(setup)).isFalse();
    }

    @Test
    void shouldRegisterOnlyWithARoutingKey() {
        assertThat(setup.isConfigured()).isTrue();
        assertThat(new OutlineWebhookSetup(access, keys, outline, secret(""), URLS, instance).isConfigured())
                .isFalse();
    }

    @Test
    void shouldLeaveAnEnabledSubscriptionOnTheCurrentRouteAlone() {
        store("sub-1", ROUTE);
        outlineHas(listed("sub-1", true, ORIGIN + "/webhooks/outline/" + ROUTE));

        assertThat(connection.readBack(setup)).isEqualTo(Outcome.COMPLETE);

        verifyNothingCreated();
        assertThat(storedId()).isEqualTo("sub-1");
    }

    static Stream<Arguments> unusable() {
        String retired =
                secret("outline-route-test-retired-routing-secret-0123").issue().route();
        String url = ORIGIN + "/webhooks/outline/";
        return Stream.of(
                arguments("disabled after failed deliveries", ROUTE, List.of(listed("sub-1", false, url + ROUTE))),
                arguments("deleted in Outline", ROUTE, List.of()),
                arguments("without a route", null, List.of(listed("sub-1", true, ORIGIN + "/webhooks/outline"))),
                arguments("on an earlier routing key", retired, List.of(listed("sub-1", true, url + retired))),
                arguments(
                        "at another URL of this server",
                        ROUTE,
                        List.of(listed("sub-1", true, ORIGIN + "/hooks/outline/" + ROUTE))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unusable")
    void shouldReplaceASubscriptionThatDeliversNothing(String name, @Nullable String route, List<Subscription> listed) {
        store("sub-1", route);
        when(outline.listWebhookSubscriptions(SERVER_URL, "tok")).thenReturn(listed);
        outlineCreates("sub-2");

        assertThat(connection.readBack(setup)).isEqualTo(Outcome.COMPLETE);

        assertThat(storedId()).isEqualTo("sub-2");
        // Connection removes the earlier one later, with proof that it is its own.
        assertThat(connection.released).extracting(ProviderResource::resourceId).containsExactly("sub-1");
        verify(outline, never()).deleteWebhookSubscription(any(), any(), any());
    }

    static Stream<Arguments> failedCreations() {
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
    @MethodSource("failedCreations")
    void shouldKeepTheStoredSubscriptionAndCloseTheRecordOnlyWhenOutlineCreatedNothing(
            String name, RuntimeException failure, boolean createdNothing) {
        store("sub-1", null);
        outlineHas();
        when(outline.createWebhookSubscription(any(), any(), any(), any(), any(), any()))
                .thenThrow(failure);

        assertThat(connection.check(setup)).isEqualTo(Outcome.NO_ANSWER);

        assertThat(storedId()).isEqualTo("sub-1");
        assertThat(connection.released).isEmpty();
        assertThat(connection.hasOpenRegistration()).isEqualTo(!createdNothing);
        assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
    }

    /** The receiver accepts the previous routing key until the new subscription exists. */
    @Test
    void shouldShowNoProblemAndNoGapWhileTheSubscriptionOfThePreviousKeyDelivers() {
        String previous = "outline-route-test-previous-routing-secret-012";
        String route = secret(previous).issue().route();
        var rotated = new OutlineWebhookSigningSecret(
                new WebhookRoutingProperties("outline-route-test-routing-secret-0123456789", previous));
        setup = new OutlineWebhookSetup(access, keys, outline, rotated, URLS, instance);
        store("sub-1", route);
        outlineHas(listed("sub-1", true, ORIGIN + "/webhooks/outline/" + route));
        when(outline.createWebhookSubscription(any(), any(), any(), any(), any(), any()))
                .thenThrow(failure(403))
                .thenReturn("sub-2");

        assertThat(connection.check(setup)).isEqualTo(Outcome.NO_ANSWER);

        assertThat(connection.problems).isEmpty();
        assertThat(connection.isDue(setup)).isFalse();
        connection.pass(Duration.ofMinutes(5));
        assertThat(connection.isDue(setup)).isTrue();

        assertThat(connection.check(setup)).isEqualTo(Outcome.COMPLETE);

        assertThat(storedId()).isEqualTo("sub-2");
        assertThat(connection.restored).isZero();
    }

    static Stream<Arguments> storedRoutes() {
        return Stream.of(
                arguments("current route", ROUTE),
                arguments(
                        "route of another key",
                        secret("outline-route-test-original-routing-secret-012")
                                .issue()
                                .route()),
                arguments("no route", null));
    }

    /** A restored copy of the database holds the subscription and the token of the original installation. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("storedRoutes")
    void shouldLeaveASubscriptionAtAnotherPublicAddressUntilItIsDeletedInOutline(String name, @Nullable String route) {
        store("sub-1", route);
        outlineHas(listed(
                "sub-1", false, "https://original.example.com/webhooks/outline/" + (route == null ? "" : route)));

        assertThat(connection.check(setup)).isEqualTo(Outcome.LEFT_ALONE);

        verifyNothingCreated();
        assertThat(storedId()).isEqualTo("sub-1");
        assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);

        // The way out without a move: an admin deletes the subscription in Outline.
        outlineHas();
        outlineCreates("sub-2");
        assertThat(connection.readBack(setup)).isEqualTo(Outcome.COMPLETE);

        assertThat(storedId()).isEqualTo("sub-2");
        assertThat(connection.problems).isEmpty();
    }

    @Test
    void shouldReplaceTheSubscriptionAtTheOldAddressOnlyAfterTheMoveIsConfirmedAndAllowed() {
        instance.belongTo(OLD_ORIGIN);
        store("sub-1", ROUTE);
        outlineHas(listed("sub-1", true, OLD_ORIGIN + "/webhooks/outline/" + ROUTE));

        assertThat(connection.readBack(setup)).isEqualTo(Outcome.LEFT_ALONE);
        instance.confirmMove();
        instance.hold();
        assertThat(connection.readBack(setup)).isEqualTo(Outcome.LEFT_ALONE);
        assertThat(connection.hasOpenRegistration()).isFalse();

        instance.confirmMove();
        outlineCreates("sub-2");
        assertThat(connection.readBack(setup)).isEqualTo(Outcome.COMPLETE);

        assertThat(storedId()).isEqualTo("sub-2");
    }

    @ParameterizedTest
    @ValueSource(strings = {ORIGIN, OLD_ORIGIN})
    void shouldStoreTheAddressThatOutlineReportsWhileNoneIsStored(String address) {
        instance.becomeUndecided();
        store("sub-1", ROUTE);
        outlineHas(listed("sub-1", true, address + "/webhooks/outline/" + ROUTE));

        connection.readBack(setup);

        assertThat(instance.storedAddress()).isEqualTo(address);
        verifyNothingCreated();
    }

    @Test
    void shouldKeepADisabledSubscriptionWithoutAProblemUntilTheAddressIsConfirmed() {
        store("sub-1", ROUTE);
        outlineHas(listed("sub-1", false, ORIGIN + "/webhooks/outline/" + ROUTE));
        instance.hold();

        assertThat(connection.readBack(setup)).isEqualTo(Outcome.PUBLIC_ADDRESS_NOT_CONFIRMED);

        verifyNothingCreated();
        assertThat(storedId()).isEqualTo("sub-1");
        assertThat(connection.problems).isEmpty();
    }

    @Test
    void shouldChangeNothingWhenOutlineDoesNotListItsSubscriptions() {
        store("sub-1", ROUTE);
        when(outline.listWebhookSubscriptions(SERVER_URL, "tok")).thenThrow(new OutlineApiException("boom"));

        assertThat(connection.readBack(setup)).isEqualTo(Outcome.NO_ANSWER);

        verifyNothingCreated();
        assertThat(storedId()).isEqualTo("sub-1");
        assertThat(connection.problems).isEmpty();
    }

    /** After an upgrade, the receiver no longer accepts the subscription, and Outline refuses the stored key. */
    @Test
    void shouldReplaceAnUnusableSubscriptionAsSoonAsANewKeyIsStored() {
        store("sub-1", null);
        when(outline.listWebhookSubscriptions(SERVER_URL, "tok")).thenThrow(failure(401));

        assertThat(connection.readBack(setup)).isEqualTo(Outcome.NO_ANSWER);

        assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
        assertThat(connection.isDue(setup)).isFalse();

        connection.credentialsGeneration++;
        grant = OutlineClientFixture.access(REF.workspaceId(), "team-1", SERVER_URL, connection.token());
        when(keys.keyOf(grant)).thenReturn(Optional.of(new BearerToken("new", null)));
        when(access.find(REF)).thenReturn(Optional.of(grant));
        when(outline.listWebhookSubscriptions(SERVER_URL, "new")).thenReturn(List.of());
        when(outline.createWebhookSubscription(
                        eq(SERVER_URL), eq("new"), anyString(), anyString(), anyString(), anyList()))
                .thenReturn("sub-2");
        assertThat(connection.isDueAgain(setup)).isTrue();
        assertThat(connection.check(setup)).isEqualTo(Outcome.COMPLETE);

        assertThat(storedId()).isEqualTo("sub-2");
        assertThat(connection.problems).isEmpty();
        assertThat(connection.restored).isEqualTo(1);
    }

    @Test
    void shouldAskOutlineNothingWithTheKeyOfAnEarlierConnection() {
        connection.credentialsGeneration++;

        assertThat(connection.check(setup)).isEqualTo(Outcome.NOT_USABLE);

        verifyNoInteractions(outline);
    }

    @Test
    void shouldCreateNothingWhenTheConnectionChangedAfterTheCreationWasRecorded() {
        doThrow(new ConnectionEndedException(REF.workspaceId()))
                .when(keys)
                .requireCurrent(grant, ConnectionPurpose.WORK);

        assertThat(connection.check(setup)).isEqualTo(Outcome.NO_ANSWER);

        verifyNoInteractions(outline);
        assertThat(connection.hasOpenRegistration())
                .as("nothing was sent, so there is nothing to look for")
                .isFalse();
    }

    @Test
    void shouldAskOutlineNothingWhenTheConnectionChangedBeforeItsKeyWasRead() {
        when(keys.keyOf(grant)).thenThrow(new ConnectionEndedException(REF.workspaceId()));

        assertThat(connection.check(setup)).isEqualTo(Outcome.NOT_USABLE);

        verifyNoInteractions(outline);
        assertThat(connection.problems).isEmpty();
    }

    @Test
    void shouldLeaveNoRegistrationOpenWhenTheKeyChangedAfterTheCreationWasRecorded() {
        when(keys.keyOf(grant))
                .thenReturn(Optional.of(new BearerToken("tok", null)))
                .thenThrow(new ConnectionEndedException(REF.workspaceId()));

        assertThat(connection.check(setup)).isEqualTo(Outcome.NO_ANSWER);

        verifyNoInteractions(outline);
        assertThat(connection.hasOpenRegistration())
                .as("nothing was sent, so there is nothing to look for")
                .isFalse();
    }
}
