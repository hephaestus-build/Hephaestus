package de.tum.cit.aet.hephaestus.connections.provider.outline.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks.Holder;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.connection.LockedConnection;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Target;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.dao.CannotAcquireLockException;

/** Which connection takes a delivery that the receiver verified on a route. */
class OutlineConnectionResolverTest extends BaseUnitTest {
    private static final long WORKSPACE_ID = 42L;
    private static final long CONNECTION_ID = 71L;
    private static final String SERVER_URL = "https://wiki.example.com";
    private static final String OTHER_SERVER_URL = "https://other.example.com";
    private static final String ROUTE = "key/route";

    @Mock
    private ConnectionRepository connections;

    @Mock
    private ConnectionWebhooks webhooks;

    @Mock
    private ConnectionLocks locks;

    @Mock
    private CredentialReader credentials;

    @Mock
    private WorkspaceLocks workspaces;

    @Mock
    private ConnectionProblemRecorder recorder;

    private final WorkspaceSummaryQuery workspaceStates = WorkspaceSummaryFixtures.active(WORKSPACE_ID);

    private OutlineConnectionResolver resolver() {
        return new OutlineConnectionResolver(
                connections,
                webhooks,
                locks,
                credentials,
                workspaces,
                new OutlineOriginPolicy(Set.of(SERVER_URL, OTHER_SERVER_URL)),
                workspaceStates,
                recorder);
    }

    private void registered(String subscriptionId, Holder... holders) {
        when(webhooks.holders(Target.SUBSCRIPTION, subscriptionId)).thenReturn(List.of(holders));
    }

    private void connected(String serverUrl) {
        connected(serverUrl, "team-1");
    }

    private void connected(String serverUrl, @Nullable String team) {
        Connection connection = mock(Connection.class);
        lenient().when(connection.getId()).thenReturn(CONNECTION_ID);
        lenient().when(connection.getProviderAccountId()).thenReturn(team);
        lenient()
                .when(connection.fencingToken())
                .thenReturn(new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.OUTLINE, 2L, 4L));
        lenient().when(connection.getState()).thenReturn(ConnectionState.ACTIVE);
        lenient().when(connection.getConfig()).thenReturn(new OutlineConfig(serverUrl, null));
        when(connections.findConnected(WORKSPACE_ID, IntegrationKind.OUTLINE)).thenReturn(List.of(connection));
    }

    private void stored(WebhookSet held) {
        when(webhooks.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(held);
    }

    private static Holder holder(long connectionId, long workspaceId, @Nullable String route) {
        return new Holder(workspaceId, connectionId, new Hook(UUID.randomUUID(), null, "sub-1", null), route);
    }

    @Test
    void shouldGiveTheDeliveryToTheConnectionThatRegisteredItsSubscriptionOnThisRoute() {
        registered("sub-1", holder(CONNECTION_ID, WORKSPACE_ID, ROUTE));
        connected(SERVER_URL);
        stored(ConnectionWebhookFixtures.subscription("sub-1", ROUTE));

        var grant = resolver().forDelivery("sub-1", ROUTE).orElseThrow();

        assertThat(grant.workspaceId()).isEqualTo(WORKSPACE_ID);
        assertThat(grant.connectionId()).isEqualTo(CONNECTION_ID);
        assertThat(grant.serverUrl()).isEqualTo(SERVER_URL);
    }

    @Test
    void shouldGiveTheDeliveryToTheConnectionOfItsRouteWhenTwoHoldTheSameSubscriptionId() {
        registered("sub-1", holder(72L, 43L, "key/other-route"), holder(CONNECTION_ID, WORKSPACE_ID, ROUTE));
        connected(SERVER_URL);
        stored(ConnectionWebhookFixtures.subscription("sub-1", ROUTE));

        var grant = resolver().forDelivery("sub-1", ROUTE).orElseThrow();

        assertThat(grant.workspaceId()).isEqualTo(WORKSPACE_ID);
        assertThat(grant.connectionId()).isEqualTo(CONNECTION_ID);
        verify(webhooks, never()).find(eq(43L), anyLong());
        verify(connections, never()).findConnected(43L, IntegrationKind.OUTLINE);
    }

    @Test
    void shouldDropADeliveryThatCameInOnAnotherRoute() {
        registered("sub-1", holder(CONNECTION_ID, WORKSPACE_ID, ROUTE));

        assertThat(resolver().forDelivery("sub-1", "key/other-route")).isEmpty();
    }

    @Test
    void shouldDropADeliveryWhenTheRouteWasReplacedDuringTheRead() {
        registered("sub-1", holder(CONNECTION_ID, WORKSPACE_ID, ROUTE));
        connected(SERVER_URL);
        stored(ConnectionWebhookFixtures.subscription("sub-1", "key/other-route"));

        assertThat(resolver().forDelivery("sub-1", ROUTE)).isEmpty();
    }

    @Test
    void shouldDropADeliveryWhenTheSubscriptionHasNoStoredRoute() {
        registered("sub-1", holder(CONNECTION_ID, WORKSPACE_ID, null));

        assertThat(resolver().forDelivery("sub-1", " ")).isEmpty();
    }

    @Test
    void shouldDropADeliveryOfASubscriptionThatNoConnectionHas() {
        registered("forged");

        assertThat(resolver().forDelivery("forged", ROUTE)).isEmpty();
    }

    @Test
    void shouldDropADeliveryOfAServerThatTheOperatorNoLongerAllows() {
        registered("sub-1", holder(CONNECTION_ID, WORKSPACE_ID, ROUTE));
        connected("https://removed.example.com");

        assertThat(resolver().forDelivery("sub-1", ROUTE)).isEmpty();
    }

    @Test
    void shouldDropADeliveryWhenTheWorkspaceHasNoUsableConnection() {
        registered("sub-1", holder(CONNECTION_ID, WORKSPACE_ID, ROUTE));
        when(connections.findConnected(WORKSPACE_ID, IntegrationKind.OUTLINE)).thenReturn(List.of());

        assertThat(resolver().forDelivery("sub-1", ROUTE)).isEmpty();
    }

    @Test
    void shouldDropADeliveryWhenTheWorkspaceNowUsesAnotherConnection() {
        registered("sub-1", holder(72L, WORKSPACE_ID, ROUTE));
        connected(SERVER_URL);

        assertThat(resolver().forDelivery("sub-1", ROUTE)).isEmpty();
    }

    /** A reconnect, also at another server, forgets the subscription as it changes the grant. */
    @Test
    void shouldDropADeliveryWhenAReconnectForgotItsSubscriptionDuringTheRead() {
        registered("sub-1", holder(CONNECTION_ID, WORKSPACE_ID, ROUTE));
        connected(OTHER_SERVER_URL);
        stored(WebhookSet.NONE);

        assertThat(resolver().forDelivery("sub-1", ROUTE)).isEmpty();
    }

    /** The new subscription can post to the same route, so only its own ID tells it from the earlier one. */
    @Test
    void shouldDropADeliveryOfASubscriptionThatWasReplacedDuringTheRead() {
        registered("sub-1", holder(CONNECTION_ID, WORKSPACE_ID, ROUTE));
        connected(SERVER_URL);
        stored(ConnectionWebhookFixtures.subscription("sub-2", ROUTE));

        assertThat(resolver().forDelivery("sub-1", ROUTE)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void shouldNotReadTheDatabaseForADeliveryWithoutASubscription(String subscriptionId) {
        assertThat(resolver().forDelivery(subscriptionId, ROUTE)).isEmpty();

        verifyNoInteractions(connections, webhooks);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRecordWhetherOutlineAcceptsTheKeyAndNeverReplaceItsAnswer(boolean refused) {
        doThrow(new CannotAcquireLockException("busy"))
                .when(recorder)
                .observeCredential(IntegrationKind.OUTLINE, WORKSPACE_ID, "ol_api_key", refused);
        var grant = new Grant(
                WORKSPACE_ID,
                "team-1",
                SERVER_URL,
                new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.OUTLINE, 2L, 4L));

        assertThatCode(() -> resolver().observeKey(grant, "ol_api_key", refused))
                .doesNotThrowAnyException();

        verify(recorder).observeCredential(IntegrationKind.OUTLINE, WORKSPACE_ID, "ol_api_key", refused);
    }

    @Test
    void shouldNotReadTheDatabaseForADeliveryWithoutARoute() {
        assertThat(resolver().forDelivery("sub-1", null)).isEmpty();

        verifyNoInteractions(connections, webhooks);
    }

    @Test
    void shouldFindOnlyTheConnectionThatTheReferenceNames() {
        connected(SERVER_URL);

        assertThat(resolver()
                        .find(new WorkspaceConnectionRef(
                                IntegrationKind.OUTLINE, WORKSPACE_ID, "team-1", CONNECTION_ID)))
                .isPresent();
        assertThat(resolver()
                        .find(new WorkspaceConnectionRef(
                                IntegrationKind.OUTLINE, WORKSPACE_ID, "team-2", CONNECTION_ID)))
                .isEmpty();
        assertThat(resolver().find(new WorkspaceConnectionRef(IntegrationKind.OUTLINE, WORKSPACE_ID, "team-1", 72L)))
                .isEmpty();
        assertThat(resolver()
                        .find(new WorkspaceConnectionRef(IntegrationKind.SLACK, WORKSPACE_ID, "team-1", CONNECTION_ID)))
                .isEmpty();
    }

    @Test
    void shouldUseNoConnectionOfAPausedWorkspace() {
        connected(SERVER_URL);
        when(workspaceStates.findState(WORKSPACE_ID))
                .thenReturn(Optional.of(new WorkspaceState(WORKSPACE_ID, "acme", "SUSPENDED", false)));

        assertThat(resolver().findActive(WORKSPACE_ID)).isEmpty();
    }

    /** A grant names the team, and an old row can have none. */
    @Test
    void shouldUseNoConnectionWithoutATeam() {
        connected(SERVER_URL, null);

        assertThat(resolver().findActive(WORKSPACE_ID)).isEmpty();
    }

    /** The queued work of a key must not go on with the key that replaced it. */
    @Test
    void shouldRefuseTheGrantOfAKeyThatWasReplaced() {
        connected(SERVER_URL);
        Grant current = resolver().findActive(WORKSPACE_ID).orElseThrow().grant();
        Grant earlier = new Grant(
                WORKSPACE_ID,
                "team-1",
                SERVER_URL,
                new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.OUTLINE, 2L, 3L));

        assertThat(resolver().current(current)).isPresent();
        assertThat(resolver().current(earlier)).isEmpty();
    }

    @Test
    void shouldHoldAGrantOnlyWhileTheWorkspaceIsActiveAndTheConnectionKeepsIt() {
        connected(SERVER_URL);
        Grant grant = resolver().findActive(WORKSPACE_ID).orElseThrow().grant();

        assertThat(resolver().hold(grant)).isFalse();
        verifyNoInteractions(locks);

        when(workspaces.holdActive(WORKSPACE_ID)).thenReturn(true);
        when(locks.hold(WORKSPACE_ID, grant.connection())).thenReturn(Optional.empty());
        assertThat(resolver().hold(grant)).isFalse();

        when(locks.hold(WORKSPACE_ID, grant.connection()))
                .thenReturn(Optional.of(new LockedConnection(grant.connection(), 1L)));
        assertThat(resolver().hold(grant)).isTrue();
    }

    @Test
    void shouldRefuseAGrantWhoseConnectionCannotBeLocked() {
        connected(SERVER_URL);
        Grant grant = resolver().findActive(WORKSPACE_ID).orElseThrow().grant();
        when(connections.tryHoldGrant(WORKSPACE_ID, CONNECTION_ID, 2L, 4L))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(CONNECTION_ID));

        assertThat(resolver().tryHold(grant)).isFalse();
        assertThat(resolver().tryHold(grant)).isTrue();
    }
}
