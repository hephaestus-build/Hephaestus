package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Target;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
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

    private final ConnectedWorkspaces credentials = new ConnectedWorkspaces();

    @Mock
    private ConnectionProblemRecorder recorder;

    private OutlineConnectionResolver resolver() {
        return new OutlineConnectionResolver(
                connections, credentials, new OutlineOriginPolicy(Set.of(SERVER_URL, OTHER_SERVER_URL)), recorder);
    }

    private void connected(String serverUrl) {
        connected(serverUrl, "team-1");
    }

    private void connected(String serverUrl, @Nullable String team) {
        connected(connection(serverUrl, team));
    }

    private void connected(StoredConnection connection) {
        when(connections.findActive(
                        new WorkspaceConnectionRef(IntegrationKind.OUTLINE, WORKSPACE_ID, null, connection.id())))
                .thenReturn(Optional.of(connection));
        credentials.connect(connection, "ol_key");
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
                null,
                false,
                31L);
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
        credentials.suspend(WORKSPACE_ID);

        assertThat(resolver().forDelivery("sub-1", ROUTE)).isEmpty();
    }

    @Test
    void shouldDropADeliveryOfAServerThatTheOperatorNoLongerAllows() {
        registered("https://removed.example.com");

        assertThat(resolver().forDelivery("sub-1", ROUTE)).isEmpty();
    }

    @Test
    void shouldGiveADeletionToAPausedWorkspaceAndToAServerThatTheOperatorNoLongerAllows() {
        registered("https://removed.example.com");
        credentials.suspend(WORKSPACE_ID);

        assertThat(resolver().forDeletion("sub-1", ROUTE))
                .contains(new Connection(WORKSPACE_ID, CONNECTION_ID, "outline", "team-1"));
        assertThat(resolver().forDeletion("forged", ROUTE)).isEmpty();
        assertThat(resolver().forDeletion("sub-1", "other/route")).isEmpty();
        assertThat(resolver().forDeletion("sub-1", null)).isEmpty();
        assertThat(resolver().forDeletion(" ", ROUTE)).isEmpty();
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
        var grant = OutlineClientFixture.access(
                WORKSPACE_ID,
                "team-1",
                SERVER_URL,
                new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.OUTLINE, 2L, 4L));

        assertThatCode(() -> resolver().observeKey(grant, askedAt, refused)).doesNotThrowAnyException();

        verify(recorder).observeCredential(WORKSPACE_ID, ConnectionFencingToken.from(grant.grant()), askedAt, refused);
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
        credentials.suspend(WORKSPACE_ID);

        assertThat(resolver().findActive(WORKSPACE_ID, CONNECTION_ID)).isEmpty();
    }

    /** A grant names the team, and an old row can have none. */
    @Test
    void shouldUseNoConnectionWithoutATeam() {
        connected(SERVER_URL, null);

        assertThat(resolver().findActive(WORKSPACE_ID, CONNECTION_ID)).isEmpty();
    }

    @Test
    void shouldServeOnlyARemovalWhileAnAdminPausesTheConnection() {
        connected(SERVER_URL);
        Access grant = resolver().findActive(WORKSPACE_ID, CONNECTION_ID).orElseThrow();
        credentials.pause(WORKSPACE_ID);

        assertThatThrownBy(() -> resolver().requireCurrent(grant, ConnectionPurpose.WORK))
                .isInstanceOf(ConnectionEndedException.class);
        assertThatCode(() -> resolver().requireCurrent(grant, ConnectionPurpose.PERSON_ERASURE))
                .doesNotThrowAnyException();
    }

    /** The queued work of a key must not go on with the key that replaced it. */
    @Test
    void shouldRefuseTheGrantOfAKeyThatWasReplaced() {
        connected(SERVER_URL);
        Access current = resolver().findActive(WORKSPACE_ID, CONNECTION_ID).orElseThrow();
        Access earlier = OutlineClientFixture.access(
                WORKSPACE_ID,
                "team-1",
                SERVER_URL,
                new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.OUTLINE, 2L, 3L));

        assertThat(resolver().isCurrent(current)).isTrue();
        assertThatCode(() -> resolver().requireCurrent(current, ConnectionPurpose.WORK))
                .doesNotThrowAnyException();
        assertThat(resolver().isCurrent(earlier)).isFalse();
        assertThatThrownBy(() -> resolver().requireCurrent(earlier, ConnectionPurpose.WORK))
                .isInstanceOf(ConnectionEndedException.class);
        assertThatThrownBy(() -> resolver().keyOf(earlier)).isInstanceOf(ConnectionEndedException.class);
        assertThat(resolver().isUsable(earlier)).isFalse();
        assertThat(credentials.tokenReads()).isZero();
    }

    @Test
    void shouldGiveTheKeyOfTheGrantUntilTheWorkspaceStops() {
        connected(SERVER_URL);
        var resolver = resolver();
        var admitted = resolver.require(WORKSPACE_ID, CONNECTION_ID);
        assertThat(admitted.toString()).doesNotContain("ol_key");
        assertThat(credentials.tokenReads()).isZero();
        var otherServer =
                new Access(admitted.grant(), admitted.teamId(), admitted.serverUrl(), admitted.serverId() + 1);
        assertThatThrownBy(() -> resolver.keyOf(otherServer)).isInstanceOf(ConnectionEndedException.class);
        assertThat(credentials.tokenReads()).isZero();
        var otherAddress =
                new Access(admitted.grant(), admitted.teamId(), "https://other.example.com", admitted.serverId());
        var otherTool = OutlineClientFixture.access(
                WORKSPACE_ID,
                admitted.teamId(),
                SERVER_URL,
                new ConnectionFencingToken(
                        CONNECTION_ID,
                        IntegrationKind.GITHUB,
                        admitted.grant().lifecycleGeneration(),
                        admitted.grant().credentialGeneration()));
        assertThatThrownBy(() -> resolver.keyOf(otherTool)).isInstanceOf(ConnectionEndedException.class);
        assertThat(credentials.tokenReads()).isZero();
        assertThatThrownBy(() -> resolver.keyOf(otherAddress)).isInstanceOf(ConnectionEndedException.class);
        assertThat(resolver.keyOf(admitted)).contains(new BearerToken("ol_key", null));
        assertThat(resolver.isUsable(admitted)).isTrue();

        credentials.suspend(WORKSPACE_ID);

        assertThatThrownBy(() -> resolver.keyOf(admitted)).isInstanceOf(ConnectionEndedException.class);
        assertThat(resolver.isCurrent(admitted)).isFalse();
        assertThat(resolver.isUsable(admitted)).isFalse();
    }

    @Test
    void shouldFindNoUsableKeyWhenNoneIsStored() {
        connected(SERVER_URL);
        var grant = resolver().require(WORKSPACE_ID, CONNECTION_ID);
        credentials.connect(connection(SERVER_URL, "team-1"), null);

        assertThat(resolver().keyOf(grant)).isEmpty();
        assertThat(resolver().isUsable(grant)).isFalse();
    }
}
