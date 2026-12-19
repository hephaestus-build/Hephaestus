package de.tum.cit.aet.hephaestus.connections.integration.core.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.oauth.state.OAuthStateService;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.integration.scm.github.app.GitHubAppUserAuthorizationClient;
import de.tum.cit.aet.hephaestus.integration.scm.github.app.GitHubAppUserAuthorizationClient.UserInstallation;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.net.URI;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.util.UriBuilder;

class GitHubOAuthCallbackIntegrationTest extends AbstractWorkspaceIntegrationTest {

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
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private JdbcTemplate jdbc;

    private long installationId;

    @BeforeEach
    void setUp() {
        installationId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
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

        assertThat(location).hasPath("/integrations").hasParameter("status", "success");
        Connection connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        assertThat(connection.getInstanceKey()).isEqualTo(Long.toString(installationId));
        assertThat(connection.getDisplayName()).isEqualTo("acme");
        assertThat(connection.getConfig())
                .isEqualTo(new ConnectionConfig.GitHubAppConfig(installationId, 0L, "acme", null, Set.of()));
        assertThat(connection.getCredentialsEncrypted()).isNull();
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
        assertThat(problem.getProperties()).containsEntry("callbackError", "finalize_failed");
        assertThat(connectionRepository.findActive(workspace.getId(), IntegrationKind.GITHUB))
                .isEmpty();
    }

    @Test
    void shouldRefuseAnInstallationThatAnotherWorkspaceHolds() {
        Workspace holder = workspaceOwnedBy(accountHolder("holder"), "Holder");
        Connection held = connectInstallation(holder, IntegrationState.SUSPENDED);
        User stranger = accountHolder("stranger");
        Workspace target = workspaceOwnedBy(stranger, "Target");
        givenOwnedByTheAuthorizingPerson();

        ProblemDetail problem = jsonCallback(target, stranger, 409);

        assertThat(problem.getDetail())
                .isEqualTo("This GitHub App installation is already connected to another Hephaestus"
                        + " workspace. A workspace admin there must disconnect GitHub first.");
        assertThat(problem.getProperties()).containsEntry("callbackError", "connected_elsewhere");
        assertThat(connectionRepository.findActive(target.getId(), IntegrationKind.GITHUB))
                .isEmpty();
        assertThat(connectionRepository.findById(held.getId()).orElseThrow().getState())
                .isEqualTo(IntegrationState.SUSPENDED);
        assertThat(workspaceRepository.findByInstallationId(installationId))
                .map(Workspace::getId)
                .contains(holder.getId());
    }

    @Test
    void shouldRefuseASecondInstallationWithoutDeletingOrFencingItsUnadoptedResource() {
        User admin = accountHolder("different-installation");
        Workspace workspace = workspaceOwnedBy(admin, "Existing installation");
        Connection first = connectInstallation(workspace, IntegrationState.ACTIVE);
        long firstId = installationId;
        installationId++;
        ProblemDetail refused = jsonCallback(workspace, admin, 409);
        assertThat(refused.getProperties()).containsEntry("callbackError", "transition_conflict");
        verifyNoInteractions(userAuthorization);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_resource_repair WHERE kind = 'GITHUB' AND resource_id = ?",
                        Long.class,
                        Long.toString(installationId)))
                .isZero();
        assertThat(((ConnectionConfig.GitHubAppConfig) connectionRepository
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
        connectInstallation(disconnected, IntegrationState.UNINSTALLED);

        assertThat(workspaceRepository.findByInstallationId(installationId))
                .map(Workspace::getId)
                .contains(disconnected.getId());

        Workspace holder = workspaceOwnedBy(accountHolder("current"), "Current");
        connectInstallation(holder, IntegrationState.ACTIVE);

        assertThat(workspaceRepository.findByInstallationId(installationId))
                .map(Workspace::getId)
                .contains(holder.getId());
    }

    private void givenOwnedByTheAuthorizingPerson() {
        when(userAuthorization.exchangeCode("code-1")).thenReturn("ghu_user");
        when(userAuthorization.findAccessibleInstallation("ghu_user", installationId))
                .thenReturn(Optional.of(new UserInstallation(
                        installationId, "Organization", new UserInstallation.Account(77L, "acme"))));
        when(userAuthorization.ownsOrganization("ghu_user", "acme")).thenReturn(true);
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
        return oauthStateService.issue(workspace.getId(), IntegrationKind.GITHUB, accountId(caller));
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

    private Connection connectInstallation(Workspace workspace, IntegrationState state) {
        Connection connection = new Connection(
                workspace,
                IntegrationKind.GITHUB,
                Long.toString(installationId),
                new ConnectionConfig.GitHubAppConfig(installationId, "acme", null, Set.of()));
        ConnectionFixtures.reachState(connection, state);
        return connectionRepository.save(connection);
    }
}
