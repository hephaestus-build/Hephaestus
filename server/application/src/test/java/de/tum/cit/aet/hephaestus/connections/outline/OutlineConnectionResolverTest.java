package de.tum.cit.aet.hephaestus.connections.outline;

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
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrants;
import de.tum.cit.aet.hephaestus.connections.api.HeldConnection;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.HookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.api.HookSet.Target;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHookFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHooks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHooks.Holder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
    private ConnectionHooks hooks;

    @Mock
    private ConnectionGrants grants;

    @Mock
    private CredentialReader credentials;

    @Mock
    private WorkspaceLocks workspaces;

    @Mock
    private IntegrationAttention attention;

    private OutlineConnectionResolver resolver() {
        return new OutlineConnectionResolver(
                connections,
                hooks,
                grants,
                credentials,
                workspaces,
                new OutlineOriginPolicy(Set.of(SERVER_URL, OTHER_SERVER_URL)),
                WorkspaceSummaryFixtures.active(WORKSPACE_ID),
                attention);
    }

    private void registered(String subscriptionId, Holder... holders) {
        when(hooks.holders(Target.SUBSCRIPTION, subscriptionId)).thenReturn(List.of(holders));
    }

    private void connected(String serverUrl) {
        connected(IntegrationState.ACTIVE, "team-1", serverUrl);
    }

    private void connected(IntegrationState state, @Nullable String team, @Nullable String serverUrl) {
        Connection connection = mock(Connection.class);
        lenient().when(connection.getId()).thenReturn(CONNECTION_ID);
        lenient().when(connection.getInstanceKey()).thenReturn(team);
        lenient()
                .when(connection.grant())
                .thenReturn(new ConnectionGrant(CONNECTION_ID, IntegrationKind.OUTLINE, 2L, 4L));
        lenient().when(connection.getState()).thenReturn(state);
        lenient().when(connection.getConfig()).thenReturn(new OutlineConfig(serverUrl));
        when(connections.findConnected(WORKSPACE_ID, IntegrationKind.OUTLINE)).thenReturn(List.of(connection));
    }

    private void stored(HookSet held) {
        when(hooks.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(held);
    }

    private static Holder holder(long connectionId, long workspaceId, @Nullable String route) {
        return new Holder(workspaceId, connectionId, new Hook(UUID.randomUUID(), null, "sub-1", null), route);
    }

    @Test
    void shouldGiveTheDeliveryToTheConnectionThatRegisteredItsSubscriptionOnThisRoute() {
        registered("sub-1", holder(CONNECTION_ID, WORKSPACE_ID, ROUTE));
        connected(SERVER_URL);
        stored(ConnectionHookFixtures.subscription("sub-1", ROUTE));

        var grant = resolver().forDelivery("sub-1", ROUTE).orElseThrow();

        assertThat(grant.workspaceId()).isEqualTo(WORKSPACE_ID);
        assertThat(grant.connectionId()).isEqualTo(CONNECTION_ID);
        assertThat(grant.serverUrl()).isEqualTo(SERVER_URL);
    }

    @Test
    void shouldGiveTheDeliveryToTheConnectionOfItsRouteWhenTwoHoldTheSameSubscriptionId() {
        registered("sub-1", holder(72L, 43L, "key/other-route"), holder(CONNECTION_ID, WORKSPACE_ID, ROUTE));
        connected(SERVER_URL);
        stored(ConnectionHookFixtures.subscription("sub-1", ROUTE));

        var grant = resolver().forDelivery("sub-1", ROUTE).orElseThrow();

        assertThat(grant.workspaceId()).isEqualTo(WORKSPACE_ID);
        assertThat(grant.connectionId()).isEqualTo(CONNECTION_ID);
        verify(hooks, never()).find(eq(43L), anyLong());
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
        stored(ConnectionHookFixtures.subscription("sub-1", "key/other-route"));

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
        stored(HookSet.NONE);

        assertThat(resolver().forDelivery("sub-1", ROUTE)).isEmpty();
    }

    /** The new subscription can post to the same route, so only its own ID tells it from the earlier one. */
    @Test
    void shouldDropADeliveryOfASubscriptionThatWasReplacedDuringTheRead() {
        registered("sub-1", holder(CONNECTION_ID, WORKSPACE_ID, ROUTE));
        connected(SERVER_URL);
        stored(ConnectionHookFixtures.subscription("sub-2", ROUTE));

        assertThat(resolver().forDelivery("sub-1", ROUTE)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void shouldNotReadTheDatabaseForADeliveryWithoutASubscription(String subscriptionId) {
        assertThat(resolver().forDelivery(subscriptionId, ROUTE)).isEmpty();

        verifyNoInteractions(connections, hooks);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRecordWhetherOutlineAcceptsTheKeyAndNeverReplaceItsAnswer(boolean refused) {
        doThrow(new CannotAcquireLockException("busy"))
                .when(attention)
                .observeCredential(IntegrationKind.OUTLINE, WORKSPACE_ID, "ol_api_key", refused);
        var grant = new Grant(
                WORKSPACE_ID,
                "team-1",
                SERVER_URL,
                new ConnectionGrant(CONNECTION_ID, IntegrationKind.OUTLINE, 2L, 4L));

        assertThatCode(() -> resolver().observeKey(grant, "ol_api_key", refused))
                .doesNotThrowAnyException();

        verify(attention).observeCredential(IntegrationKind.OUTLINE, WORKSPACE_ID, "ol_api_key", refused);
    }

    @Test
    void shouldNotReadTheDatabaseForADeliveryWithoutARoute() {
        assertThat(resolver().forDelivery("sub-1", null)).isEmpty();

        verifyNoInteractions(connections, hooks);
    }

    @Test
    void shouldFindOnlyTheConnectionThatTheReferenceNames() {
        connected(SERVER_URL);

        assertThat(resolver().find(new IntegrationRef(IntegrationKind.OUTLINE, WORKSPACE_ID, "team-1", CONNECTION_ID)))
                .isPresent();
        assertThat(resolver().find(new IntegrationRef(IntegrationKind.OUTLINE, WORKSPACE_ID, "team-2", CONNECTION_ID)))
                .isEmpty();
        assertThat(resolver().find(new IntegrationRef(IntegrationKind.OUTLINE, WORKSPACE_ID, "team-1", 72L)))
                .isEmpty();
        assertThat(resolver().find(new IntegrationRef(IntegrationKind.SLACK, WORKSPACE_ID, "team-1", CONNECTION_ID)))
                .isEmpty();
    }

    @ParameterizedTest
    @MethodSource("unusable")
    void shouldUseNoConnectionThatIsNotReady(
            IntegrationState state, @Nullable String team, @Nullable String serverUrl) {
        connected(state, team, serverUrl);

        assertThat(resolver().findActive(WORKSPACE_ID)).isEmpty();
    }

    static Stream<Arguments> unusable() {
        return Stream.of(
                Arguments.of(IntegrationState.UNINSTALLED, "team-1", SERVER_URL),
                Arguments.of(IntegrationState.ACTIVE, null, SERVER_URL),
                Arguments.of(IntegrationState.ACTIVE, " ", SERVER_URL),
                Arguments.of(IntegrationState.ACTIVE, "team-1", null),
                Arguments.of(IntegrationState.ACTIVE, "team-1", " "));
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
                new ConnectionGrant(CONNECTION_ID, IntegrationKind.OUTLINE, 2L, 3L));

        assertThat(resolver().current(current)).isPresent();
        assertThat(resolver().current(earlier)).isEmpty();
    }

    @Test
    void shouldHoldAGrantOnlyWhileTheWorkspaceIsActiveAndTheConnectionKeepsIt() {
        connected(SERVER_URL);
        Grant grant = resolver().findActive(WORKSPACE_ID).orElseThrow().grant();

        assertThat(resolver().hold(grant)).isFalse();
        verifyNoInteractions(grants);

        when(workspaces.holdActive(WORKSPACE_ID)).thenReturn(true);
        when(grants.hold(WORKSPACE_ID, grant.connection())).thenReturn(Optional.empty());
        assertThat(resolver().hold(grant)).isFalse();

        when(grants.hold(WORKSPACE_ID, grant.connection()))
                .thenReturn(Optional.of(new HeldConnection(grant.connection(), 1L)));
        assertThat(resolver().hold(grant)).isTrue();
    }

    @Test
    void shouldNotWaitForAConnectionThatAnotherTransactionHolds() {
        connected(SERVER_URL);
        Grant grant = resolver().findActive(WORKSPACE_ID).orElseThrow().grant();
        when(connections.tryHoldGrant(WORKSPACE_ID, CONNECTION_ID, 2L, 4L))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(CONNECTION_ID));

        assertThat(resolver().tryHold(grant)).isFalse();
        assertThat(resolver().tryHold(grant)).isTrue();
    }
}
