package de.tum.cit.aet.hephaestus.connections.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHookFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHooks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.inbox.EventIntake;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTraceContext;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventSubscriptions;
import de.tum.cit.aet.hephaestus.connections.metrics.ConnectionMetrics;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineDeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedWebhookHandoff;
import de.tum.cit.aet.hephaestus.connections.scm.github.GitHubDeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.scm.github.connect.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.scm.github.connect.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabDeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.slack.SlackDeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.slack.connect.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/** Admission decisions with the storage boundary captured; PostgreSQL tests prove locking and deduplication. */
class ProviderEventReceiverTest extends BaseUnitTest {
    private static final long WORKSPACE = 7;
    private static final long CONNECTION = 11;
    private static final UUID REGISTRATION = UUID.randomUUID();
    private static final UUID HOOK = UUID.randomUUID();
    private static final byte[] BODY = "{\"private\":\"work\"}".getBytes(StandardCharsets.UTF_8);
    private final ProviderEventStore store = mock(ProviderEventStore.class);
    private final ProviderEventSubscriptions subscriptions = mock(ProviderEventSubscriptions.class);
    private final ConnectionRepository connections = mock(ConnectionRepository.class);
    private final ConnectionHooks hooks = mock(ConnectionHooks.class);
    private final EntityManager entities = mock(EntityManager.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final List<ProviderEventReceiver> receivers = new ArrayList<>();

    @AfterEach
    void closeReceivers() {
        receivers.forEach(ProviderEventReceiver::close);
        meters.close();
    }

    @ParameterizedTest
    @EnumSource(value = IntegrationKind.class, mode = EnumSource.Mode.EXCLUDE, names = "FIGMA")
    void shouldStoreOnlyTheVerifiedSourceNamespaceForAnActiveConnection(IntegrationKind kind) {
        Connection connection = candidate(kind, config(kind), IntegrationState.ACTIVE);
        source(kind, connection);
        var headers = new LinkedHashMap<>(headers(kind));
        headers.put(ProviderEvent.SOURCE_SERVER_URL, "https://forged.example.test");
        when(store.store(anyList())).thenReturn(1);

        assertThat(receiver().receive(kind, subject(kind), "delivery", headers, BODY))
                .isOne();

        EventIntake.Arrival arrival = onlyArrival();
        assertThat(arrival.workspaceId()).isEqualTo(WORKSPACE);
        assertThat(arrival.provider()).isEqualTo(kind);
        assertThat(arrival.subject()).isEqualTo(subject(kind));
        assertThat(arrival.deliveryKey()).isEqualTo("delivery");
        assertThat(arrival.payload()).isEqualTo(BODY);
        assertThat(arrival.headers()).containsEntry(ProviderEvent.SOURCE_SERVER_URL, namespace(kind));
        assertThat(headers).containsEntry(ProviderEvent.SOURCE_SERVER_URL, "https://forged.example.test");
    }

    @ParameterizedTest
    @MethodSource("inactiveConnections")
    void shouldRecordTheReasonAndStoreNoPayloadForEveryInactiveState(IntegrationKind kind, IntegrationState state) {
        Connection connection = candidate(kind, config(kind), state);
        source(kind, connection);

        assertThat(receiver().receive(kind, subject(kind), "delivery", headers(kind), BODY))
                .isZero();

        rejected(kind, "connection-not-active");
        noPayload();
    }

    private static Stream<Arguments> inactiveConnections() {
        return Stream.of(IntegrationKind.values())
                .filter(kind -> kind != IntegrationKind.FIGMA)
                .flatMap(kind -> Stream.of(IntegrationState.values())
                        .filter(state -> state != IntegrationState.ACTIVE)
                        .map(state -> Arguments.of(kind, state)));
    }

    @ParameterizedTest
    @EnumSource(value = IntegrationKind.class, mode = EnumSource.Mode.EXCLUDE, names = "FIGMA")
    void shouldRefuseAConnectionRetaggedToAnotherProvider(IntegrationKind kind) {
        Connection connection = candidate(kind, config(kind), IntegrationState.ACTIVE);
        source(kind, connection);
        doAnswer(ignored -> {
                    ReflectionTestUtils.setField(
                            connection,
                            "kind",
                            kind == IntegrationKind.SLACK ? IntegrationKind.OUTLINE : IntegrationKind.SLACK);
                    return null;
                })
                .when(entities)
                .refresh(connection);

        assertThat(receiver().receive(kind, subject(kind), "delivery", headers(kind), BODY))
                .isZero();

        rejected(kind, "connection-not-active");
        noPayload();
    }

    @ParameterizedTest
    @EnumSource(value = IntegrationKind.class, mode = EnumSource.Mode.EXCLUDE, names = "FIGMA")
    void shouldRetrySelectionWithoutStoringTheOldRouteWhenConfigurationChangesUnderTheLock(IntegrationKind kind) {
        Connection connection = candidate(kind, config(kind), IntegrationState.ACTIVE);
        source(kind, connection);
        doAnswer(ignored -> {
                    ReflectionTestUtils.setField(connection, "config", changedConfig(kind));
                    return null;
                })
                .when(entities)
                .refresh(connection);

        assertThatThrownBy(() -> receiver().receive(kind, subject(kind), "delivery", headers(kind), BODY))
                .isInstanceOf(TransientDataAccessResourceException.class)
                .hasMessage("Connection changed during webhook admission");

        verify(store, never()).store(anyList());
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"SLACK", "GITLAB", "OUTLINE"})
    void shouldRecordAMissingConnectionWithoutRefreshingAnEntityDeletedBeforeTheLock(IntegrationKind kind) {
        Connection connection = candidate(kind, config(kind), IntegrationState.ACTIVE);
        when(connections.findAndLockLifecycleConnection(CONNECTION, WORKSPACE)).thenReturn(Optional.empty());

        assertThat(receiver().receive(kind, subject(kind), "delivery", headers(kind), BODY))
                .isZero();

        rejected(kind, "connection-missing");
        verify(entities, never()).refresh(connection);
        noPayload();
    }

    @Test
    void shouldDropAStaleSubscriptionWhoseConnectionNoLongerExists() {
        when(subscriptions.subscribers(eq(subject(IntegrationKind.SLACK)), anyMap()))
                .thenReturn(List.of(new ProviderEventSubscriptions.Subscription(WORKSPACE, CONNECTION)));
        assertThat(receiver()
                        .receive(IntegrationKind.SLACK, subject(IntegrationKind.SLACK), "delivery", Map.of(), BODY))
                .isZero();
        rejected(IntegrationKind.SLACK, "connection-missing");
        noPayload();
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"SLACK", "GITLAB", "OUTLINE"})
    void shouldDropAnUnsubscribedDeliveryWithoutKeepingItsPayload(IntegrationKind kind) {
        assertThat(receiver().receive(kind, subject(kind), "delivery", headers(kind), BODY))
                .isZero();
        rejected(kind, "no-subscription");
        noPayload();
    }

    @ParameterizedTest
    @MethodSource("wrongRoutes")
    void shouldRejectVerifiedRouteMetadataThatDoesNotMatchTheLockedConnection(
            IntegrationKind kind, ConnectionConfig config, Map<String, String> headers) {
        Connection connection = candidate(kind, config, IntegrationState.ACTIVE);
        source(kind, connection);

        assertThat(receiver().receive(kind, subject(kind), "delivery", headers, BODY))
                .isZero();

        rejected(kind, "connection-route-mismatch");
        noPayload();
    }

    private static Stream<Arguments> wrongRoutes() {
        var gitlab = headers(IntegrationKind.GITLAB);
        return Stream.of(
                Arguments.of(
                        IntegrationKind.GITHUB,
                        new GitHubPatConfig("org", "https://other.example.test"),
                        headers(IntegrationKind.GITHUB)),
                Arguments.of(
                        IntegrationKind.GITHUB, new GitHubAppConfig(99L, "org", null), headers(IntegrationKind.GITHUB)),
                Arguments.of(
                        IntegrationKind.GITHUB,
                        new GitHubAppConfig(null, "org", null),
                        headers(IntegrationKind.GITHUB)),
                Arguments.of(IntegrationKind.GITHUB, config(IntegrationKind.OUTLINE), headers(IntegrationKind.GITHUB)),
                Arguments.of(IntegrationKind.GITLAB, config(IntegrationKind.SLACK), gitlab),
                Arguments.of(IntegrationKind.GITLAB, config(IntegrationKind.GITLAB), Map.of()),
                wrongGitLabRoute(ProviderEvent.ROUTE_WORKSPACE, "8"),
                wrongGitLabRoute(ProviderEvent.ROUTE_ORIGIN, "https://other.example.test"),
                wrongGitLabRoute(ProviderEvent.ROUTE_GROUP_ID, "99"),
                wrongGitLabRoute(
                        ProviderEvent.ROUTE_REGISTRATION, UUID.randomUUID().toString()),
                wrongGitLabRoute(ProviderEvent.ROUTE_HOOK, UUID.randomUUID().toString()),
                wrongGitLabRoute(ProviderEvent.ROUTE_PROJECT_ID, "7001"),
                wrongGitLabRoute(ProviderEvent.ROUTE_REGISTRATION, null),
                wrongGitLabRoute(ProviderEvent.ROUTE_HOOK, null),
                Arguments.of(IntegrationKind.OUTLINE, config(IntegrationKind.SLACK), headers(IntegrationKind.OUTLINE)),
                Arguments.of(
                        IntegrationKind.OUTLINE,
                        config(IntegrationKind.OUTLINE),
                        Map.of(OutlineDeliveryRoute.ROUTE, "key/replaced-route")),
                Arguments.of(IntegrationKind.OUTLINE, config(IntegrationKind.OUTLINE), Map.of()));
    }

    @Test
    void shouldAcknowledgeADeliveryOfAnOutlineSubscriptionThatAReplacementRetired() {
        var kind = IntegrationKind.OUTLINE;
        candidate(kind, config(kind), IntegrationState.ACTIVE);
        when(hooks.find(WORKSPACE, CONNECTION))
                .thenReturn(ConnectionHookFixtures.subscription("replacement", "key/replacement"));

        assertThat(receiver().receive(kind, subject(kind), "delivery", headers(kind), BODY))
                .isZero();

        rejected(kind, "connection-route-mismatch");
        noPayload();
    }

    @Test
    void shouldLetOutlineSendADeliveryAgainWhenItsConnectionChangedDuringTheReplacement() {
        var kind = IntegrationKind.OUTLINE;
        Connection connection = candidate(kind, config(kind), IntegrationState.ACTIVE);
        lenient()
                .when(hooks.find(WORKSPACE, CONNECTION))
                .thenReturn(ConnectionHookFixtures.subscription("replacement", "key/replacement"));
        doAnswer(ignored -> {
                    ReflectionTestUtils.setField(connection, "config", changedConfig(kind));
                    return null;
                })
                .when(entities)
                .refresh(connection);

        assertThatThrownBy(() -> receiver().receive(kind, subject(kind), "delivery", headers(kind), BODY))
                .isInstanceOf(TransientDataAccessResourceException.class);

        verify(store, never()).store(anyList());
    }

    /** The headers of the connection's own GitLab hook with one header changed, or without it. */
    private static Arguments wrongGitLabRoute(String header, @Nullable String value) {
        var headers = new LinkedHashMap<>(headers(IntegrationKind.GITLAB));
        if (value == null) headers.remove(header);
        else headers.put(header, value);
        return Arguments.of(IntegrationKind.GITLAB, config(IntegrationKind.GITLAB), headers);
    }

    @Test
    void shouldStampTheLifecycleUnderWhichItAdmittedAGitLabDelivery() {
        var kind = IntegrationKind.GITLAB;
        Connection connection = candidate(kind, config(kind), IntegrationState.ACTIVE);
        var headers = new LinkedHashMap<>(headers(kind));
        headers.put(ProviderEvent.ROUTE_LIFECYCLE, "99");
        when(store.store(anyList())).thenReturn(1);

        assertThat(receiver().receive(kind, subject(kind), "delivery", headers, BODY))
                .isOne();

        assertThat(onlyArrival().headers())
                .containsEntry(ProviderEvent.ROUTE_REGISTRATION, REGISTRATION.toString())
                .containsEntry(ProviderEvent.ROUTE_LIFECYCLE, Long.toString(connection.getLifecycleGeneration()));
    }

    @Test
    void shouldRequireAnActiveSourceInstallationEvenForPatFanout() {
        candidate(IntegrationKind.GITHUB, new GitHubPatConfig("org", null), IntegrationState.ACTIVE);
        assertThat(receiver()
                        .receive(
                                IntegrationKind.GITHUB,
                                subject(IntegrationKind.GITHUB),
                                "delivery",
                                headers(IntegrationKind.GITHUB),
                                BODY))
                .isZero();
        rejected(IntegrationKind.GITHUB, "connection-not-active");
        verify(store, never()).store(anyList());
    }

    @Test
    void shouldStorePatFanoutWhenTheSignedSourceInstallationIsActive() {
        candidate(IntegrationKind.GITHUB, new GitHubPatConfig("org", null), IntegrationState.ACTIVE);
        source(IntegrationKind.GITHUB, activeSource());
        when(store.store(anyList())).thenReturn(1);
        assertThat(receiver()
                        .receive(
                                IntegrationKind.GITHUB,
                                subject(IntegrationKind.GITHUB),
                                "delivery",
                                headers(IntegrationKind.GITHUB),
                                BODY))
                .isOne();
        assertThat(onlyArrival().workspaceId()).isEqualTo(WORKSPACE);
    }

    @Test
    void shouldRejectWorkWithoutTheSignedInstallationBeforeLookingForPatSubscribers() {
        assertThat(receiver()
                        .receive(IntegrationKind.GITHUB, subject(IntegrationKind.GITHUB), "delivery", Map.of(), BODY))
                .isZero();
        rejected(IntegrationKind.GITHUB, "work-event-without-source");
        verify(subscriptions, never()).subscribers(any(), any());
        verify(store, never()).store(anyList());
    }

    @Test
    void shouldRejectAnUnscopedGithubWorkEventEvenWithAnInstallationId() {
        assertThat(receiver()
                        .receive(
                                IntegrationKind.GITHUB,
                                "github.?.?.issues",
                                "delivery",
                                headers(IntegrationKind.GITHUB),
                                BODY))
                .isZero();
        rejected(IntegrationKind.GITHUB, "work-event-without-source");
        verify(store, never()).store(anyList());
    }

    @Test
    void shouldStoreInstallationControlWithoutAWorkspaceOrSubscription() {
        when(store.store(anyList())).thenReturn(1);
        assertThat(receiver().receive(IntegrationKind.GITHUB, "github.?.?.installation", "control", Map.of(), BODY))
                .isOne();
        var arrival = onlyArrival();
        assertThat(arrival.workspaceId()).isNull();
        assertThat(arrival.headers()).containsEntry(ProviderEvent.SOURCE_SERVER_URL, "https://github.com");
        verify(subscriptions, never()).subscribers(any(), any());
    }

    @Test
    void shouldReturnTheStorageResultWhenADeliveryWasAlreadyStored() {
        candidate(IntegrationKind.SLACK, config(IntegrationKind.SLACK), IntegrationState.ACTIVE);
        assertThat(receiver()
                        .receive(
                                IntegrationKind.SLACK,
                                subject(IntegrationKind.SLACK),
                                "duplicate",
                                headers(IntegrationKind.SLACK),
                                BODY))
                .isZero();
        assertThat(onlyArrival().deliveryKey()).isEqualTo("duplicate");
        assertThat(meters.find(ConnectionMetrics.WEBHOOK_REJECTED).counter()).isNull();
    }

    @Test
    void shouldPropagateTheDatabaseFailureSoThePipelineCanReturn503() {
        var failure = new DataAccessResourceFailureException("database unavailable");
        when(subscriptions.subscribers(eq(subject(IntegrationKind.SLACK)), anyMap()))
                .thenThrow(failure);
        assertThatThrownBy(() -> receiver()
                        .receive(IntegrationKind.SLACK, subject(IntegrationKind.SLACK), "delivery", Map.of(), BODY))
                .isSameAs(failure);
        verify(store, never()).store(anyList());
    }

    @Test
    void shouldHandOffUnderTheLockedConnectionWithoutAlsoQueueingTheEvent() {
        var kind = IntegrationKind.SLACK;
        var config = config(kind);
        candidate(kind, config, IntegrationState.ACTIVE);
        var handoff = mock(VerifiedWebhookHandoff.class);
        when(handoff.kind()).thenReturn(kind);
        when(handoff.store(any(), any())).thenReturn(1);

        int stored = receiver(List.of(handoff)).receive(kind, subject(kind), "delivery", headers(kind), BODY);

        var arrival = ArgumentCaptor.forClass(EventIntake.Arrival.class);
        var ordered = inOrder(connections, handoff);
        ordered.verify(connections).findAndLockLifecycleConnection(CONNECTION, WORKSPACE);
        ordered.verify(handoff)
                .store(eq(new VerifiedWebhookHandoff.LockedBinding(CONNECTION, "17", config)), arrival.capture());
        assertThat(stored).isOne();
        assertThat(arrival.getValue().payload()).isEqualTo(BODY);
        verify(store).store(List.of());
    }

    private ProviderEventReceiver receiver() {
        return receiver(List.of());
    }

    private ProviderEventReceiver receiver(List<VerifiedWebhookHandoff> handoffs) {
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenAnswer(ignored -> new SimpleTransactionStatus());
        var receiver = new ProviderEventReceiver(
                store,
                subscriptions,
                connections,
                meters,
                mock(EventTraceContext.class),
                new TransactionTemplate(manager),
                handoffs,
                List.of(
                        new GitHubDeliveryRoute(mock(WorkspaceEventScope.class)),
                        new GitLabDeliveryRoute(hooks),
                        new SlackDeliveryRoute(),
                        new OutlineDeliveryRoute(hooks)));
        ReflectionTestUtils.setField(receiver, "entityManager", entities);
        receivers.add(receiver);
        return receiver;
    }

    private Connection candidate(IntegrationKind kind, ConnectionConfig config, IntegrationState state) {
        var connection = connection(CONNECTION, kind, config, state);
        when(subscriptions.subscribers(eq(subject(kind)), anyMap()))
                .thenReturn(List.of(new ProviderEventSubscriptions.Subscription(WORKSPACE, CONNECTION)));
        when(connections.findByIdAndWorkspaceId(CONNECTION, WORKSPACE)).thenReturn(Optional.of(connection));
        when(connections.findAndLockLifecycleConnection(CONNECTION, WORKSPACE)).thenReturn(Optional.of(CONNECTION));
        lenient()
                .when(hooks.admits(WORKSPACE, CONNECTION, REGISTRATION, HOOK, null))
                .thenReturn(true);
        lenient()
                .when(hooks.find(WORKSPACE, CONNECTION))
                .thenReturn(ConnectionHookFixtures.subscription("sub", "key/route"));
        return connection;
    }

    private static Connection connection(
            long id, IntegrationKind kind, ConnectionConfig config, IntegrationState state) {
        var connection = new Connection(WORKSPACE, kind, "17", config);
        ReflectionTestUtils.setField(connection, "id", id);
        ConnectionFixtures.reachState(connection, state);
        return connection;
    }

    private static Connection activeSource() {
        return connection(19, IntegrationKind.GITHUB, config(IntegrationKind.GITHUB), IntegrationState.ACTIVE);
    }

    private void source(IntegrationKind kind, Connection connection) {
        if (kind != IntegrationKind.GITHUB) return;
        // A distinct source row permits PAT fan-out while each destination route is checked separately.
        Connection source =
                connection.getConfig() instanceof GitHubAppConfig app && Objects.equals(app.installationId(), 17L)
                        ? connection
                        : activeSource();
        when(connections.findAllByKindAndInstanceKeyAndStateIn(eq(kind), eq("17"), anyList()))
                .thenReturn(List.of(source));
        if (!Objects.equals(source.getId(), CONNECTION)) {
            when(connections.findAndLockLifecycleConnection(19, WORKSPACE)).thenReturn(Optional.of(19L));
        }
    }

    private void rejected(IntegrationKind kind, String reason) {
        assertThat(meters.get(ConnectionMetrics.WEBHOOK_REJECTED)
                        .tags("provider", kind.name().toLowerCase(Locale.ROOT), "reason", reason)
                        .counter()
                        .count())
                .isEqualTo(1);
    }

    private void noPayload() {
        mockingDetails(store).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("store"))
                .forEach(invocation -> {
                    List<?> stored = invocation.getArgument(0);
                    assertThat(stored).isEmpty();
                });
    }

    private EventIntake.Arrival onlyArrival() {
        var captor = arrivals();
        verify(store).store(captor.capture());
        assertThat(captor.getValue()).hasSize(1);
        return captor.getValue().getFirst();
    }

    private static ArgumentCaptor<List<EventIntake.Arrival>> arrivals() {
        return ArgumentCaptor.captor();
    }

    private static ConnectionConfig config(IntegrationKind kind) {
        return switch (kind) {
            case FIGMA -> throw new IllegalArgumentException("Figma has no provider installation");
            case GITHUB -> new GitHubAppConfig(17L, "org", null);
            case GITLAB -> new GitLabConfig("https://gitlab.example.test", 31L, null);
            case SLACK -> new SlackConfig("team", null, null);
            case OUTLINE -> new OutlineConfig("https://outline.example.test");
        };
    }

    private static ConnectionConfig changedConfig(IntegrationKind kind) {
        return switch (kind) {
            case FIGMA -> throw new IllegalArgumentException("Figma has no provider installation");
            case GITHUB -> new GitHubAppConfig(17L, "new-org", null);
            case GITLAB -> new GitLabConfig("https://gitlab.example.test", 32L, null);
            case SLACK -> new SlackConfig("new-team", null, null);
            case OUTLINE -> new OutlineConfig("https://moved.example.test");
        };
    }

    private static String subject(IntegrationKind kind) {
        return switch (kind) {
            case FIGMA -> throw new IllegalArgumentException("Figma has no provider installation");
            case GITHUB -> "github.org.repo.issues";
            case GITLAB -> "gitlab.?connection.11.push";
            case SLACK -> "slack.team.message";
            case OUTLINE -> "outline.sub.documents~update";
        };
    }

    private static String namespace(IntegrationKind kind) {
        return switch (kind) {
            case FIGMA -> throw new IllegalArgumentException("Figma has no provider installation");
            case GITHUB -> "https://github.com";
            case GITLAB -> "https://gitlab.example.test";
            case SLACK -> "https://slack.com";
            case OUTLINE -> "https://outline.example.test";
        };
    }

    private static Map<String, String> headers(IntegrationKind kind) {
        return switch (kind) {
            case FIGMA -> throw new IllegalArgumentException("Figma has no provider installation");
            case GITHUB -> Map.of(GitHubDeliveryRoute.INSTALLATION_ID, "17");
            case GITLAB ->
                Map.of(
                        ProviderEvent.ROUTE_WORKSPACE,
                        "7",
                        ProviderEvent.ROUTE_ORIGIN,
                        "https://gitlab.example.test",
                        ProviderEvent.ROUTE_GROUP_ID,
                        "31",
                        ProviderEvent.ROUTE_REGISTRATION,
                        REGISTRATION.toString(),
                        ProviderEvent.ROUTE_HOOK,
                        HOOK.toString());
            case SLACK -> Map.of();
            case OUTLINE -> Map.of(OutlineDeliveryRoute.ROUTE, "key/route");
        };
    }
}
