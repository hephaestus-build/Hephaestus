package de.tum.cit.aet.hephaestus.connections.provider.outline.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Target;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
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
    private StoredConnectionQuery connections;

    @Mock
    private CredentialReader credentials;

    @Mock
    private ConnectionProblemRecorder recorder;

    private final WorkspaceSummaryQuery workspaceStates = WorkspaceSummaryFixtures.active(WORKSPACE_ID);

    private OutlineConnectionResolver resolver() {
        return new OutlineConnectionResolver(
                connections,
                credentials,
                new OutlineOriginPolicy(Set.of(SERVER_URL, OTHER_SERVER_URL)),
                workspaceStates,
                recorder);
    }

    private void connected(String serverUrl) {
        connected(serverUrl, "team-1");
    }

    private void connected(String serverUrl, @Nullable String team) {
        when(connections.findActive(WORKSPACE_ID, IntegrationKind.OUTLINE))
                .thenReturn(Optional.of(connection(serverUrl, team)));
    }

    /** The connection registered the subscription on {@link #ROUTE}. */
    private void registered(String serverUrl) {
        when(connections.findActive(IntegrationKind.OUTLINE, Target.SUBSCRIPTION, "sub-1", ROUTE))
                .thenReturn(Optional.of(connection(serverUrl, "team-1")));
    }

    private static StoredConnection connection(String serverUrl, @Nullable String team) {
        return new StoredConnection(
                WORKSPACE_ID,
                new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.OUTLINE, 2L, 4L),
                true,
                new OutlineConfig(serverUrl, team),
                true,
                null);
    }

    @Test
    void shouldGiveTheDeliveryToTheConnectionThatRegisteredItsSubscriptionOnThisRoute() {
        registered(SERVER_URL);

        var grant = resolver().forDelivery("sub-1", ROUTE).orElseThrow();

        assertThat(grant.workspaceId()).isEqualTo(WORKSPACE_ID);
        assertThat(grant.connectionId()).isEqualTo(CONNECTION_ID);
        assertThat(grant.serverUrl()).isEqualTo(SERVER_URL);
    }

    @Test
    void shouldDropADeliveryOfASubscriptionThatNoConnectionHas() {
        assertThat(resolver().forDelivery("forged", ROUTE)).isEmpty();
    }

    @Test
    void shouldDropADeliveryForAPausedWorkspace() {
        registered(SERVER_URL);
        when(workspaceStates.findState(WORKSPACE_ID))
                .thenReturn(Optional.of(new WorkspaceState(WORKSPACE_ID, "acme", "SUSPENDED", false)));

        assertThat(resolver().forDelivery("sub-1", ROUTE)).isEmpty();
    }

    @Test
    void shouldDropADeliveryOfAServerThatTheOperatorNoLongerAllows() {
        registered("https://removed.example.com");

        assertThat(resolver().forDelivery("sub-1", ROUTE)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void shouldNotReadTheDatabaseForADeliveryWithoutASubscription(String subscriptionId) {
        assertThat(resolver().forDelivery(subscriptionId, ROUTE)).isEmpty();

        verifyNoInteractions(connections);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRecordWhetherOutlineAcceptsTheKeyAndNeverReplaceItsAnswer(boolean refused) {
        doThrow(new CannotAcquireLockException("busy"))
                .when(recorder)
                .observeCredential(anyLong(), any(), any(), anyBoolean());
        var askedAt = Instant.parse("2026-12-22T12:00:00Z");
        var grant = new Grant(
                WORKSPACE_ID,
                "team-1",
                SERVER_URL,
                new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.OUTLINE, 2L, 4L));

        assertThatCode(() -> resolver().observeKey(grant, askedAt, refused)).doesNotThrowAnyException();

        verify(recorder).observeCredential(WORKSPACE_ID, grant.connection(), askedAt, refused);
    }

    @Test
    void shouldNotReadTheDatabaseForADeliveryWithoutARoute() {
        assertThat(resolver().forDelivery("sub-1", null)).isEmpty();

        verifyNoInteractions(connections);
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
        Grant current = resolver().findActive(WORKSPACE_ID).orElseThrow();
        Grant earlier = new Grant(
                WORKSPACE_ID,
                "team-1",
                SERVER_URL,
                new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.OUTLINE, 2L, 3L));

        assertThat(resolver().current(current)).isPresent();
        assertThat(resolver().current(earlier)).isEmpty();
    }

    @Test
    void shouldGiveNoKeyForAGrantWhoseConnectionChanged() {
        connected(SERVER_URL);
        var resolver = resolver();
        var admitted = resolver.require(WORKSPACE_ID);
        when(credentials.findBearerToken(any())).thenReturn(Optional.of(new BearerToken("ol_key", null)));
        assertThat(resolver.isUsable(admitted)).isTrue();

        connected(OTHER_SERVER_URL);

        assertThat(resolver.keyOf(admitted)).isEmpty();
        assertThat(resolver.isUsable(admitted)).isFalse();
    }
}
