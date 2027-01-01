package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectAttempt;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCompletion;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.oauth.OAuthStateProperties;
import de.tum.cit.aet.hephaestus.connections.connection.oauth.OAuthStateService;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppUserAuthorizationClient;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppUserAuthorizationClient.UserInstallation;
import de.tum.cit.aet.hephaestus.connections.integrations.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.integrations.github.credential.GitHubAppTokenService.AppInstallation;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.AccountWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Under {@code SELF_SERVICE}, an installation that GitHub reports while a person connects a workspace waits for that
 * person. The attempt ends with their callback, or by its age, and then the scheduled pass decides.
 */
class GitHubPendingInstallationJobIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final long INSTALLER = 4242L;

    @Autowired
    private OAuthStateService states;

    @Autowired
    private OAuthStateProperties stateProperties;

    @Autowired
    private ConnectionCompletion callbacks;

    @Autowired
    private GitHubAppTokenService configuredApp;

    @Autowired
    private GitHubInstallationBinding binding;

    @Autowired
    private GitHubInstallations gate;

    @Autowired
    private GitHubInstallationRepository requests;

    @Autowired
    private RecordedConnections recordedConnections;

    @Autowired
    private StoredConnectionQuery storedConnections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private Workspaces workspaceSummaries;

    @Autowired
    private WorkspaceMemberships memberships;

    @Autowired
    private AccountWorkspaces accountWorkspaces;

    @Autowired
    private WorkspaceSummaryQuery summaries;

    @Autowired
    private AccountIdentityQuery accountIdentities;

    @Autowired
    private GitProviderRegistry providers;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    /** What GitHub answers when the pass or the setup page reads the installation. */
    private final GitHubAppTokenService github = mock(GitHubAppTokenService.class);

    private long installationId;
    private long accountId;
    private String login = "";

    @BeforeEach
    void setUp() {
        ensureGitHubProvider();
        installationId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        accountId = ThreadLocalRandom.current().nextLong(1_000_000, Integer.MAX_VALUE);
        login = "waiting-" + accountId;
    }

    @Test
    void shouldLeaveOnlyThePersonsWorkspaceWhenTheWebhookArrivesBeforeTheirCallback() {
        Workspace workspace = workspace(login);
        String state = states.issue(workspace.getId(), IntegrationKind.GITHUB, ownerOf(workspace))
                .value();

        reported();
        assertWaits();
        // The callback consumes the state before it reads GitHub and stores the connection.
        ConnectAttempt attempt = states.consume(state);
        reported();
        assertWaits();
        connected(attempt);

        assertOnlyWorkspace(workspace);
    }

    @Test
    void shouldLeaveOnlyThePersonsWorkspaceWhenTheWebhookArrivesAfterTheirCallback() {
        Workspace workspace = workspace(login);

        connected(states.consume(states.issue(workspace.getId(), IntegrationKind.GITHUB, ownerOf(workspace))
                .value()));
        reported();

        assertOnlyWorkspace(workspace);
    }

    @Test
    void shouldLeaveOnlyThePersonsWorkspaceWhenTheWebhookAndTheirCallbackRunTogether() throws Exception {
        Workspace workspace = workspace(login);
        ConnectAttempt attempt =
                states.consume(states.issue(workspace.getId(), IntegrationKind.GITHUB, ownerOf(workspace))
                        .value());

        together(() -> connected(attempt), this::reported);

        assertOnlyWorkspace(workspace);
    }

    @Test
    void shouldCreateTheWorkspaceAtOnceWhenThePersonConnectsAnotherProvider() {
        Workspace elsewhere = workspace("elsewhere-" + accountId);
        states.issue(elsewhere.getId(), IntegrationKind.SLACK, ownerOf(elsewhere));

        reported();

        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .isPresent();
    }

    @UnboundEntryPoint
    @Test
    void shouldDoNothingWhileAnAttemptIsOpen() {
        Workspace elsewhere = attemptElsewhere();
        reported();

        pass().decidePending();
        assertWaits();
        // A callback at the end of the state's life still has time to store its connection.
        issuedBefore(elsewhere, stateProperties.ttl().plusMinutes(1));
        pass().decidePending();

        assertWaits();
        verify(github, never()).installation(anyLong());
    }

    @UnboundEntryPoint
    @Test
    void shouldCreateOneWorkspaceAfterTheAttemptEndedWithoutACallback() {
        Workspace elsewhere = attemptElsewhere();
        reported();
        ended(elsewhere);
        gitHubHasTheInstallation();

        pass().decidePending();
        pass().decidePending();

        assertCreatedOnce();
    }

    @UnboundEntryPoint
    @Test
    void shouldCreateOneWorkspaceWhenTwoServersRunThePassTogether() throws Exception {
        Workspace elsewhere = attemptElsewhere();
        reported();
        ended(elsewhere);
        var bothRead = new CyclicBarrier(2);
        when(github.installation(installationId)).thenAnswer(call -> {
            bothRead.await(30, TimeUnit.SECONDS);
            return installation();
        });

        together(() -> pass().decidePending(), () -> pass().decidePending());

        assertCreatedOnce();
    }

    @UnboundEntryPoint
    @Test
    void shouldWaitAgainWhenAPersonStartsToConnectWhileThePassReadsGitHub() {
        Workspace elsewhere = attemptElsewhere();
        reported();
        ended(elsewhere);
        when(github.installation(installationId)).thenAnswer(call -> {
            states.issue(elsewhere.getId(), IntegrationKind.GITHUB, ownerOf(elsewhere));
            return installation();
        });

        pass().decidePending();

        assertWaits();
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepTheRequestWhenGitHubNoLongerHasTheInstallation() {
        Workspace elsewhere = attemptElsewhere();
        reported();
        ended(elsewhere);
        when(github.installation(installationId)).thenThrow(new InstallationNotFoundException(installationId));

        pass().decidePending();

        assertWaits();
    }

    @UnboundEntryPoint
    @Test
    void shouldCreateNoWorkspaceWhenTheUninstallArrivesWhileThePassReadsGitHub() {
        Workspace elsewhere = attemptElsewhere();
        reported();
        ended(elsewhere);
        when(github.installation(installationId)).thenAnswer(call -> {
            binding.end(installationId);
            return installation();
        });

        pass().decidePending();

        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .isEmpty();
        assertThat(requests.findStatus(installationId)).isEmpty();
    }

    @UnboundEntryPoint
    @Test
    void shouldLeaveADeclinedInstallationDeclined() {
        Workspace elsewhere = attemptElsewhere();
        reported();
        ended(elsewhere);
        declined();

        pass().decidePending();

        assertDeclined();
        verify(github, never()).installation(anyLong());
    }

    @UnboundEntryPoint
    @Test
    void shouldLeaveAnInstallationDeclinedThatAnAdminDeclinesWhileThePassReadsGitHub() {
        Workspace elsewhere = attemptElsewhere();
        reported();
        ended(elsewhere);
        when(github.installation(installationId)).thenAnswer(call -> {
            declined();
            return installation();
        });

        pass().decidePending();

        assertDeclined();
    }

    @UnboundEntryPoint
    @Test
    void shouldLeaveTheInstallationToTheAdminWhoDisconnectedItsWorkspace() {
        long earlier = installationId - 1;
        Workspace workspace = workspace(login);
        Connection connection =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(earlier, null));
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connections.save(connection);
        transactions.executeWithoutResult(
                status -> requests.recordBound(earlier, accountId, "ORGANIZATION", workspace.getId()));
        reported();
        assertWaits();

        pass().decidePending();

        assertWaits();
        verify(github, never()).installation(anyLong());
    }

    @Test
    void shouldTellTheInstallerThatTheWorkspaceFollowsWhileAnAttemptIsOpen() {
        attemptElsewhere();
        reported();
        gitHubHasTheInstallation();
        Account installer = persistAccount("Installer");
        Identity link = new Identity();
        link.setAccount(installer);
        link.setProviderId(Objects.requireNonNull(ensureGitHubProvider().getId()));
        link.setProviderUserKey(Long.toString(INSTALLER));
        identities.saveAndFlush(link);

        assertThat(setupPage()
                        .claim(installationId, "code-1", null, Objects.requireNonNull(installer.getId()))
                        .outcome())
                .isEqualTo(GitHubInstallationClaimDTO.Outcome.SETTING_UP);
    }

    private GitHubPendingInstallationJob pass() {
        return new GitHubPendingInstallationJob(
                requests, gate, new GitHubInstallationReader(github), binding, transactionManager);
    }

    /** GitHub confirms that the installer can access the installation. */
    private GitHubInstallationClaimService setupPage() {
        var userAuthorization = mock(GitHubAppUserAuthorizationClient.class);
        when(userAuthorization.isConfigured()).thenReturn(true);
        when(userAuthorization.exchangeCode("code-1")).thenReturn("ghu_user");
        when(userAuthorization.findAccessibleInstallation("ghu_user", installationId))
                .thenReturn(Optional.of(new UserInstallation(
                        installationId, "Organization", new UserInstallation.Account(accountId, login))));
        when(userAuthorization.userId("ghu_user")).thenReturn(INSTALLER);
        return new GitHubInstallationClaimService(
                userAuthorization,
                accountIdentities,
                providers,
                new GitHubInstallationReader(github),
                gate,
                binding,
                storedConnections,
                workspaceSummaries,
                memberships,
                accountWorkspaces,
                new GitHubInstallationConnect(summaries, workspaceSummaries, callbacks, configuredApp),
                transactionManager);
    }

    private Workspace workspace(String name) {
        User owner = persistUser("owner-" + name);
        // A state counts only while its account is active, so the owner has signed in.
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, owner);
        return createWorkspace(name, name, name, AccountType.ORG, owner);
    }

    /** A person connects a workspace of theirs that has nothing to do with the installation. */
    private Workspace attemptElsewhere() {
        Workspace elsewhere = workspace("elsewhere-" + accountId);
        states.issue(elsewhere.getId(), IntegrationKind.GITHUB, ownerOf(elsewhere));
        return elsewhere;
    }

    private void ended(Workspace attempting) {
        issuedBefore(attempting, stateProperties.ttl().plusMinutes(3));
    }

    private void issuedBefore(Workspace attempting, Duration age) {
        assertThat(jdbc.update(
                        "UPDATE oauth_state_nonce SET issued_at = now() - make_interval(secs => ?) WHERE workspace_id = ?",
                        (double) age.toSeconds(),
                        attempting.getId()))
                .isEqualTo(1);
    }

    /** The {@code installation.created} webhook. */
    private void reported() {
        binding.report(data());
    }

    private void connected(ConnectAttempt attempt) {
        callbacks.completeFirstConnection(attempt, new VerifiedInstallation(data()).completed(configuredApp.appId()));
    }

    private InstallationData data() {
        return new InstallationData(
                installationId, accountId, login, GitHubAccountType.ORGANIZATION, null, List.of(), null);
    }

    private void gitHubHasTheInstallation() {
        when(github.installation(installationId)).thenReturn(installation());
    }

    private AppInstallation installation() {
        return new AppInstallation(
                installationId, "Organization", new AppInstallation.Account(accountId, login, null), null, null);
    }

    private void declined() {
        assertThat(jdbc.update(
                        "UPDATE github.installation SET status = 'DECLINED', decided_at = now() WHERE installation_id = ?",
                        installationId))
                .isEqualTo(1);
    }

    private void assertDeclined() {
        assertThat(requests.findStatus(installationId)).contains(GitHubInstallationStatus.DECLINED);
        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .isEmpty();
    }

    private void assertWaits() {
        assertThat(requests.findStatus(installationId)).contains(GitHubInstallationStatus.PENDING);
        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .isEmpty();
    }

    private void assertOnlyWorkspace(Workspace workspace) {
        assertThat(recordedConnections
                        .findInstallationWorkspaceId(installationId)
                        .flatMap(workspaces::findById))
                .map(Workspace::getId)
                .contains(workspace.getId());
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(login))
                .extracting(Workspace::getId)
                .containsExactly(workspace.getId());
        assertThat(requests.findStatus(installationId)).contains(GitHubInstallationStatus.ADOPTED);
        assertActivatedOnce(workspace);
    }

    private void assertCreatedOnce() {
        assertOnlyWorkspace(recordedConnections
                .findInstallationWorkspaceId(installationId)
                .flatMap(workspaces::findById)
                .orElseThrow());
    }

    /** Each activation starts one first sync. */
    private void assertActivatedOnce(Workspace workspace) {
        assertThat(events.of(
                        ConnectionLifecycleEvent.Activated.class,
                        ConnectionLifecycleEvent.Activated::workspaceId,
                        workspace.getId()))
                .hasSize(1);
    }

    private static void together(Runnable... tasks) throws Exception {
        var start = new CyclicBarrier(tasks.length);
        try (var threads = Executors.newFixedThreadPool(tasks.length)) {
            List<Future<Void>> runs = new ArrayList<>();
            for (Runnable task : tasks) {
                Callable<Void> run = () -> {
                    start.await(30, TimeUnit.SECONDS);
                    task.run();
                    return null;
                };
                runs.add(threads.submit(run));
            }
            for (Future<Void> run : runs) run.get();
        }
    }
}
