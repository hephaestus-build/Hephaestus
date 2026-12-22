package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService.TransitionRequest;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.work.scm.github.connect.GitHubConnectionStrategy;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.adoption.GitHubInstallationAccountKind;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.adoption.GitHubInstallationRequests;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationLifecycle;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationProvisioning;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/**
 * An admin's disconnect of GitHub holds until a person connects again. The server start reads every installation of
 * the app from GitHub, so each test runs that start with a list of installations.
 */
class GitHubAdminDisconnectIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private IdentityProviderRepository identityProviders;

    @Autowired
    private GitHubInstallationLifecycle lifecycle;

    @Autowired
    private GitHubInstallationProvisioning provisioning;

    @Autowired
    private WorkspaceService workspaceService;

    @Autowired
    private WorkspaceScopeFilter scopeFilter;

    @Autowired
    private GitHubInstallationRequests requests;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionService service;

    @Autowired
    private GitHubConnectionStrategy strategy;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    /** An installation as GitHub lists it. */
    private record Installation(long id, long accountId, String login) {}

    @BeforeEach
    void setUp() {
        if (identityProviders
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .isEmpty()) {
            identityProviders.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com"));
        }
    }

    @Test
    void shouldKeepTheDisconnectAndStillConnectTheNextInstallationWhenTheServerRestartsDuringTheRemoval() {
        var disconnected = installation();
        restart(disconnected);
        var connection = connection(disconnected);
        disconnect(connection);
        var next = installation();

        restart(disconnected, next);

        assertThat(state(connection)).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(workspaces.findByInstallationId(next.id()))
                .as("a disconnected installation does not stop the next one")
                .isPresent();
    }

    @Test
    void shouldKeepTheDisconnectAndStillConnectTheNextInstallationWhenAPersonHadConnectedIt() {
        var disconnected = installation();
        var connection = connectedByAPerson(disconnected);
        disconnect(connection);
        releaseRemoval(connection);
        var next = installation();

        restart(disconnected, next);

        assertThat(state(connection)).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(workspaces.findByInstallationId(next.id())).isPresent();
    }

    @Test
    void shouldKeepAnAdminsSuspensionWhenTheServerRestarts() {
        var installation = installation();
        var connection = connectedByAPerson(installation);
        service.transition(connection, byAdmin(IntegrationState.SUSPENDED, "SUSPEND"));
        String renamed = "renamed-" + installation.accountId();

        restart(new Installation(installation.id(), installation.accountId(), renamed));

        assertThat(state(connection)).isEqualTo(IntegrationState.SUSPENDED);
        assertThat(workspace(connection))
                .as("the workspace still follows the account")
                .extracting(Workspace::getRepositorySelection, Workspace::getAccountLogin)
                .containsExactly(RepositorySelection.SELECTED, renamed);
        assertThat(jdbc.queryForObject(
                        "SELECT o.login FROM workspace w JOIN organization o ON o.id = w.organization_id WHERE w.id = ?",
                        String.class,
                        connection.getWorkspace().getId()))
                .isEqualTo(renamed);
        assertThat(reload(connection).getDisplayName()).isEqualTo(renamed);
    }

    @Test
    void shouldBindNoWorkspaceWhileAnAdminsSuspensionHolds() {
        var installation = installation();
        var connection = connectedByAPerson(installation);
        end(connection, IntegrationState.SUSPENDED);

        assertThat(provisioning.createOrUpdateFromInstallation(
                        installation.id(),
                        installation.accountId(),
                        installation.login(),
                        GitHubInstallationAccountKind.ORGANIZATION,
                        null,
                        RepositorySelection.SELECTED))
                .as("a returned workspace starts a synchronization")
                .isNull();
        assertThatThrownBy(
                        () -> service.transition(reload(connection), byAdmin(IntegrationState.ACTIVE, "INSTALL_BIND")))
                .as("an admin's suspension that commits after the check of the row")
                .isInstanceOf(IllegalStateException.class);
        assertThat(state(connection)).isEqualTo(IntegrationState.SUSPENDED);
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITHUB", "GITLAB"})
    void shouldLeaveTheWorkspaceToItsActiveConnectionWhenTheServerRestartsWithASuspendedInstallation(
            IntegrationKind current) {
        var earlier = installation();
        var suspended = connectedByAPerson(earlier);
        end(suspended, IntegrationState.SUSPENDED);
        var connected = current == IntegrationKind.GITHUB
                ? connect(suspended.getWorkspace(), installation())
                : connectGitLab(suspended.getWorkspace());
        var before = workspace(suspended);

        restart(new Installation(earlier.id(), earlier.accountId(), "renamed-" + earlier.accountId()));

        assertThat(state(connected)).isEqualTo(IntegrationState.ACTIVE);
        assertThat(state(suspended)).isEqualTo(IntegrationState.SUSPENDED);
        assertThat(workspace(suspended))
                .extracting(Workspace::getAccountLogin, Workspace::getRepositorySelection)
                .containsExactly(before.getAccountLogin(), before.getRepositorySelection());
        assertThat(workspace(suspended).getOrganizationId()).isNull();
    }

    @Test
    void shouldKeepTheCurrentInstallationWhenTheServerRestartsWithAnEarlierDisconnectedOne() {
        var earlier = installation();
        restart(earlier);
        var disconnected = connection(earlier);
        disconnect(disconnected);
        releaseRemoval(disconnected);
        var current = installation();
        var connected = connect(disconnected.getWorkspace(), current);

        restart(earlier, current);

        assertThat(state(connected)).isEqualTo(IntegrationState.ACTIVE);
        assertThat(state(disconnected)).isEqualTo(IntegrationState.UNINSTALLED);
    }

    @Test
    void shouldLeaveTheWorkspaceUnchangedWhenGitHubReportsOnADisconnectedInstallation() {
        var installation = installation();
        var connection = connectedByAPerson(installation);
        disconnect(connection);
        var before = workspace(connection);

        lifecycle.suspendForInstallation(installation.id());
        lifecycle.updateRepositorySelection(installation.id(), RepositorySelection.SELECTED);
        lifecycle.handleAccountRename(
                installation.id(), installation.login(), "renamed-" + installation.accountId(), Instant.now());

        assertThat(workspace(connection))
                .extracting(Workspace::getStatus, Workspace::getRepositorySelection, Workspace::getAccountLogin)
                .containsExactly(
                        Workspace.WorkspaceStatus.ACTIVE, before.getRepositorySelection(), before.getAccountLogin());
    }

    @Test
    void shouldFollowTheAccountButStaySuspendedWhenGitHubRenamesItDuringAnAdminsSuspension() {
        var installation = installation();
        var connection = connectedByAPerson(installation);
        end(connection, IntegrationState.SUSPENDED);
        String renamed = "renamed-" + installation.accountId();

        lifecycle.updateRepositorySelection(installation.id(), RepositorySelection.SELECTED);
        lifecycle.handleAccountRename(installation.id(), installation.login(), renamed, Instant.now());

        assertThat(workspace(connection))
                .extracting(Workspace::getRepositorySelection, Workspace::getAccountLogin)
                .containsExactly(RepositorySelection.SELECTED, renamed);
        assertThat(state(connection)).isEqualTo(IntegrationState.SUSPENDED);
    }

    @Test
    void shouldStayPausedAfterTheAdminResumesWhenGitHubSuspendedTheInstallationMeanwhile() {
        var installation = installation();
        var connection = connectedByAPerson(installation);
        end(connection, IntegrationState.SUSPENDED);

        lifecycle.suspendForInstallation(installation.id());
        service.transition(reload(connection), byAdmin(IntegrationState.ACTIVE, "REACTIVATE"));
        assertThat(workspace(connection).getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);

        lifecycle.resumeForInstallation(installation.id());
        assertThat(workspace(connection).getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    void shouldKeepThePauseWhenGitHubSuspendsTheInstallationDuringTheServerStart() {
        var installation = installation();
        var connection = connectedByAPerson(installation);
        lifecycle.suspendForInstallation(installation.id());
        var appTokens = mock(GitHubAppTokenService.class);
        when(appTokens.isInstallationMarkedSuspended(installation.id())).thenReturn(true);

        restart(appTokens, installation);

        assertThat(workspace(connection).getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationState.class,
            names = {"UNINSTALLED", "SUSPENDED"})
    void shouldReleaseGitHubsPauseButStayEndedWhenGitHubUnsuspendsAnInstallationThatAnAdminEnded(
            IntegrationState ended) {
        var installation = installation();
        var connection = connectedByAPerson(installation);
        lifecycle.suspendForInstallation(installation.id());
        end(connection, ended);

        assertThat(lifecycle.resumeForInstallation(installation.id()))
                .as("nothing to synchronize")
                .isEmpty();

        assertThat(workspace(connection).getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(state(connection)).isEqualTo(ended);
    }

    @Test
    void shouldReleaseGitHubsPauseWhenTheServerRestartsAfterTheDisconnect() {
        var installation = installation();
        var connection = connectedByAPerson(installation);
        lifecycle.suspendForInstallation(installation.id());
        disconnect(connection);
        releaseRemoval(connection);

        restart(installation);

        assertThat(workspace(connection).getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(state(connection)).isEqualTo(IntegrationState.UNINSTALLED);
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationState.class,
            names = {"ACTIVE", "SUSPENDED"})
    void shouldKeepThePauseOfTheCurrentInstallationWhenGitHubReportsTheDisconnectedOneAsActive(IntegrationState state) {
        var earlier = installation();
        var disconnected = connectedByAPerson(earlier);
        disconnect(disconnected);
        var current = installation();
        var connected = connect(disconnected.getWorkspace(), current);
        if (state == IntegrationState.SUSPENDED) end(connected, state);
        lifecycle.suspendForInstallation(current.id());

        lifecycle.resumeForInstallation(earlier.id());
        assertThat(workspace(disconnected).getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);

        lifecycle.resumeForInstallation(current.id());
        assertThat(workspace(disconnected).getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    void shouldReleaseButNotRepeatGitHubsPauseWhileGitLabIsActive() {
        var installation = installation();
        var suspended = connectedByAPerson(installation);
        end(suspended, IntegrationState.SUSPENDED);
        lifecycle.suspendForInstallation(installation.id());
        connectGitLab(suspended.getWorkspace());

        lifecycle.resumeForInstallation(installation.id());
        assertThat(workspace(suspended).getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);

        lifecycle.suspendForInstallation(installation.id());
        assertThat(workspace(suspended).getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    /** {@code boundBefore}: the history then already holds the bind, so the transition alone would report success. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefuseABindWhenAnAdminDisconnectsAfterTheCheck(boolean boundBefore) {
        var installation = installation();
        if (boundBefore) restart(installation);
        var connection = boundBefore ? connection(installation) : connectedByAPerson(installation);
        disconnect(connection);
        releaseRemoval(connection);

        assertThatThrownBy(() -> service.upsertGitHubAppConnection(
                        workspace(connection),
                        1L,
                        installation.id(),
                        installation.login(),
                        "install-bind-" + installation.id()))
                .isInstanceOf(IllegalStateException.class);

        assertThat(state(connection)).isEqualTo(IntegrationState.UNINSTALLED);
    }

    @Test
    void shouldConnectTheNextInstallationWhenOneFails() {
        var failing = new Installation(newId(), newId(), "");
        var next = installation();

        restart(failing, next);

        assertThat(workspaces.findByInstallationId(failing.id())).isEmpty();
        assertThat(workspaces.findByInstallationId(next.id())).isPresent();
    }

    @Test
    void shouldLeaveTheDisconnectedWorkspaceAsTheAdminLeftItWhenTheServerRestarts() {
        var installation = installation();
        restart(installation);
        var connection = connection(installation);
        disconnect(connection);
        releaseRemoval(connection);

        restart(installation);

        assertThat(jdbc.queryForObject(
                        "SELECT organization_id IS NULL FROM workspace WHERE id = ?",
                        Boolean.class,
                        connection.getWorkspace().getId()))
                .as("the disconnect unlinked the organization with the data it erased")
                .isTrue();
    }

    @Test
    void shouldStayConnectedAcrossRestartsWhenAPersonConnectsTheSameInstallationAgain() {
        var installation = installation();
        restart(installation);
        var connection = connection(installation);
        disconnect(connection);
        releaseRemoval(connection);
        restart(installation);

        service.transition(reload(connection), byAdmin(IntegrationState.ACTIVE, "OAUTH_COMPLETE"));
        restart(installation);

        assertThat(state(connection)).isEqualTo(IntegrationState.ACTIVE);
    }

    @Test
    void shouldBindOnceWhenTheSameInstallationArrivesAgain() {
        var installation = installation();
        restart(installation);
        var bound = connection(installation);

        restart(installation);
        restart(installation);

        assertThat(states(bound.getWorkspace())).containsExactly(IntegrationState.ACTIVE);
        assertThat(connection(installation).getLifecycleGeneration()).isEqualTo(bound.getLifecycleGeneration());
    }

    @Test
    void shouldBindOneConnectionWhenTwoServersStartTogether() throws Exception {
        var installation = installation();

        together(() -> restart(installation), () -> restart(installation));

        assertThat(states(connection(installation).getWorkspace())).containsExactly(IntegrationState.ACTIVE);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM workspace WHERE account_login = ?", Integer.class, installation.login()))
                .isOne();
    }

    private static void together(Runnable... servers) throws Exception {
        var start = new CyclicBarrier(servers.length);
        try (var executor = Executors.newFixedThreadPool(servers.length)) {
            List<Future<Void>> runs = new ArrayList<>();
            for (Runnable server : servers) {
                Callable<Void> run = () -> {
                    start.await();
                    server.run();
                    return null;
                };
                runs.add(executor.submit(run));
            }
            for (Future<Void> run : runs) run.get();
        }
    }

    /** The server start: it reads the installations from GitHub and connects each one. */
    private void restart(Installation... listed) {
        restart(mock(GitHubAppTokenService.class), listed);
    }

    private void restart(GitHubAppTokenService appTokens, Installation... listed) {
        String installations = Stream.of(listed)
                .map(installation -> """
                        {"id":%d,"repository_selection":"selected",
                         "account":{"id":%d,"login":"%s","type":"Organization"}}
                        """.formatted(installation.id(), installation.accountId(), installation.login()))
                .collect(Collectors.joining(",", "[", "]"));
        when(appTokens.isConfigured()).thenReturn(true);
        when(appTokens.generateAppJWT()).thenReturn("app-jwt");
        var github = WebClient.builder()
                .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .body(
                                request.url().getPath().endsWith("/installations")
                                        ? installations
                                        : "{\"id\":1,\"name\":\"Hephaestus\",\"slug\":\"hephaestus\"}")
                        .build()));
        new GitHubInstallationReconciler(
                        appTokens, lifecycle, provisioning, workspaceService, scopeFilter, requests, github)
                .reconcile();
    }

    private Connection connectedByAPerson(Installation installation) {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("disconnect-" + newId()));
        return connect(workspace, installation);
    }

    /** As the return from GitHub does it, after it proved that the person owns the installation's account. */
    private Connection connect(Workspace workspace, Installation installation) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var pending = connections.saveAndFlush(new Connection(
                    workspaces.findById(workspace.getId()).orElseThrow(),
                    IntegrationKind.GITHUB,
                    Long.toString(installation.id()),
                    new ConnectionConfig.GitHubAppConfig(installation.id(), 1L, installation.login(), null, Set.of())));
            return service.transition(pending, byAdmin(IntegrationState.ACTIVE, "OAUTH_COMPLETE"));
        }));
    }

    private Connection connectGitLab(Workspace workspace) {
        long groupId = newId();
        var gitLab = new Connection(
                workspace,
                IntegrationKind.GITLAB,
                Long.toString(groupId),
                new ConnectionConfig.GitLabConfig("https://gitlab.example.com", groupId, null, Set.of(), null));
        ConnectionFixtures.reachState(gitLab, IntegrationState.ACTIVE);
        return connections.saveAndFlush(gitLab);
    }

    private void disconnect(Connection connection) {
        service.disconnect(reload(connection), byAdmin(IntegrationState.UNINSTALLED, "DISCONNECT"), strategy);
    }

    /** An admin disconnects or suspends the connection. */
    private void end(Connection connection, IntegrationState ended) {
        if (ended == IntegrationState.UNINSTALLED) disconnect(connection);
        else service.transition(reload(connection), byAdmin(ended, "SUSPEND"));
    }

    private Workspace workspace(Connection connection) {
        return workspaces.findById(connection.getWorkspace().getId()).orElseThrow();
    }

    /** An instance admin reviewed the removal at GitHub and released the installation. */
    private void releaseRemoval(Connection connection) {
        jdbc.update("""
                DELETE FROM provider_resource_repair WHERE id IN (
                    SELECT repair_id FROM connection_provider_repair WHERE workspace_id = ? AND connection_id = ?)
                """, connection.getWorkspace().getId(), connection.getId());
    }

    private static TransitionRequest byAdmin(IntegrationState next, String event) {
        return TransitionRequest.byAccount(
                next, event, "ADMIN", null, UUID.randomUUID().toString(), null);
    }

    private Connection connection(Installation installation) {
        var workspace = workspaces.findByInstallationId(installation.id()).orElseThrow();
        return connections
                .findByWorkspaceIdAndKindAndInstanceKey(
                        workspace.getId(), IntegrationKind.GITHUB, Long.toString(installation.id()))
                .orElseThrow();
    }

    private Connection reload(Connection connection) {
        return connections
                .findByIdAndWorkspaceId(
                        connection.getId(), connection.getWorkspace().getId())
                .orElseThrow();
    }

    private @Nullable IntegrationState state(Connection connection) {
        return reload(connection).getState();
    }

    private List<IntegrationState> states(Workspace workspace) {
        return connections.findByWorkspaceId(workspace.getId()).stream()
                .map(Connection::getState)
                .toList();
    }

    private static Installation installation() {
        long accountId = newId();
        return new Installation(newId(), accountId, "disconnect-" + accountId);
    }

    private static long newId() {
        return Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L) + 1;
    }
}
