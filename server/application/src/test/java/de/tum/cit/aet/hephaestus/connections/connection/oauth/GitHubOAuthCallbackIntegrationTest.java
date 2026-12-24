package de.tum.cit.aet.hephaestus.connections.connection.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.InstallationConnections;
import de.tum.cit.aet.hephaestus.connections.connection.OAuthBrowserBinding;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup.InstallationData;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppUserAuthorizationClient;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppUserAuthorizationClient.UserInstallation;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService.AppInstallation;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationBinding;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallations;
import de.tum.cit.aet.hephaestus.testconfig.OwnDoubles;
import de.tum.cit.aet.hephaestus.testconfig.OwnMock;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.util.UriBuilder;

@ResourceLock("github.connect.attempts") // An open one holds every installation of the instance back.
class GitHubOAuthCallbackIntegrationTest extends AbstractWorkspaceIntegrationTest {

    /** A spy, because the server's start matches the bean to GitHub's declaration. */
    @OwnSpy
    private GitHubAppTokenService appTokens;

    @Autowired
    private ApplicationContext application;

    @Autowired
    private GitHubInstallations installations;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private OAuthStateService oauthStateService;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private IdentityRepository identityLinks;

    @OwnMock
    private GitHubAppUserAuthorizationClient userAuthorization;

    @Autowired
    private InstallationConnections installationConnections;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private OrganizationService organizations;

    @Autowired
    private GitHubInstallationBinding binding;

    @Autowired
    private JdbcTemplate jdbc;

    private long installationId;
    private long organization;
    private String login = "";

    @BeforeEach
    void setUp() {
        OwnDoubles.useWith(
                application,
                installations,
                new WorkspaceProperties(false, null, false, null, WorkspaceProperties.CreationPolicy.ADMIN_ONLY));
        installationId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        organization = ThreadLocalRandom.current().nextLong(1_000_000, Integer.MAX_VALUE);
        login = "acme-" + organization;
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
        assertThat(connected.getOrganizationId()).isNotNull().isEqualTo(organizationId());
        assertThat(connected.getAccountLogin()).isEqualTo(login);
        assertThat(connected.getRepositorySelection()).isEqualTo(RepositorySelection.ALL);
        assertThat(recordedWorkspace()).containsExactly(workspace.getId());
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

        var reported = binding.report(
                new InstallationData(
                        installationId, organization, login, WorkspaceSetup.AccountType.ORGANIZATION, null, List.of()),
                RepositorySelection.SELECTED);

        assertThat(reported.workspaceId()).isEqualTo(workspace.getId());
        assertThat(workspaceRepository.findAllByAccountLoginIgnoreCase(login))
                .extracting(Workspace::getId)
                .containsExactly(workspace.getId());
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
        assertThat(workspaceRepository.findById(workspace.getId()).orElseThrow().getOrganizationId())
                .isNull();
        assertThat(workspaceRepository.findById(other.getId()).orElseThrow().getOrganizationId())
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
        assertThat(refused.getOrganizationId()).isNull();
        assertThat(refused.getAccountLogin()).isEqualTo(target.getAccountLogin());
        assertThat(recordedWorkspace()).isEmpty();
        assertThat(installationConnections.findWorkspaceId(installationId).flatMap(workspaceRepository::findById))
                .map(Workspace::getId)
                .contains(holder.getId());
    }

    @Test
    void shouldRefuseASecondInstallationWithoutDeletingOrFencingItsUnadoptedResource() {
        User admin = accountHolder("different-installation");
        Workspace workspace = workspaceOwnedBy(admin, "Existing installation");
        Connection first = connectInstallation(workspace, ConnectionState.ACTIVE);
        long firstId = installationId;
        installationId++;
        ProblemDetail refused = jsonCallback(workspace, admin, 409);
        assertThat(refused.getProperties()).containsEntry("callbackError", "transition_conflict");
        verifyNoInteractions(userAuthorization);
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

        assertThat(installationConnections.findWorkspaceId(installationId).flatMap(workspaceRepository::findById))
                .map(Workspace::getId)
                .contains(disconnected.getId());

        Workspace holder = workspaceOwnedBy(accountHolder("current"), "Current");
        connectInstallation(holder, ConnectionState.ACTIVE);

        assertThat(installationConnections.findWorkspaceId(installationId).flatMap(workspaceRepository::findById))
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
                        "all",
                        null))
                .when(appTokens)
                .installation(installationId);
    }

    private void bindOrganization(Workspace workspace) {
        workspace.setOrganizationId(organizations
                .upsertIdentity(
                        organization,
                        login,
                        Objects.requireNonNull(ensureGitHubProvider().getId()))
                .getId());
        workspaceRepository.saveAndFlush(workspace);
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
                        "SELECT workspace_id FROM github_installation WHERE installation_id = ?",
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
        TestUserFactory.ensureAccountForUser(accountRepository, identityLinks, user);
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
