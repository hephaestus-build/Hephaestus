package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.auth.web.AccountPrincipal;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.connections.connection.WorkspaceCreationService;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubAccountType;
import de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubInstallationBinding;
import de.tum.cit.aet.hephaestus.connections.integrations.github.installation.InstallationData;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.ConfiguredGitLabInstance;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.github.lifecycle.GitHubInstallationLifecycle;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.test.web.reactive.server.WebTestClient;

public abstract class AbstractWorkspaceIntegrationTest extends BaseIntegrationTest {

    @Autowired
    protected UserRepository userRepository;

    @Autowired
    protected IdentityProviderRepository gitProviderRepository;

    @Autowired
    protected WorkspaceService workspaceService;

    @Autowired
    protected GitHubInstallationLifecycle installationLifecycle;

    @Autowired
    private GitHubInstallationBinding installations;

    @Autowired
    private WorkspaceRepository installedWorkspaces;

    @Autowired
    protected MembershipService workspaceMembershipService;

    @Autowired
    protected MembershipRepository workspaceMembershipRepository;

    @Autowired
    protected AccountRepository accountRepository;

    @Autowired
    private IdentityRepository fixtureIdentities;

    @Autowired
    private WorkspaceRepository fixtureWorkspaces;

    @Autowired
    private JdbcTemplate fixtureJdbc;

    @Autowired
    private GitProviderRegistry fixtureActors;

    @Autowired
    private ConnectionRepository activityConnections;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private WorkspaceCreationService workspaceCreation;

    @Autowired
    private ConfiguredGitLabInstance gitLabWorkspaces;

    private final AtomicLong userIdGenerator = new AtomicLong(50_000);

    @BeforeEach
    void resetWorkspaceDatabaseState() {
        databaseTestUtils.cleanDatabase();
    }

    /** The workspace of an installation that GitHub reports on all repositories of the account. */
    protected Workspace installationReported(
            long installationId,
            long accountId,
            String login,
            GitHubAccountType accountType,
            @Nullable String avatarUrl) {
        var installation =
                new InstallationData(installationId, accountId, login, accountType, avatarUrl, List.of(), null);
        var reported = installations.report(installation);
        return installedWorkspaces
                .findById(Objects.requireNonNull(reported.workspaceId()))
                .orElseThrow();
    }

    protected void connectActivitySource(Workspace workspace, IdentityProvider provider) {
        ConnectionConfig config = switch (provider.getType()) {
            case GITHUB -> new GitHubAppConfig(workspace.getId(), provider.getServerUrl());
            case GITLAB -> new GitLabConfig(provider.getServerUrl(), 42L, null);
            default -> throw new IllegalArgumentException("Activity source must be GitHub or GitLab");
        };
        IntegrationKind kind =
                provider.getType() == IdentityProviderType.GITLAB ? IntegrationKind.GITLAB : IntegrationKind.GITHUB;
        Connection connection = activityConnections.saveAndFlush(new Connection(workspace.getId(), kind, config));
        ConnectionFixtures.connect(connectionLifecycle, connection);
    }

    protected GitProviderRegistry.ActorProfile actor(User user) {
        long id = Objects.requireNonNull(user.getId());
        return Objects.requireNonNull(fixtureActors.actors(List.of(id)).get(id));
    }

    protected IdentityProvider ensureGitHubProvider() {
        return IdentityProviderFixtures.gitHub(gitProviderRepository);
    }

    protected IdentityProvider ensureGitLabProvider() {
        return gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.com")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.com")));
    }

    protected Account persistAccount(String displayName) {
        return accountRepository.save(new Account(displayName));
    }

    protected Account persistInstanceAdmin(String displayName) {
        return accountRepository.save(AccountFixtures.instanceAdmin(displayName));
    }

    protected User persistUser(String login) {
        IdentityProvider provider = ensureGitHubProvider();
        User user = new User();
        long nativeId = userIdGenerator.incrementAndGet();
        user.setNativeId(nativeId);
        user.setProviderId(Objects.requireNonNull(provider.getId()));
        user.setLogin(login);
        user.setName("User " + login);
        user.setAvatarUrl("https://example.com/" + login + ".png");
        user.setHtmlUrl("https://github.com/" + login);
        user.setType(User.Type.USER);
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        user = userRepository.save(user);
        if (Set.of("admin", "mentor", "testuser").contains(login)) {
            TestUserFactory.ensureAccountForUser(accountRepository, fixtureIdentities, user);
        }
        return user;
    }

    /**
     * A workspace without a connection and without practices, as a test that brings its own needs it. The ways in which
     * a workspace is created in production also copy the practice catalog into it. Each budget has no limit
     * ({@link WorkspaceTestFixtures#chooseTestBudgets}). A test of the unchosen state calls {@code workspaceService}.
     */
    protected Workspace createWorkspace(
            String slug, String displayName, String accountLogin, AccountType accountType, User owner) {
        if (owner == null || owner.getId() == null) {
            throw new IllegalArgumentException("Owner user must be persisted before creating a workspace");
        }
        Workspace workspace = WorkspaceTestFixtures.saveWithSettings(
                fixtureWorkspaces, fixtureJdbc, Workspace.create(slug, displayName, accountLogin, accountType));
        workspaceMembershipService.createMembership(workspace, accountId(owner), Membership.WorkspaceRole.OWNER);
        return workspace;
    }

    /**
     * Creates a workspace with its personal access token connection the way a person does: signed in as the owner's
     * account, which holds one link on the request's provider. A GitLab request links the account on the instance it
     * names, or on the default instance.
     */
    protected Workspace createPatWorkspace(CreateWorkspaceRequestDTO request, User owner) {
        long account = accountId(owner);
        IdentityProvider provider = IntegrationKind.GITLAB.equals(request.kind())
                ? gitLabInstance(gitLabWorkspaces.require(request.serverUrl()))
                : ensureGitHubProvider();
        boolean linked = fixtureIdentities.findActiveByAccountId(account).stream()
                .anyMatch(link -> Objects.equals(link.getProviderId(), provider.getId()));
        if (!linked) {
            Identity link = new Identity();
            link.setAccount(accountRepository.findById(account).orElseThrow());
            link.setProviderId(Objects.requireNonNull(provider.getId()));
            link.setProviderUserKey("pat-owner-" + account);
            fixtureIdentities.save(link);
        }
        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext signedIn = SecurityContextHolder.createEmptyContext();
        AccountPrincipal principal = () -> account;
        signedIn.setAuthentication(new PreAuthenticatedAuthenticationToken(principal, null));
        SecurityContextHolder.setContext(signedIn);
        try {
            var workspace = fixtureWorkspaces
                    .findById(workspaceCreation.create(request))
                    .orElseThrow();
            WorkspaceTestFixtures.chooseTestBudgets(fixtureJdbc, workspace.getId());
            return workspace;
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private IdentityProvider gitLabInstance(String serverUrl) {
        return gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, serverUrl)
                .orElseGet(
                        () -> gitProviderRepository.save(new IdentityProvider(IdentityProviderType.GITLAB, serverUrl)));
    }

    protected long accountId(User user) {
        return workspaceMembershipService.accountIdForUser(Objects.requireNonNull(user.getId()));
    }

    /** The account that {@link #createWorkspace} made the owner. */
    protected long ownerOf(Workspace workspace) {
        return workspaceMembershipRepository.findByWorkspace_Id(workspace.getId()).stream()
                .filter(member -> member.getRole() == Membership.WorkspaceRole.OWNER)
                .map(member -> Objects.requireNonNull(member.getAccountId()))
                .findFirst()
                .orElseThrow();
    }

    protected Membership ensureMembership(Workspace workspace, User user, Membership.WorkspaceRole role) {
        return workspaceMembershipRepository
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId(user))
                .orElseGet(() -> workspaceMembershipService.createMembership(workspace, accountId(user), role));
    }

    /** Make the same request as the subsequent write, with only the sign-in time changed. */
    protected void assertCredentialRefusal(WebTestClient.RequestHeadersSpec<?> request, long accountId, String event) {
        request.headers(headers -> headers.setBearerAuth("mock-jwt-stale-member-" + accountId))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());
        assertThat(fixtureJdbc.queryForList(
                        "SELECT failure_reason FROM auth_event WHERE acting_account_id = ? AND account_id = ?"
                                + " AND event_type = ? AND result = 'FAILURE'",
                        String.class,
                        accountId,
                        accountId,
                        event))
                .containsExactly("step_up_required");
    }

    protected Membership ensureAdminMembership(Workspace workspace) {
        User adminUser = TestUserFactory.ensureUser(userRepository, "admin", 3L, ensureGitHubProvider());
        TestUserFactory.ensureAccountForUser(accountRepository, fixtureIdentities, adminUser);
        return ensureMembership(workspace, adminUser, Membership.WorkspaceRole.ADMIN);
    }

    protected Membership ensureOwnerMembership(Workspace workspace) {
        User adminUser = TestUserFactory.ensureUser(userRepository, "admin", 3L, ensureGitHubProvider());
        TestUserFactory.ensureAccountForUser(accountRepository, fixtureIdentities, adminUser);
        return ensureMembership(workspace, adminUser, Membership.WorkspaceRole.OWNER);
    }
}
