package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.TestTool;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLookup.Recipient;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLookup.Recipients;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.ConnectionView;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Installation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Sender;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Subscription;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Team;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Webhook;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Work;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceEventScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceEventScope.Admitted;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * An event reaches the active connections that its sender names, and no other. PostgreSQL tests of the receiver prove
 * the locking.
 */
class LockedConnectionLookupTest extends BaseUnitTest {
    private static final long WORKSPACE = 7;
    private static final long CONNECTION = 11;
    private static final long SENDER = 19;
    private static final UUID REGISTRATION = UUID.randomUUID();
    private static final UUID HOOK = UUID.randomUUID();
    private static final Work REPOSITORY = new Work("org", "repo");

    @Mock
    private WorkspaceEventScope workspaces;

    @Mock
    private ConnectedRepositories repositories;

    @Mock
    private ConnectionRepository connections;

    @Mock
    private ConnectionWebhooks webhooks;

    @Mock
    private EntityManager entities;

    @Mock
    private OwnerScope owners;

    private LockedConnectionLookup lookup;

    @BeforeEach
    void setUp() {
        lenient()
                .doAnswer(call -> {
                    call.<Runnable>getArgument(1).run();
                    return null;
                })
                .when(owners)
                .inWorkspaceJob(anyLong(), any());
        lookup = lookup(kind -> true);
        lenient().when(workspaces.admitted(WORKSPACE)).thenReturn(Optional.of(new Admitted(WORKSPACE, "org")));
        lenient().when(repositories.workspacesFollowing("org/repo")).thenReturn(List.of(WORKSPACE));
        lenient()
                .when(webhooks.admits(WORKSPACE, CONNECTION, REGISTRATION, HOOK, null))
                .thenReturn(true);
        lenient()
                .when(webhooks.holders(WebhookSet.Target.SUBSCRIPTION, "sub"))
                .thenReturn(List.of(holder(WORKSPACE, "key/route")));
        lenient()
                .when(webhooks.find(WORKSPACE, CONNECTION))
                .thenReturn(ConnectionWebhookFixtures.subscription("sub", "key/route"));
    }

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind#linked")
    void shouldGiveTheLockedActiveConnectionWithItsServer(IntegrationKind kind) {
        var connection = connected(kind, config(kind), ConnectionState.ACTIVE);

        assertThat(recipients(kind, sender(kind)))
                .isEqualTo(new Recipients(
                        List.of(new Recipient(
                                WORKSPACE, CONNECTION, serverUrl(kind), 31L, connection.getLifecycleGeneration())),
                        List.of()));

        var ordered = inOrder(connections, entities);
        ordered.verify(connections).findAndLockLifecycleConnection(CONNECTION, WORKSPACE);
        ordered.verify(entities).refresh(connection);
    }

    @ParameterizedTest
    @MethodSource("inactiveConnections")
    void shouldLeaveOutAConnectionInEachOtherState(IntegrationKind kind, ConnectionState state) {
        connected(kind, config(kind), state);

        assertRefused(kind, sender(kind), "connection-not-active");
    }

    private static Stream<Arguments> inactiveConnections() {
        return IntegrationKind.linked()
                .flatMap(kind -> Stream.of(ConnectionState.values())
                        .filter(state -> state != ConnectionState.ACTIVE)
                        .map(state -> Arguments.of(kind, state)));
    }

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind#linked")
    void shouldLeaveOutAConnectionThatChangedItsProviderBeforeTheLock(IntegrationKind kind) {
        var connection = connected(kind, config(kind), ConnectionState.ACTIVE);
        var other = IntegrationKind.SLACK.equals(kind) ? IntegrationKind.OUTLINE : IntegrationKind.SLACK;
        changesBeforeTheLock(connection, "kind", other);

        assertRefused(kind, sender(kind), "connection-not-active");
    }

    @Test
    void shouldLeaveOutAConnectionThatFollowsAnotherSourceSinceItsSelection() {
        var gitlab = connected(IntegrationKind.GITLAB, config(IntegrationKind.GITLAB), ConnectionState.ACTIVE);
        changesBeforeTheLock(gitlab, "config", new GitLabConfig("https://gitlab.example.test", 32L, null));
        assertRefused(IntegrationKind.GITLAB, sender(IntegrationKind.GITLAB), "connection-route-mismatch");

        var slack = connected(IntegrationKind.SLACK, config(IntegrationKind.SLACK), ConnectionState.ACTIVE);
        changesBeforeTheLock(slack, "config", new SlackConfig("18", null, null));
        assertRefused(IntegrationKind.SLACK, sender(IntegrationKind.SLACK), "connection-route-mismatch");
    }

    @ParameterizedTest
    @ValueSource(strings = {"SLACK", "GITLAB", "OUTLINE"})
    void shouldLeaveOutAConnectionThatWasDeletedBeforeTheLock(IntegrationKind kind) {
        var connection = connected(kind, config(kind), ConnectionState.ACTIVE);
        when(connections.findAndLockLifecycleConnection(CONNECTION, WORKSPACE)).thenReturn(Optional.empty());

        assertRefused(kind, sender(kind), "connection-missing");
        verify(entities, never()).refresh(connection);
    }

    @Test
    void shouldLeaveOutAConnectionThatWasDeletedAfterItsSelection() {
        connected(IntegrationKind.SLACK, config(IntegrationKind.SLACK), ConnectionState.ACTIVE);
        when(connections.findByIdAndWorkspaceId(CONNECTION, WORKSPACE)).thenReturn(Optional.empty());

        assertRefused(IntegrationKind.SLACK, sender(IntegrationKind.SLACK), "connection-missing");
    }

    /** Webhook B took the place of webhook A. Webhook A still exists at the tool, and its signature is still valid. */
    @Test
    void shouldLeaveOutAReplacedWebhookOnceTheConnectionHoldsTheNewOne() {
        var kind = IntegrationKind.GITLAB;
        connected(kind, config(kind), ConnectionState.ACTIVE);
        var replaced = sender(kind);
        assertReached(kind, replaced);

        UUID next = UUID.randomUUID();
        when(webhooks.admits(WORKSPACE, CONNECTION, REGISTRATION, HOOK, null)).thenReturn(false);
        when(webhooks.admits(WORKSPACE, CONNECTION, next, next, null)).thenReturn(true);

        assertRefused(kind, replaced, "connection-route-mismatch");
        assertReached(kind, new Webhook("https://gitlab.example.test", WORKSPACE, CONNECTION, 31, next, next, null));
    }

    @Test
    void shouldLeaveOutASubscriptionThatWasReplacedBeforeTheLock() {
        var kind = IntegrationKind.OUTLINE;
        connected(kind, config(kind), ConnectionState.ACTIVE);
        when(webhooks.find(WORKSPACE, CONNECTION))
                .thenReturn(ConnectionWebhookFixtures.subscription("replacement", "key/replacement"));

        assertRefused(kind, sender(kind), "connection-route-mismatch");
    }

    @ParameterizedTest
    @MethodSource("otherSources")
    void shouldLeaveOutAConnectionThatIsNotTheOneOfTheSender(
            IntegrationKind kind, ConnectionConfig config, Sender sender) {
        connected(kind, config, ConnectionState.ACTIVE);

        assertRefused(kind, sender, "connection-route-mismatch");
    }

    private static Stream<Arguments> otherSources() {
        var github = sender(IntegrationKind.GITHUB);
        var gitlab = config(IntegrationKind.GITLAB);
        String server = "https://gitlab.example.test";
        return Stream.of(
                Arguments.of(IntegrationKind.GITHUB, new GitHubPatConfig("https://other.example.test"), github),
                Arguments.of(IntegrationKind.GITHUB, new GitHubAppConfig(99L, null), github),
                Arguments.of(IntegrationKind.GITHUB, new GitHubAppConfig(null, null), github),
                Arguments.of(IntegrationKind.GITHUB, config(IntegrationKind.OUTLINE), github),
                Arguments.of(IntegrationKind.GITLAB, config(IntegrationKind.SLACK), sender(IntegrationKind.GITLAB)),
                Arguments.of(
                        IntegrationKind.GITLAB,
                        gitlab,
                        new Webhook("https://other.example.test", WORKSPACE, CONNECTION, 31, REGISTRATION, HOOK, null)),
                Arguments.of(
                        IntegrationKind.GITLAB,
                        gitlab,
                        new Webhook(server, WORKSPACE, CONNECTION, 99, REGISTRATION, HOOK, null)),
                Arguments.of(
                        IntegrationKind.GITLAB,
                        gitlab,
                        new Webhook(server, WORKSPACE, CONNECTION, 31, UUID.randomUUID(), HOOK, null)),
                Arguments.of(
                        IntegrationKind.GITLAB,
                        gitlab,
                        new Webhook(server, WORKSPACE, CONNECTION, 31, REGISTRATION, UUID.randomUUID(), null)),
                Arguments.of(
                        IntegrationKind.GITLAB,
                        gitlab,
                        new Webhook(server, WORKSPACE, CONNECTION, 31, REGISTRATION, HOOK, 7001L)));
    }

    /** The workspace in the credential does not own the connection, so the lock finds no row. */
    @Test
    void shouldLeaveOutAWebhookThatNamesTheConnectionInAnotherWorkspace() {
        connected(IntegrationKind.GITLAB, config(IntegrationKind.GITLAB), ConnectionState.ACTIVE);
        when(workspaces.admitted(8L)).thenReturn(Optional.of(new Admitted(8L, "other")));

        assertRefused(
                IntegrationKind.GITLAB,
                new Webhook("https://gitlab.example.test", 8, CONNECTION, 31, REGISTRATION, HOOK, null),
                "connection-missing");
    }

    @Test
    void shouldFindTheConnectionOfASubscriptionOnlyByItsRoute() {
        var kind = IntegrationKind.OUTLINE;
        connected(kind, config(kind), ConnectionState.ACTIVE);
        when(webhooks.holders(WebhookSet.Target.SUBSCRIPTION, "sub"))
                .thenReturn(List.of(
                        holder(8L, "key/other-route"),
                        holder(9L, "key/refused-route"),
                        holder(WORKSPACE, "key/route")));

        assertReached(kind, new Subscription("sub", "key/route"));
        assertRefused(kind, new Subscription("sub", "key/refused-route"), "no-subscription");
        assertRefused(kind, new Subscription("sub", "key/no-route"), "no-subscription");
        assertRefused(kind, new Subscription("sub-2", "key/route"), "no-subscription");
    }

    @Test
    void shouldReachTheWorkspaceThatMonitorsTheRepositoryOrOwnsTheAccount() {
        var kind = IntegrationKind.GITHUB;
        connected(kind, config(kind), ConnectionState.ACTIVE);
        when(workspaces.ofAccount("org")).thenReturn(List.of(WORKSPACE));
        when(workspaces.ofAccount("ORG")).thenReturn(List.of(WORKSPACE));

        assertReached(kind, installation(REPOSITORY));
        assertReached(kind, installation(new Work("org", null)));
        assertRefused(kind, installation(new Work("org", "other")), "no-subscription");
        assertRefused(kind, installation(new Work("ORG", null)), "no-subscription");
        assertRefused(kind, installation(new Work("other", null)), "no-subscription");
    }

    @Test
    void shouldReachNobodyWhenNoConnectionHasTheAccountOfTheTeam() {
        connected(IntegrationKind.SLACK, config(IntegrationKind.SLACK), ConnectionState.ACTIVE);

        assertRefused(IntegrationKind.SLACK, new Team("https://slack.com", "other", REGISTRATION), "no-subscription");
    }

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind#linked")
    void shouldReachNoWorkspaceThatTheScopeDoesNotAdmit(IntegrationKind kind) {
        connected(kind, config(kind), ConnectionState.ACTIVE);
        when(workspaces.admitted(WORKSPACE)).thenReturn(Optional.empty());

        assertRefused(kind, sender(kind), "no-subscription");
    }

    @Test
    void shouldReachAPausedWorkspaceOnlyWithAnEventThatItHandlesWhilePaused() {
        var kind = IntegrationKind.SLACK;
        connected(kind, config(kind), ConnectionState.ACTIVE);
        when(workspaces.admitted(WORKSPACE)).thenReturn(Optional.empty());
        when(workspaces.admittedWhilePaused(WORKSPACE)).thenReturn(Optional.of(new Admitted(WORKSPACE, "org")));

        for (var event : List.of(
                new VerifiedEvent("subject", sender(kind), true, List.of()),
                new VerifiedEvent("subject", sender(kind), false, true, List.of()))) {
            assertThat(lookup.recipients(kind, event))
                    .isInstanceOfSatisfying(
                            Recipients.class,
                            found -> assertThat(found.active())
                                    .extracting(Recipient::id)
                                    .containsExactly(CONNECTION));
        }
        assertRefused(kind, sender(kind), "no-subscription");
    }

    @Test
    void shouldReachAConnectionWithATokenOnlyWhileTheInstallationThatSentTheEventIsActive() {
        var kind = IntegrationKind.GITHUB;
        connected(kind, new GitHubPatConfig(null), ConnectionState.ACTIVE);
        assertReached(kind, sender(kind));

        withProviderAccount(kind, connection(SENDER, kind, config(kind), ConnectionState.DISCONNECTED));
        assertRefused(kind, sender(kind), "connection-not-active");

        when(connections.findAccountConnections(kind.name(), "17")).thenReturn(List.of());
        assertRefused(kind, sender(kind), "connection-not-active");
    }

    @Test
    void shouldAskForNoConnectionWhenTheEventNamesNoSender() {
        assertRefused(IntegrationKind.GITHUB, null, "work-event-without-source");
        verifyNoInteractions(connections);
    }

    @Test
    void shouldReachOnlyTheConnectionThatUsesThisAppAndInstallation() {
        var kind = IntegrationKind.GITHUB;
        connected(kind, config(kind), ConnectionState.ACTIVE);
        assertReached(kind, installation(null));
        assertRefused(kind, new Installation("https://github.com", 43L, "17", null), "connection-not-active");
    }

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind#linked")
    void shouldReachNobodyWhileTheToolIsTurnedOff(IntegrationKind kind) {
        connected(kind, config(kind), ConnectionState.ACTIVE);
        lookup = lookup(other -> !kind.equals(other));

        assertRefused(kind, sender(kind), "no-subscription");
    }

    private LockedConnectionLookup lookup(Predicate<IntegrationKind> turnedOn) {
        var tools = IntegrationKind.linked()
                .map(kind -> new ConnectableTool(kind, turnedOn.test(kind)))
                .toList();
        var built = new LockedConnectionLookup(workspaces, repositories, connections, webhooks, tools, owners);
        ReflectionTestUtils.setField(built, "entityManager", entities);
        return built;
    }

    private Recipients recipients(IntegrationKind kind, @Nullable Sender sender) {
        return lookup.recipients(kind, new VerifiedEvent("subject", sender, false, List.of()));
    }

    private void assertReached(IntegrationKind kind, Sender sender) {
        assertThat(recipients(kind, sender))
                .as("%s", sender)
                .isInstanceOfSatisfying(
                        Recipients.class,
                        found -> assertThat(found.active())
                                .extracting(Recipient::workspaceId, Recipient::id)
                                .containsExactly(tuple(WORKSPACE, CONNECTION)));
    }

    private void assertRefused(IntegrationKind kind, @Nullable Sender sender, String reason) {
        assertThat(recipients(kind, sender)).as("%s", sender).isEqualTo(new Recipients(List.of(), List.of(reason)));
    }

    /** The connection of the workspace. For GitHub, installation 17 sends the events, which can be another connection. */
    private Connection connected(IntegrationKind kind, ConnectionConfig config, ConnectionState state) {
        var connection = connection(CONNECTION, kind, config, state);
        lenient()
                .when(connections.findViewsByWorkspaceId(WORKSPACE))
                .thenReturn(List.of(new ConnectionView(CONNECTION, kind, state, null, null)));
        lenient()
                .when(connections.findByIdAndWorkspaceId(CONNECTION, WORKSPACE))
                .thenReturn(Optional.of(connection));
        lenient()
                .when(connections.findAndLockLifecycleConnection(anyLong(), eq(WORKSPACE)))
                .thenAnswer(call -> Optional.of(call.<Long>getArgument(0)));
        boolean another = IntegrationKind.GITHUB.equals(kind) && !config.equals(config(kind));
        withProviderAccount(
                kind, another ? connection(SENDER, kind, config(kind), ConnectionState.ACTIVE) : connection);
        return connection;
    }

    private void withProviderAccount(IntegrationKind kind, Connection connection) {
        lenient()
                .when(connections.findAccountConnections(kind.name(), "17"))
                .thenReturn(List.of(
                        new ConnectionRepository.ConnectionKey(Objects.requireNonNull(connection.getId()), WORKSPACE)));
        lenient()
                .when(connections.findByIdAndWorkspaceId(Objects.requireNonNull(connection.getId()), WORKSPACE))
                .thenReturn(Optional.of(connection));
    }

    private static Connection connection(
            long id, IntegrationKind kind, ConnectionConfig config, ConnectionState state) {
        var connection = new Connection(WORKSPACE, kind, config);
        ReflectionTestUtils.setField(connection, "id", id);
        connection.bindServer(31L);
        ConnectionFixtures.reachState(connection, state);
        return connection;
    }

    /** Another transaction commits the change between the selection and the lock, so the refresh reads it. */
    private void changesBeforeTheLock(Connection connection, String field, Object value) {
        doAnswer(ignored -> {
                    ReflectionTestUtils.setField(connection, field, value);
                    return null;
                })
                .when(entities)
                .refresh(connection);
    }

    private static ConnectionWebhooks.Holder holder(long workspaceId, String route) {
        return new ConnectionWebhooks.Holder(
                workspaceId, CONNECTION, new WebhookSet.Hook(UUID.randomUUID(), null, "sub", null), route);
    }

    private static ConnectionConfig config(IntegrationKind kind) {
        return switch (kind.name()) {
            case "FIGMA" -> TestTool.figma("17");
            case "GITHUB" -> new GitHubAppConfig(17L, 42L, null);
            case "GITLAB" -> new GitLabConfig("https://gitlab.example.test", 31L, null);
            case "SLACK" -> new SlackConfig("17", null, null, null, null, null, REGISTRATION);
            case "OUTLINE" -> new OutlineConfig("https://outline.example.test", null);
            default -> throw new IllegalArgumentException("No fixture for " + kind);
        };
    }

    private static String serverUrl(IntegrationKind kind) {
        return switch (kind.name()) {
            case "FIGMA" -> "https://www.figma.com";
            case "GITHUB" -> "https://github.com";
            case "GITLAB" -> "https://gitlab.example.test";
            case "SLACK" -> "https://slack.com";
            case "OUTLINE" -> "https://outline.example.test";
            default -> throw new IllegalArgumentException("No fixture for " + kind);
        };
    }

    /** What each adapter verifies before it names the sender. */
    private static Sender sender(IntegrationKind kind) {
        return switch (kind.name()) {
            case "GITHUB" -> installation(REPOSITORY);
            case "GITLAB" ->
                new Webhook("https://gitlab.example.test", WORKSPACE, CONNECTION, 31, REGISTRATION, HOOK, null);
            case "SLACK" -> new Team("https://slack.com", "17", REGISTRATION);
            case "OUTLINE", "FIGMA" -> new Subscription("sub", "key/route");
            default -> throw new IllegalArgumentException("No fixture for " + kind);
        };
    }

    private static Installation installation(@Nullable Work work) {
        return new Installation("https://github.com", 42L, "17", work);
    }
}
