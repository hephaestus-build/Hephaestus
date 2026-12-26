package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProvisioning;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubAppCallsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationLifecycle;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.AccountWorkspaces;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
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
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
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
    private GitHubInstallationBinding binding;

    @Autowired
    private AccountWorkspaces accountWorkspaces;

    @Autowired
    private RecordedConnections recordedConnections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionProvisioning connect;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ConnectionErasures erasures;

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
        // An attempt that an earlier test left open would hold a new installation back.
        jdbc.update("DELETE FROM oauth_state_nonce WHERE kind = 'GITHUB'");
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

        assertThat(state(connection)).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(recordedConnections.findInstallationWorkspaceId(next.id()).flatMap(workspaces::findById))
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

        assertThat(state(connection)).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(recordedConnections.findInstallationWorkspaceId(next.id())).isPresent();
    }

    @Test
    void shouldBindNoWorkspaceWhileAnAdminsDisconnectHolds() {
        var installation = installation();
        var connection = connectedByAPerson(installation);
        disconnect(connection);

        var reported = new InstallationData(
                installation.id(),
                installation.accountId(),
                installation.login(),
                GitHubAccountType.ORGANIZATION,
                null,
                List.of());
        assertThat(binding.report(reported, RepositorySelection.SELECTED).workspaceId())
                .as("a returned workspace starts a synchronization")
                .isNull();
        // A pending removal refuses the bind first. Without it, the state of the connection has to refuse it.
        releaseRemoval(connection);
        assertThatThrownBy(() -> connectionLifecycle.connectNew(
                        reload(connection), new Cause("INSTALL_BIND", "SYSTEM", null, null, null)))
                .as("an admin's disconnect that commits after the check of the row")
                .isInstanceOf(IllegalStateException.class);
        assertThat(state(connection)).isEqualTo(ConnectionState.DISCONNECTED);
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITHUB", "GITLAB"})
    void shouldLeaveTheWorkspaceToItsActiveConnectionWhenTheServerRestartsWithADisconnectedInstallation(
            IntegrationKind current) {
        var earlier = installation();
        var ended = connectedByAPerson(earlier);
        disconnect(ended);
        releaseRemoval(ended);
        var connected = current == IntegrationKind.GITHUB
                ? connect(workspace(ended), installation())
                : connectGitLab(workspace(ended));
        var before = workspace(ended);

        restart(new Installation(earlier.id(), earlier.accountId(), "renamed-" + earlier.accountId()));

        assertThat(state(connected)).isEqualTo(ConnectionState.ACTIVE);
        assertThat(state(ended)).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(workspace(ended))
                .extracting(Workspace::getAccountLogin, Workspace::getRepositorySelection)
                .containsExactly(before.getAccountLogin(), before.getRepositorySelection());
        assertThat(workspace(ended).getOrganizationId()).isNull();
    }

    @Test
    void shouldKeepTheCurrentInstallationWhenTheServerRestartsWithAnEarlierDisconnectedOne() {
        var earlier = installation();
        restart(earlier);
        var disconnected = connection(earlier);
        disconnect(disconnected);
        releaseRemoval(disconnected);
        var current = installation();
        var connected = connect(workspace(disconnected), current);

        restart(earlier, current);

        assertThat(state(connected)).isEqualTo(ConnectionState.ACTIVE);
        assertThat(state(disconnected)).isEqualTo(ConnectionState.DISCONNECTED);
    }

    @Test
    void shouldLeaveTheWorkspaceUnchangedWhenGitHubReportsOnADisconnectedInstallation() {
        var installation = installation();
        var connection = connectedByAPerson(installation);
        disconnect(connection);
        var before = workspace(connection);

        binding.reportSuspension(installation.id(), true);
        transactions.executeWithoutResult(status -> binding.reportSelection(
                new InstallationData(
                        installation.id(),
                        installation.accountId(),
                        installation.login(),
                        GitHubAccountType.ORGANIZATION,
                        null,
                        List.of()),
                "selected"));
        lifecycle.handleAccountRename(
                installation.id(), installation.login(), "renamed-" + installation.accountId(), Instant.now());

        assertThat(workspace(connection))
                .extracting(Workspace::getStatus, Workspace::getRepositorySelection, Workspace::getAccountLogin)
                .containsExactly(
                        Workspace.WorkspaceStatus.ACTIVE, before.getRepositorySelection(), before.getAccountLogin());
    }

    @Test
    void shouldKeepThePauseWhenGitHubSuspendsTheInstallationDuringTheServerStart() {
        var installation = installation();
        var connection = connectedByAPerson(installation);
        binding.reportSuspension(installation.id(), true);
        var appTokens = mock(GitHubAppTokenService.class);
        when(appTokens.isInstallationSuspended(installation.id())).thenReturn(true);

        restart(appTokens, installation);

        assertThat(workspace(connection).getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
    }

    @Test
    void shouldStayEndedAndActiveWhenGitHubUnsuspendsAnInstallationThatAnAdminDisconnected() {
        var installation = installation();
        var connection = connectedByAPerson(installation);
        binding.reportSuspension(installation.id(), true);
        disconnect(connection);

        binding.reportSuspension(installation.id(), false);

        assertThat(workspace(connection).getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(state(connection)).isEqualTo(ConnectionState.DISCONNECTED);
    }

    /** The disconnect also deletes the installation at GitHub, so GitHub never reports the end of the suspension. */
    @Test
    void shouldEndGitHubsPauseWhenAnAdminDisconnectsTheSuspendedInstallation() {
        var installation = installation();
        var connection = connectedByAPerson(installation);
        binding.reportSuspension(installation.id(), true);
        assertThat(workspace(connection).getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);

        disconnect(connection);

        assertThat(workspace(connection).getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    void shouldKeepAnAdminsPauseWhenTheSuspendedInstallationIsDisconnected() {
        var installation = installation();
        var connection = connectedByAPerson(installation);
        binding.reportSuspension(installation.id(), true);
        var paused = workspace(connection);
        paused.suspend();
        workspaces.saveAndFlush(paused);

        disconnect(connection);

        assertThat(workspace(connection))
                .extracting(Workspace::getStatus, Workspace::getSuspendedByProviderAt)
                .containsExactly(Workspace.WorkspaceStatus.SUSPENDED, null);
    }

    /**
     * An upgrade from a release that recorded no cause stores each pause as an admin's. GitHub's next report adds its own
     * pause, and only that one ends with the suspension.
     */
    @Test
    void shouldKeepAPauseWithoutARecordedCauseWhenGitHubEndsItsSuspension() {
        var installation = installation();
        var connection = connectedByAPerson(installation);
        binding.reportSuspension(installation.id(), true);
        var upgraded = workspace(connection);
        upgraded.suspend();
        upgraded.resumeByProvider();
        workspaces.saveAndFlush(upgraded);

        binding.reportSuspension(installation.id(), true);
        assertThat(workspace(connection).getSuspendedByProviderAt()).isNotNull();

        binding.reportSuspension(installation.id(), false);
        assertThat(workspace(connection))
                .extracting(Workspace::getStatus, Workspace::getSuspendedByProviderAt)
                .containsExactly(Workspace.WorkspaceStatus.SUSPENDED, null);
        assertThat(workspace(connection).getSuspendedByAdminAt()).isNotNull();
    }

    @Test
    void shouldEndGitHubsPauseAlsoWhenTheConnectionStoresNoSuspension() {
        var installation = installation();
        var connection = connectedByAPerson(installation);
        binding.reportSuspension(installation.id(), true);
        jdbc.update("UPDATE connection SET problems = '{}' WHERE id = ?", connection.getId());

        binding.reportSuspension(installation.id(), false);

        assertThat(workspace(connection).getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    void shouldKeepThePauseOfTheCurrentInstallationWhenGitHubReportsTheDisconnectedOneAsActive() {
        var earlier = installation();
        var disconnected = connectedByAPerson(earlier);
        disconnect(disconnected);
        var current = installation();
        connect(workspace(disconnected), current);
        binding.reportSuspension(current.id(), true);

        binding.reportSuspension(earlier.id(), false);
        assertThat(workspace(disconnected).getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);

        binding.reportSuspension(current.id(), false);
        assertThat(workspace(disconnected).getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    void shouldNotPauseTheWorkspaceForTheDisconnectedInstallationWhileGitLabIsActive() {
        var installation = installation();
        var ended = connectedByAPerson(installation);
        binding.reportSuspension(installation.id(), true);
        disconnect(ended);
        connectGitLab(workspace(ended));

        binding.reportSuspension(installation.id(), true);
        assertThat(workspace(ended).getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    /** {@code boundBefore}: the installation was once connected automatically, and the same bind arrives again. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefuseABindWhenAnAdminDisconnectsAfterTheCheck(boolean boundBefore) {
        var installation = installation();
        if (boundBefore) restart(installation);
        var connection = boundBefore ? connection(installation) : connectedByAPerson(installation);
        disconnect(connection);
        releaseRemoval(connection);

        assertThatThrownBy(() -> connect.withInstallation(
                        workspace(connection).getId(),
                        new GitHubAppConfig(installation.id(), 1L, null),
                        installation.login(),
                        "install-bind-" + installation.id()))
                .isInstanceOf(IllegalStateException.class);

        assertThat(state(connection)).isEqualTo(ConnectionState.DISCONNECTED);
    }

    @Test
    void shouldConnectTheNextInstallationWhenOneFails() {
        var failing = new Installation(newId(), newId(), "");
        var next = installation();

        restart(failing, next);

        assertThat(recordedConnections.findInstallationWorkspaceId(failing.id()))
                .isEmpty();
        assertThat(recordedConnections.findInstallationWorkspaceId(next.id())).isPresent();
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
                        connection.getWorkspaceId()))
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

        ConnectionFixtures.connect(connectionLifecycle, reload(connection));
        restart(installation);

        assertThat(state(connection)).isEqualTo(ConnectionState.ACTIVE);
    }

    @Test
    void shouldBindOnceWhenTheSameInstallationArrivesAgain() {
        var installation = installation();
        restart(installation);
        var bound = connection(installation);

        restart(installation);
        restart(installation);

        assertThat(states(workspace(bound))).containsExactly(ConnectionState.ACTIVE);
        assertThat(connection(installation).getLifecycleGeneration()).isEqualTo(bound.getLifecycleGeneration());
    }

    @Test
    void shouldBindOneConnectionWhenTwoServersStartTogether() throws Exception {
        var installation = installation();

        together(() -> restart(installation), () -> restart(installation));

        assertThat(states(workspace(connection(installation)))).containsExactly(ConnectionState.ACTIVE);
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
        when(appTokens.isAppConfigured()).thenReturn(true);
        ExchangeFilterFunction github = (request, _) -> Mono.just(ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(
                        request.url().getPath().endsWith("/installations")
                                ? installations
                                : "{\"id\":1,\"name\":\"Hephaestus\",\"slug\":\"hephaestus\"}")
                .build());
        new GitHubInstallationReconciler(appTokens, binding, accountWorkspaces, GitHubAppCallsFixture.over(github))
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
                    workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installation.id(), 1L, null)));
            return ConnectionFixtures.connect(connectionLifecycle, pending);
        }));
    }

    private Connection connectGitLab(Workspace workspace) {
        long groupId = newId();
        var gitLab = new Connection(
                workspace.getId(),
                IntegrationKind.GITLAB,
                new GitLabConfig("https://gitlab.example.com", groupId, null));
        ConnectionFixtures.reachState(gitLab, ConnectionState.ACTIVE);
        return connections.saveAndFlush(gitLab);
    }

    private void disconnect(Connection connection) {
        ConnectionFixtures.disconnect(
                connectionLifecycle,
                erasures,
                reload(connection),
                Cause.byAccount("DISCONNECT", "ADMIN", null, null, null),
                strategy);
    }

    private Workspace workspace(Connection connection) {
        return workspaces.findById(connection.getWorkspaceId()).orElseThrow();
    }

    /** An instance admin reviewed the removal at GitHub and released the installation. */
    private void releaseRemoval(Connection connection) {
        jdbc.update("""
                DELETE FROM provider_resource_operation WHERE id IN (
                    SELECT operation_id FROM provider_resource_operation_owner WHERE workspace_id = ? AND connection_id = ?)
                """, connection.getWorkspaceId(), connection.getId());
    }

    private Connection connection(Installation installation) {
        var workspace = recordedConnections
                .findInstallationWorkspaceId(installation.id())
                .flatMap(workspaces::findById)
                .orElseThrow();
        return connections
                .findByProviderAccount(workspace.getId(), IntegrationKind.GITHUB, Long.toString(installation.id()))
                .orElseThrow();
    }

    private Connection reload(Connection connection) {
        return connections
                .findByIdAndWorkspaceId(connection.getId(), connection.getWorkspaceId())
                .orElseThrow();
    }

    private @Nullable ConnectionState state(Connection connection) {
        return reload(connection).getState();
    }

    private List<ConnectionState> states(Workspace workspace) {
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
