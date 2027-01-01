package de.tum.cit.aet.hephaestus.connections.connection.oauth;

import static de.tum.cit.aet.hephaestus.work.integrations.github.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.OAuthBrowserBinding;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppUserAuthorizationClient;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppUserAuthorizationClient.UserInstallation;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.integrations.github.credential.GitHubAppTokenService.AppInstallation;
import de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubAccountType;
import de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubInstallationBinding;
import de.tum.cit.aet.hephaestus.connections.integrations.github.installation.InstallationData;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.github.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.UriBuilder;

@TestPropertySource(properties = "hephaestus.workspace.creation-policy=ADMIN_ONLY")
class GitHubOAuthCallbackIntegrationTest extends AbstractWorkspaceIntegrationTest {

    /** A spy, because the server's start matches the bean to GitHub's declaration. */
    @MockitoSpyBean
    private GitHubAppTokenService appTokens;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private OAuthStateService oauthStateService;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private IdentityRepository identityLinks;

    @Autowired
    private GitHubAppUserAuthorizationClient userAuthorization;

    @Autowired
    private RecordedConnections recordedConnections;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private OrganizationService organizations;

    @Autowired
    private GitHubInstallationBinding binding;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private long installationId;
    private long organization;
    private String login = "";

    @BeforeEach
    void setUp() {
        installationId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        organization = ThreadLocalRandom.current().nextLong(1_000_000, Integer.MAX_VALUE);
        login = "acme-" + organization;
    }

    @AfterEach
    void tearDown() {
        reset(userAuthorization);
    }

    @Test
    void shouldConnectAnInstallationTheAdministratorOwns() {
        User admin = accountHolder("owner");
        Workspace workspace = workspaceOwnedBy(admin, "Acme");
        givenOwnedByTheAuthorizingPerson();

        URI location = browserCallback(
                state(workspace, admin),
                uri -> uri.queryParam("code", "code-1")
                        .queryParam("installation_id", installationId)
                        .queryParam("setup_action", "install"));

        assertThat(location)
                .hasPath("/integrations")
                .hasParameter("status", "success")
                .hasParameter("kind", "GITHUB")
                .hasParameter("workspaceSlug", workspace.getWorkspaceSlug());
        Connection connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        assertThat(connection.getProviderAccountId()).isEqualTo(Long.toString(installationId));
        assertThat(connection.getDisplayName()).isEqualTo(login);
        assertThat(connection.getConfig()).isEqualTo(new GitHubAppConfig(installationId, 1L, null));
        assertThat(connection.getCredentialsEncrypted()).isNull();
        var connected = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(location).hasParameter("connectionId", connection.getId().toString());
        assertThat(Objects.requireNonNull(connection.getRoot()).path()).isEqualTo(login);
        assertThat(WorkspaceTestFixtures.organizationOf(connected)).isNull();
        assertThat(connected.getAccountLogin()).isEqualTo(workspace.getAccountLogin());
        assertThat(WorkspaceTestFixtures.selectionOf(connected.getId()))
                .as("GitHub keeps the choice")
                .isNull();
        assertThat(recordedWorkspace()).containsExactly(workspace.getId());
    }

    /** The proof of the earlier grant does not count anymore, so its readers go in the same transaction. */
    @Test
    void shouldEndTheProofOfARepositoryWhenThePersonCompletesTheSameInstallationAgain() {
        User admin = accountHolder("again");
        Workspace workspace = workspaceOwnedBy(admin, "Acme");
        givenOwnedByTheAuthorizingPerson();
        assertThat(installed(state(workspace, admin), installationId)).hasParameter("status", "success");
        long monitor = Objects.requireNonNull(
                monitors.saveAndFlush(connectedRepository(workspace, login + "/private", organization))
                        .getId());
        jdbc.update("""
                UPDATE github.connected_repository SET visibility_class = 'RESTRICTED', proof_state = 'PROVEN',
                    proof_reason = 'READERS_LISTED', readers_synced_at = now(), %s
                WHERE id = ?
                """.formatted(WorkspaceTestFixtures.WITH_CURRENT_ACCESS), monitor);
        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspace.getId(),
                bound -> bound.update(
                        """
                        INSERT INTO github.repository_access(workspace_id, connected_repository_id, provider_id, reader_native_id)
                        VALUES (?, ?, ?, 7)
                        """, workspace.getId(), monitor, ensureGitHubProvider().getId()));

        assertThat(installed(state(workspace, admin), installationId)).hasParameter("status", "success");
        assertThat(jdbc.queryForObject(
                        "SELECT visibility_class || ' ' || proof_reason FROM github.repository_proof WHERE monitor_id = ?",
                        String.class,
                        monitor))
                .isEqualTo("UNPROVEN AWAITING_READERS");
        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspace.getId(),
                bound -> assertThat(bound.queryForList(
                                "SELECT reader_native_id FROM github.repository_access WHERE connected_repository_id = ?",
                                Long.class,
                                monitor))
                        .isEmpty());
    }

    @Test
    void shouldLeaveThePersonsWorkspaceTheOnlyOneWhenTheWebhookFollowsTheCallback() {
        User admin = accountHolder("callback-first");
        Workspace workspace = workspaceOwnedBy(admin, "Acme");
        givenOwnedByTheAuthorizingPerson();
        browserCallback(
                state(workspace, admin),
                uri -> uri.queryParam("code", "code-1")
                        .queryParam("installation_id", installationId)
                        .queryParam("setup_action", "install"));

        var reported = binding.report(new InstallationData(
                installationId, organization, login, GitHubAccountType.ORGANIZATION, null, List.of(), null));

        assertThat(reported.workspaceId()).isEqualTo(workspace.getId());
        assertThat(workspaceRepository.findAllByAccountLoginIgnoreCase(login)).isEmpty();
        assertThat(recordedWorkspace()).containsExactly(workspace.getId());
    }

    @Test
    void shouldConnectWithoutTheOrganizationWhenAnotherWorkspaceBindsIt() {
        Workspace other = workspaceOwnedBy(accountHolder("binds-organization"), "Other");
        bindOrganization(other);
        User admin = accountHolder("second-workspace");
        Workspace workspace = workspaceOwnedBy(admin, "Second");
        givenOwnedByTheAuthorizingPerson();

        URI location = browserCallback(
                state(workspace, admin),
                uri -> uri.queryParam("code", "code-1")
                        .queryParam("installation_id", installationId)
                        .queryParam("setup_action", "install"));

        assertThat(location).hasParameter("status", "success");
        assertThat(WorkspaceTestFixtures.organizationOf(
                        workspaceRepository.findById(workspace.getId()).orElseThrow()))
                .isNull();
        assertThat(WorkspaceTestFixtures.organizationOf(
                        workspaceRepository.findById(other.getId()).orElseThrow()))
                .isEqualTo(organizationId());
    }

    @Test
    void shouldNotConnectWhenTheCallbackArrivesInABrowserThatDidNotStartTheFlow() {
        User admin = accountHolder("other-browser");
        Workspace workspace = workspaceOwnedBy(admin, "Acme");
        givenOwnedByTheAuthorizingPerson();

        URI location = browserCallback(uri -> uri.queryParam("state", state(workspace, admin))
                .queryParam("code", "code-1")
                .queryParam("installation_id", installationId)
                .queryParam("setup_action", "install"));

        assertThat(location).hasParameter("reason", "browser_unconfirmed");
        assertThat(connectionRepository.findActive(workspace.getId(), IntegrationKind.GITHUB))
                .isEmpty();
    }

    @Test
    void shouldNotConnectAnInstallationIdThatArrivesWithoutAnAuthorization() {
        User admin = accountHolder("forger");
        Workspace workspace = workspaceOwnedBy(admin, "Forger");

        URI location = browserCallback(
                state(workspace, admin),
                uri -> uri.queryParam("installation_id", installationId).queryParam("setup_action", "install"));

        assertThat(location).hasPath("/integrations").hasParameter("status", "error");
        assertThat(connectionRepository.findActive(workspace.getId(), IntegrationKind.GITHUB))
                .isEmpty();
        verifyNoInteractions(userAuthorization);
    }

    @Test
    void shouldNotConnectAnInstallationTheAdministratorCannotAccess() {
        User admin = accountHolder("outsider");
        Workspace workspace = workspaceOwnedBy(admin, "Outsider");
        when(userAuthorization.exchangeCode("code-1")).thenReturn("ghu_user");
        when(userAuthorization.findAccessibleInstallation("ghu_user", installationId))
                .thenReturn(Optional.empty());

        ProblemDetail problem = jsonCallback(workspace, admin, 400);

        assertThat(problem.getDetail()).isEqualTo("Your GitHub account cannot access this installation of the app.");
        assertThat(problem.getProperties()).containsEntry("callbackError", "no_access");
        assertThat(connectionRepository.findActive(workspace.getId(), IntegrationKind.GITHUB))
                .isEmpty();
    }

    /** The refusal comes after the workspace took the organization, so it shows that nothing of the completion stays. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefuseAnInstallationThatAnotherWorkspaceHolds(boolean holderBindsTheOrganization) {
        Workspace holder = workspaceOwnedBy(accountHolder("holder"), "Holder");
        if (holderBindsTheOrganization) bindOrganization(holder);
        Connection held = connectInstallation(holder, ConnectionState.ACTIVE);
        User stranger = accountHolder("stranger");
        Workspace target = workspaceOwnedBy(stranger, "Target");
        givenOwnedByTheAuthorizingPerson();

        ProblemDetail problem = jsonCallback(target, stranger, 409);

        assertThat(problem.getDetail())
                .isEqualTo("This GitHub App installation is already connected to another workspace in"
                        + " Hephaestus. Disconnect GitHub there first, or ask an instance admin.");
        assertThat(problem.getProperties()).containsEntry("callbackError", "connected_elsewhere");
        assertThat(connectionRepository.findActive(target.getId(), IntegrationKind.GITHUB))
                .isEmpty();
        assertThat(connectionRepository.findById(held.getId()).orElseThrow().getState())
                .isEqualTo(ConnectionState.ACTIVE);
        var refused = workspaceRepository.findById(target.getId()).orElseThrow();
        assertThat(WorkspaceTestFixtures.organizationOf(refused)).isNull();
        assertThat(refused.getAccountLogin()).isEqualTo(target.getAccountLogin());
        assertThat(recordedWorkspace()).isEmpty();
        assertThat(recordedConnections
                        .findInstallationWorkspaceId(installationId)
                        .flatMap(workspaceRepository::findById))
                .map(Workspace::getId)
                .contains(holder.getId());
    }

    @Test
    void shouldConnectTwoVerifiedInstallationsWithoutChangingTheFirstOrTheRoster() {
        User admin = accountHolder("multiple-installations");
        Workspace workspace = workspaceOwnedBy(admin, "Two accounts");
        givenOwnedByTheAuthorizingPerson();
        var firstLanding = installed(state(workspace, admin), installationId);
        var first = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        assertThat(firstLanding).hasParameter("connectionId", first.getId().toString());
        long firstAccount = organization;
        installationId++;
        organization++;
        login = "other-" + organization;
        givenOwnedByTheAuthorizingPerson();

        var secondLanding = installed(state(workspace, admin), installationId);

        var active = connectionRepository.findByWorkspaceIdAndStateAndKindIn(
                workspace.getId(), ConnectionState.ACTIVE, List.of(IntegrationKind.GITHUB));
        assertThat(active)
                .extracting(row -> Objects.requireNonNull(row.getRoot()).nativeId())
                .containsExactlyInAnyOrder(firstAccount, organization);
        assertThat(active).extracting(Connection::fencingToken).contains(first.fencingToken());
        assertThat(active)
                .filteredOn(row -> !row.getId().equals(first.getId()))
                .singleElement()
                .satisfies(second -> assertThat(secondLanding)
                        .hasParameter("status", "success")
                        .hasParameter("connectionId", second.getId().toString()));
        assertThat(connectionRepository.findActive(workspace.getId(), IntegrationKind.GITHUB))
                .isEmpty();
        var unchanged = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(unchanged.getAccountLogin()).isEqualTo(workspace.getAccountLogin());
        assertThat(WorkspaceTestFixtures.organizationOf(unchanged)).isNull();
    }

    @Test
    void shouldRefuseAnUnconfirmedAccountWithoutDeletingOrFencingItsUnadoptedResource() {
        User admin = accountHolder("different-installation");
        Workspace workspace = workspaceOwnedBy(admin, "Existing installation");
        Connection first = connectInstallation(workspace, ConnectionState.ACTIVE);
        long firstId = installationId;
        installationId++;
        givenOwnedByTheAuthorizingPerson();
        ProblemDetail refused = jsonCallback(workspace, admin, 400);
        assertThat(refused.getProperties()).containsEntry("callbackError", "other_account");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_resource_operation WHERE kind = 'GITHUB' AND resource_id = ?",
                        Long.class,
                        Long.toString(installationId)))
                .isZero();
        assertThat(((GitHubAppConfig) connectionRepository
                                .findById(first.getId())
                                .orElseThrow()
                                .getConfig())
                        .installationId())
                .isEqualTo(firstId);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefuseAnotherAccountInAWorkspaceThatWasConnectedBefore(boolean accountIdRecorded) {
        User admin = accountHolder("another-account");
        Workspace workspace = workspaceOwnedBy(admin, "Acme");
        Connection earlier = connectInstallation(workspace, ConnectionState.DISCONNECTED);
        if (accountIdRecorded) recordAccountOf(workspace);
        installationId++;
        organization++;
        // With a stored ID, the other account has the login that the account of the workspace had.
        login = accountIdRecorded ? Objects.requireNonNull(workspace.getAccountLogin()) : "other-" + organization;
        givenOwnedByTheAuthorizingPerson();

        ProblemDetail problem = jsonCallback(workspace, admin, 400);

        assertThat(problem.getProperties()).containsEntry("callbackError", "other_account");
        assertThat(problem.getDetail()).contains(workspace.getAccountLogin(), login);
        var unchanged = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(unchanged.getAccountLogin()).isEqualTo(workspace.getAccountLogin());
        assertThat(WorkspaceTestFixtures.organizationOf(unchanged)).isNull();
        assertThat(connectionRepository.findByWorkspaceId(workspace.getId()))
                .singleElement()
                .satisfies(connection -> {
                    assertThat(connection.getId()).isEqualTo(earlier.getId());
                    assertThat(connection.getState()).isEqualTo(ConnectionState.DISCONNECTED);
                });
        assertThat(recordedWorkspace()).isEmpty();
    }

    @Test
    void shouldConnectBothAccountsWhenTwoAdminsConnectAtTheSameTime() throws Exception {
        User admin = accountHolder("first-of-two");
        User other = accountHolder("second-of-two");
        Workspace workspace = workspaceOwnedBy(admin, "Acme");
        ensureMembership(workspace, other, Membership.WorkspaceRole.ADMIN);
        givenOwnedByTheAuthorizingPerson();
        long firstInstallation = installationId;
        String firstState = state(workspace, admin);
        installationId++;
        organization++;
        login = "other-" + organization;
        givenOwnedByTheAuthorizingPerson();
        long secondInstallation = installationId;
        String secondState = state(workspace, other);
        var verified = new CountDownLatch(2);
        var held = new CountDownLatch(1);
        when(userAuthorization.ownsOrganization(eq("ghu_user"), anyString())).thenAnswer(call -> {
            verified.countDown();
            return held.await(30, TimeUnit.SECONDS);
        });

        List<URI> landings;
        try (ExecutorService people = Executors.newFixedThreadPool(2)) {
            var first = CompletableFuture.supplyAsync(() -> installed(firstState, firstInstallation), people);
            var second = CompletableFuture.supplyAsync(() -> installed(secondState, secondInstallation), people);
            try {
                assertThat(verified.await(30, TimeUnit.SECONDS)).isTrue();
                // Both wait for the workspace, so whatever they compared before that is the same for both.
                transactions.executeWithoutResult(status -> {
                    jdbc.queryForList("SELECT id FROM workspace WHERE id = ? FOR UPDATE", workspace.getId());
                    Integer holder = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                    held.countDown();
                    await().atMost(Duration.ofSeconds(30))
                            .pollInSameThread()
                            .until(() -> Objects.equals(2, sessionsWaitingFor(holder)));
                });
            } finally {
                held.countDown();
            }
            landings = List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));
        }

        assertThat(landings)
                .allSatisfy(landing ->
                        assertThat(landing).hasParameter("status", "success").hasParameter("connectionId"));
        assertThat(landings).doesNotHaveDuplicates();
        assertThat(workspaceRepository.findById(workspace.getId()).orElseThrow().getAccountLogin())
                .isEqualTo(workspace.getAccountLogin());
        assertThat(connectionRepository.findByWorkspaceId(workspace.getId()))
                .extracting(Connection::getProviderAccountId)
                .containsExactlyInAnyOrder(Long.toString(firstInstallation), Long.toString(secondInstallation));
    }

    @Test
    void shouldFollowTheAccountToItsNewLoginWhenTheAppIsInstalledAgain() {
        User admin = accountHolder("renamed-account");
        Workspace workspace = workspaceOwnedBy(admin, "Acme");
        connectInstallation(workspace, ConnectionState.DISCONNECTED);
        recordAccountOf(workspace);
        installationId++;
        login = "renamed-" + organization;
        givenOwnedByTheAuthorizingPerson();

        URI location = browserCallback(
                state(workspace, admin),
                uri -> uri.queryParam("code", "code-1")
                        .queryParam("installation_id", installationId)
                        .queryParam("setup_action", "install"));

        assertThat(location).hasParameter("status", "success");
        var active = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        assertThat(Objects.requireNonNull(active.getRoot()).path()).isEqualTo(login);
        assertThat(recordedWorkspace()).containsExactly(workspace.getId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldFindTheAccountByTheIdThatItsTokenConnectionStored(boolean newerConnectionWithoutId) {
        User admin = accountHolder("token-before");
        Workspace workspace = workspaceOwnedBy(admin, "Acme");
        Connection token =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubPatConfig(null, organization));
        ConnectionFixtures.reachState(token, ConnectionState.DISCONNECTED);
        connectionRepository.save(token);
        if (newerConnectionWithoutId) {
            connectInstallation(workspace, ConnectionState.DISCONNECTED);
            installationId++;
        }
        givenOwnedByTheAuthorizingPerson();

        URI location = browserCallback(
                state(workspace, admin),
                uri -> uri.queryParam("code", "code-1")
                        .queryParam("installation_id", installationId)
                        .queryParam("setup_action", "install"));

        assertThat(login).isNotEqualTo(workspace.getAccountLogin());
        assertThat(location).hasParameter("status", "success");
    }

    @Test
    void shouldRejectTheSameLoginWhenNoConnectionStoredItsId() {
        User admin = accountHolder("no-account-id");
        Workspace workspace = workspaceOwnedBy(admin, "Acme");
        connectInstallation(workspace, ConnectionState.DISCONNECTED);
        installationId++;
        login = Objects.requireNonNull(workspace.getAccountLogin()).toUpperCase(Locale.ROOT);
        givenOwnedByTheAuthorizingPerson();

        URI location = browserCallback(
                state(workspace, admin),
                uri -> uri.queryParam("code", "code-1")
                        .queryParam("installation_id", installationId)
                        .queryParam("setup_action", "install"));

        assertThat(location).hasParameter("reason", "other_account");
    }

    @Test
    void shouldSendSomeoneWhoInstalledFromGitHubToTheSetupPageWithoutConnectingAnything() {
        URI location = browserCallback(uri -> uri.queryParam("code", "code-1")
                .queryParam("installation_id", installationId)
                .queryParam("setup_action", "install"));

        assertThat(location)
                .hasPath("/github/installations/" + installationId + "/setup")
                .hasParameter("code", "code-1");
        verifyNoInteractions(userAuthorization);
    }

    @Test
    void shouldSendSomeoneWhoUpdatedAnInstallationOnGitHubHome() {
        URI location = browserCallback(uri -> uri.queryParam("code", "code-1")
                .queryParam("installation_id", installationId)
                .queryParam("setup_action", "update"));

        assertThat(location).hasPath("/").hasNoParameters();
        verifyNoInteractions(userAuthorization);
    }

    @Test
    void shouldResolveAnInstallationToTheWorkspaceThatHoldsItOverOneThatDisconnectedIt() {
        Workspace disconnected = workspaceOwnedBy(accountHolder("former"), "Former");
        connectInstallation(disconnected, ConnectionState.DISCONNECTED);

        assertThat(recordedConnections
                        .findInstallationWorkspaceId(installationId)
                        .flatMap(workspaceRepository::findById))
                .map(Workspace::getId)
                .contains(disconnected.getId());

        Workspace holder = workspaceOwnedBy(accountHolder("current"), "Current");
        connectInstallation(holder, ConnectionState.ACTIVE);

        assertThat(recordedConnections
                        .findInstallationWorkspaceId(installationId)
                        .flatMap(workspaceRepository::findById))
                .map(Workspace::getId)
                .contains(holder.getId());
    }

    private void givenOwnedByTheAuthorizingPerson() {
        when(userAuthorization.exchangeCode("code-1")).thenReturn("ghu_user");
        when(userAuthorization.findAccessibleInstallation("ghu_user", installationId))
                .thenReturn(Optional.of(new UserInstallation(
                        installationId, "Organization", new UserInstallation.Account(organization, login))));
        when(userAuthorization.ownsOrganization("ghu_user", login)).thenReturn(true);
        doReturn(new AppInstallation(
                        installationId,
                        "Organization",
                        new AppInstallation.Account(organization, login, null),
                        null,
                        null))
                .when(appTokens)
                .installation(installationId);
    }

    private URI installed(String state, long installation) {
        return browserCallback(
                state,
                uri -> uri.queryParam("code", "code-1")
                        .queryParam("installation_id", installation)
                        .queryParam("setup_action", "install"));
    }

    /** The sessions that wait for {@code holder}, also behind another one that waits for it. */
    private @Nullable Integer sessionsWaitingFor(@Nullable Integer holder) {
        // The statistics view keeps the sessions of its first read in a transaction, and the waiter can open a new one.
        jdbc.execute("SELECT pg_stat_clear_snapshot()");
        return jdbc.queryForObject("""
                WITH direct AS (SELECT pid FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))
                SELECT count(*) FROM pg_stat_activity
                WHERE pid IN (SELECT pid FROM direct)
                   OR pg_blocking_pids(pid) && ARRAY(SELECT pid FROM direct)
                """, Integer.class, holder);
    }

    /** What a bound installation leaves after its disconnect. */
    private void recordAccountOf(Workspace workspace) {
        jdbc.update(
                "INSERT INTO github.installation(installation_id, account_id, account_type, status, received_at, workspace_id)"
                        + " VALUES (?, ?, 'ORGANIZATION', 'ADOPTED', now(), ?)",
                installationId,
                organization,
                workspace.getId());
    }

    private void bindOrganization(Workspace workspace) {
        workspaceRepository.saveAndFlush(workspace);
        WorkspaceTestFixtures.linkOrganization(
                workspace,
                organizations
                        .upsertIdentity(
                                organization,
                                login,
                                Objects.requireNonNull(ensureGitHubProvider().getId()))
                        .getId());
    }

    private @Nullable Long organizationId() {
        return organizations
                .findId(
                        organization,
                        Objects.requireNonNull(ensureGitHubProvider().getId()))
                .orElse(null);
    }

    private List<Long> recordedWorkspace() {
        return jdbc
                .queryForList(
                        "SELECT workspace_id FROM github.installation WHERE installation_id = ?",
                        Long.class,
                        installationId)
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    /** A callback in the browser that started the flow of {@code state}. */
    private URI browserCallback(String state, UnaryOperator<UriBuilder> query) {
        return browserCallback(uri -> query.apply(uri.queryParam("state", state)), state);
    }

    private URI browserCallback(UnaryOperator<UriBuilder> query) {
        return browserCallback(query, null);
    }

    private URI browserCallback(UnaryOperator<UriBuilder> query, @Nullable String startedHere) {
        URI location = webTestClient
                .get()
                .uri(uri -> query.apply(uri.path("/oauth/callback/github")).build())
                .cookies(cookies -> {
                    if (startedHere != null) {
                        cookies.add(
                                OAuthBrowserBinding.cookieName(startedHere),
                                OAuthBrowserBinding.cookieValue(startedHere));
                    }
                })
                .accept(MediaType.TEXT_HTML)
                .exchange()
                .expectStatus()
                .isFound()
                .returnResult(Void.class)
                .getResponseHeaders()
                .getLocation();
        assertThat(location).isNotNull();
        return Objects.requireNonNull(location);
    }

    private ProblemDetail jsonCallback(Workspace workspace, User caller, int status) {
        String issued = state(workspace, caller);
        ProblemDetail problem = webTestClient
                .get()
                .uri(uri -> uri.path("/oauth/callback/github")
                        .queryParam("state", issued)
                        .queryParam("code", "code-1")
                        .queryParam("installation_id", installationId)
                        .queryParam("setup_action", "install")
                        .build())
                .cookie(OAuthBrowserBinding.cookieName(issued), OAuthBrowserBinding.cookieValue(issued))
                .accept(MediaType.APPLICATION_JSON)
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();
        assertThat(problem).isNotNull();
        return Objects.requireNonNull(problem);
    }

    private String state(Workspace workspace, User caller) {
        return oauthStateService
                .issue(workspace.getId(), IntegrationKind.GITHUB, accountId(caller))
                .value();
    }

    private User accountHolder(String prefix) {
        User user = persistUser(prefix + "-" + System.nanoTime());
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identityLinks, user);
        return user;
    }

    private Workspace workspaceOwnedBy(User owner, String displayName) {
        String slug = "github-oauth-" + System.nanoTime();
        return createWorkspace(slug, displayName, slug, AccountType.ORG, owner);
    }

    private Connection connectInstallation(Workspace workspace, ConnectionState state) {
        Connection connection =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installationId, null));
        ConnectionFixtures.reachState(connection, state);
        return connectionRepository.save(connection);
    }
}
