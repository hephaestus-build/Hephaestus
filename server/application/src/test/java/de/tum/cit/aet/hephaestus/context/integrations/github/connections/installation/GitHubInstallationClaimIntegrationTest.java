package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.signin.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppUserAuthorizationClient;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppUserAuthorizationClient.UserInstallation;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubAppTokenService.AppInstallation;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;

@TestPropertySource(properties = "hephaestus.workspace.creation-policy=ADMIN_ONLY")
class GitHubInstallationClaimIntegrationTest extends AbstractWorkspaceIntegrationTest {

    /** A spy, because the server's start matches the bean to GitHub's declaration. */
    @MockitoSpyBean
    private GitHubAppTokenService appTokens;

    @Autowired
    private GitHubAppUserAuthorizationClient userAuthorization;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private AuthEventRepository authEvents;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private WebTestClient client;

    @Autowired
    private ProviderEventReceiver receiver;

    private long installationId;
    private long accountId;
    private String login;

    @BeforeEach
    void setUp() {
        ensureGitHubProvider();
        installationId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        accountId = ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
        login = "install-" + accountId;
    }

    @AfterEach
    void tearDown() {
        reset(userAuthorization);
    }

    @Test
    void shouldRefuseWorkspaceCreationBeforeAskingANonAdminToSignInAgain() {
        long member = accountId(persistUser("member"));
        var request = new CreateWorkspaceRequestDTO("test-workspace", "Test Workspace");

        client.post()
                .uri("/workspaces")
                .headers(headers -> headers.setBearerAuth("mock-jwt-stale-member-" + member))
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("Only an organization admin can create workspaces here.");

        assertThat(authEvents.findByAccountSince(member, Instant.EPOCH))
                .noneMatch(event -> event.getEventType() == AuthEvent.EventType.WORKSPACE_CREATION_WITH_TOKEN);
        assertThat(workspaces.findByWorkspaceSlug("test-workspace")).isEmpty();
    }

    @Test
    void shouldRefuseAnInvalidClaimBeforeUsingTheCode() {
        var admin = linkedToGitHub("Admin", 4242L);
        for (var body : List.of(
                Map.of("code", "code-1"),
                Map.of("code", "code-1", "workspaceSlug", " "),
                Map.of("code", "code-1", "workspaceSlug", "a".repeat(65)),
                Map.of("workspaceSlug", "course"),
                Map.of("code", "a".repeat(256), "workspaceSlug", "course"))) {
            client.post()
                    .uri("/github-installations/{id}/claim", installationId)
                    .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + admin.getId()))
                    .bodyValue(body)
                    .exchange()
                    .expectStatus()
                    .isBadRequest();
        }
        claimFor("course", admin, 0, HttpStatus.BAD_REQUEST);
        verify(userAuthorization, never()).exchangeCode(anyString());
    }

    @Test
    void shouldRefuseAClaimWhoseGitHubUserCannotAccessTheInstallation() {
        Account installer = linkedToGitHub("Outsider", 4242L);
        givenTheCodeProves(4242L, false);

        var target = administeredBy(installer, "claim-" + accountId);
        claimFor(target.getWorkspaceSlug(), installer, HttpStatus.FORBIDDEN);

        assertThat(connections.findByWorkspaceIdAndKind(target.getId(), IntegrationKind.GITHUB))
                .isEmpty();
    }

    @Test
    void shouldRefuseAClaimFromAnAccountLinkedToAnotherGitHubUser() {
        Account installer = linkedToGitHub("Someone else", 4343L);
        givenGitHubConfirms("User");
        givenTheCodeProvesOwnership(4242L, true);

        var target = administeredBy(installer, "claim-" + accountId);
        claimFor(target.getWorkspaceSlug(), installer, HttpStatus.FORBIDDEN);

        assertThat(connections.findByWorkspaceIdAndKind(target.getId(), IntegrationKind.GITHUB))
                .isEmpty();
    }

    @UnboundEntryPoint
    @Test
    void shouldConnectTheNamedWorkspaceWhenItsAdminOwnsTheAccount() {
        var installed = new VerifiedEvent(
                "github.?.?.installation",
                new VerifiedEvent.Installation("https://github.com", 1L, Long.toString(installationId), null),
                false,
                List.of());
        byte[] body = """
                {"action":"created","installation":{"id":%d,"app_id":1,"target_type":"Organization",
                "account":{"id":%d,"login":"%s","type":"Organization"}},"sender":{"id":4242}}
                """.formatted(installationId, accountId, login).getBytes(StandardCharsets.UTF_8);
        assertThat(receiver.receive(IntegrationKind.GITHUB, installed, "created-" + installationId, body))
                .isEqualTo(new ProviderEventReceiver.Reception.Stored(0));
        assertThat(fixtureRows.queryForObject("SELECT count(*) FROM workspace", Long.class))
                .isZero();

        fixtureSql.first().bind().run(this::connectTheNamedWorkspace);
    }

    private void connectTheNamedWorkspace() {
        Account admin = linkedToGitHub("Admin", 4242L);
        Workspace workspace = administeredBy(admin, "named-" + accountId);
        givenGitHubConfirms("Organization");
        givenTheCodeProvesOwnership(4242L, true);

        var claimed = claimFor(workspace.getWorkspaceSlug(), admin, HttpStatus.OK);
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(login)).isEmpty();
        long source = connections
                .findByWorkspaceIdAndKind(workspace.getId(), IntegrationKind.GITHUB)
                .getFirst()
                .getId();
        WorkspaceTestFixtures.designate(workspace, source);
        var repeated = claimFor(workspace.getWorkspaceSlug(), admin, HttpStatus.OK);

        assertThat(claimed).isEqualTo(new GitHubInstallationClaimDTO(workspace.getWorkspaceSlug()));
        assertThat(repeated).isEqualTo(claimed);
        assertThat(connections.findByWorkspaceIdAndKind(workspace.getId(), IntegrationKind.GITHUB))
                .singleElement()
                .extracting(Connection::getState)
                .isEqualTo(ConnectionState.ACTIVE);
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM github.workspace_organization WHERE workspace_id=? AND connection_id=?",
                        Long.class,
                        workspace.getId(),
                        source))
                .isOne();
    }

    @Test
    void shouldRefuseANamedWorkspaceThatTheCallerDoesNotAdminister() {
        Account installer = linkedToGitHub("Installer", 4242L);
        Workspace foreign = administeredBy(persistAccount("Other admin"), "foreign-" + accountId);
        Workspace joined = administeredBy(persistAccount("Joined admin"), "joined-" + accountId);
        workspaceMembershipService.createMembership(joined, id(installer), Membership.WorkspaceRole.MEMBER);
        givenGitHubConfirms("Organization");
        givenTheCodeProvesOwnership(4242L, true);

        for (String slug : List.of(foreign.getWorkspaceSlug(), joined.getWorkspaceSlug(), "no-such-workspace")) {
            assertThat(refusalType(slug, installer)).isEqualTo(ProblemType.INSTALLATION_WORKSPACE_REFUSED.uri());
        }

        // Refused before the one-time code is used, so it still connects a workspace that the person administers.
        verify(userAuthorization, never()).exchangeCode(anyString());
        var own = administeredBy(installer, "own-" + accountId);
        claimFor(own.getWorkspaceSlug(), installer, HttpStatus.OK);
    }

    @Test
    void shouldRefuseANamedWorkspaceWhenTheCallerDoesNotOwnTheAccount() {
        Account admin = linkedToGitHub("Admin", 4242L);
        Workspace workspace = administeredBy(admin, "named-" + accountId);
        givenGitHubConfirms("Organization");
        givenTheCodeProvesOwnership(4242L, false);

        assertThat(refusalType(workspace.getWorkspaceSlug(), admin))
                .isNotEqualTo(ProblemType.INSTALLATION_WORKSPACE_REFUSED.uri());
        verify(userAuthorization).exchangeCode("code-1");
    }

    @Test
    void shouldRefuseANamedWorkspaceWhenTheAdminLosesTheRoleWhileGitHubAnswers() {
        Account admin = linkedToGitHub("Admin", 4242L);
        Workspace workspace = administeredBy(admin, "named-" + accountId);
        givenTheCodeProvesOwnership(4242L, true);
        doAnswer(call -> {
                    fixtureRows.update(
                            "UPDATE membership SET role = 'MEMBER' WHERE workspace_id = ? AND account_id = ?",
                            workspace.getId(),
                            admin.getId());
                    return confirmed("Organization");
                })
                .when(appTokens)
                .installation(installationId);

        assertThat(refusalType(workspace.getWorkspaceSlug(), admin))
                .isNotEqualTo(ProblemType.INSTALLATION_WORKSPACE_REFUSED.uri());

        assertThat(connections.findByWorkspaceIdAndKind(workspace.getId(), IntegrationKind.GITHUB))
                .isEmpty();
    }

    @Test
    void shouldConnectTwoWorkspacesAfterSeparateOwnershipChecks() {
        Account admin = linkedToGitHub("Admin", 4242L);
        Workspace holder = administeredBy(admin, "holder-" + accountId);
        Workspace named = administeredBy(admin, "named-" + accountId);
        givenGitHubConfirms("Organization");
        givenTheCodeProvesOwnership(4242L, true);
        claimFor(holder.getWorkspaceSlug(), admin, HttpStatus.OK);

        claimFor(named.getWorkspaceSlug(), admin, HttpStatus.OK);
        verify(userAuthorization, Mockito.times(2)).ownsOrganization("ghu_user", login);

        for (Workspace workspace : List.of(holder, named)) {
            assertThat(connections.findByWorkspaceIdAndKind(workspace.getId(), IntegrationKind.GITHUB))
                    .singleElement()
                    .extracting(Connection::getState)
                    .isEqualTo(ConnectionState.ACTIVE);
        }
    }

    private long githubServerId() {
        return Objects.requireNonNull(ensureGitHubProvider().getId());
    }

    private static long id(Account account) {
        return Objects.requireNonNull(account.getId());
    }

    private void givenGitHubConfirms(String targetType) {
        doReturn(confirmed(targetType)).when(appTokens).installation(installationId);
    }

    private AppInstallation confirmed(String targetType) {
        return new AppInstallation(
                installationId, targetType, new AppInstallation.Account(accountId, login, null), null, null, null);
    }

    private void givenTheCodeProves(long githubUserId, boolean accessible) {
        when(userAuthorization.isConfigured()).thenReturn(true);
        when(userAuthorization.exchangeCode("code-1")).thenReturn("ghu_user");
        when(userAuthorization.findAccessibleInstallation("ghu_user", installationId))
                .thenReturn(
                        accessible
                                ? Optional.of(new UserInstallation(
                                        installationId, "User", new UserInstallation.Account(accountId, login)))
                                : Optional.empty());
        when(userAuthorization.userId("ghu_user")).thenReturn(githubUserId);
    }

    private Account linkedToGitHub(String name, long githubUserId) {
        Account account = persistAccount(name);
        Identity link = new Identity();
        link.setAccount(account);
        link.setServerId(githubServerId());
        link.setProviderUserKey(Long.toString(githubUserId));
        identities.saveAndFlush(link);
        return account;
    }

    private Workspace administeredBy(Account admin, String name) {
        Workspace workspace = createWorkspace(name, name, name, AccountType.ORG, persistUser("owner-" + name));
        workspaceMembershipService.createMembership(workspace, id(admin), Membership.WorkspaceRole.ADMIN);
        return workspace;
    }

    private void givenTheCodeProvesOwnership(long githubUserId, boolean owner) {
        givenTheCodeProves(githubUserId, true);
        when(userAuthorization.findAccessibleInstallation("ghu_user", installationId))
                .thenReturn(Optional.of(new UserInstallation(
                        installationId, "Organization", new UserInstallation.Account(accountId, login))));
        when(userAuthorization.ownsOrganization("ghu_user", login)).thenReturn(owner);
    }

    private @Nullable URI refusalType(String slug, Account caller) {
        return Objects.requireNonNull(claim(slug, caller, installationId)
                        .expectStatus()
                        .isForbidden()
                        .expectBody(ProblemDetail.class)
                        .returnResult()
                        .getResponseBody())
                .getType();
    }

    private @Nullable GitHubInstallationClaimDTO claimFor(String slug, Account caller, HttpStatus status) {
        return claimFor(slug, caller, installationId, status);
    }

    private WebTestClient.ResponseSpec claim(String slug, Account caller, long id) {
        return client.post()
                .uri("/github-installations/{id}/claim", id)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + caller.getId()))
                .bodyValue(Map.of("code", "code-1", "workspaceSlug", slug))
                .exchange();
    }

    private @Nullable GitHubInstallationClaimDTO claimFor(String slug, Account caller, long id, HttpStatus status) {
        var answer = claim(slug, caller, id).expectStatus().isEqualTo(status);
        if (status != HttpStatus.OK) {
            answer.expectBody(Void.class);
            return null;
        }
        return Objects.requireNonNull(answer.expectBody(GitHubInstallationClaimDTO.class)
                .returnResult()
                .getResponseBody());
    }
}
