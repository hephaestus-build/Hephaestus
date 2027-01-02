package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectAttempt;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionCompletion;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.TokenConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation.GitHubAccountType;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation.InstallationData;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation.VerifiedInstallation;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.lifecycle.GitHubInstallationLifecycle;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabServers;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

public abstract class AbstractWorkspaceIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private EmergencyAccessRepository emergencyGrants;

    @Autowired
    protected ProviderUserRepository userRepository;

    @Autowired
    protected IdentityProviderRepository gitProviderRepository;

    @Autowired
    protected WorkspaceService workspaceService;

    @Autowired
    protected GitHubInstallationLifecycle installationLifecycle;

    @Autowired
    private ConnectionCompletion installationConnections;

    @Autowired
    private GitHubAppTokenService installationApp;

    @Autowired
    private WorkspaceRepository installedWorkspaces;

    @Autowired
    protected MembershipService workspaceMembershipService;

    @Autowired
    protected MembershipRepository workspaceMembershipRepository;

    @Autowired
    protected AccountRepository accountRepository;

    @Autowired
    protected IdentityRepository fixtureIdentities;

    @Autowired
    private WorkspaceRepository fixtureWorkspaces;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private GitProviderRegistry fixtureActors;

    @Autowired
    private ConnectionRepository activityConnections;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private BeanFactory fixtureBeans;

    @Autowired
    private TransactionTemplate fixtureTransactions;

    @Autowired
    private GitLabServers gitLabWorkspaces;

    private final AtomicLong userIdGenerator = new AtomicLong(50_000);

    @BeforeEach
    void resetWorkspaceDatabaseState() {
        databaseTestUtils.cleanDatabase();
    }

    /** Only an explicit connection by a workspace administrator can start a sync. */
    protected Workspace workspaceWithInstallation(
            long installationId,
            long accountId,
            String login,
            GitHubAccountType accountType,
            @Nullable String avatarUrl) {
        ensureGitHubProvider();
        var owner = persistUserWithAccount("installer-" + installationId);
        var workspace = createWorkspace(
                "course-" + installationId,
                login,
                login,
                accountType == GitHubAccountType.USER ? AccountType.USER : AccountType.ORG,
                owner);
        return connectInstallation(workspace, installationId, accountId, login, accountType, avatarUrl);
    }

    protected Workspace connectInstallation(
            Workspace workspace,
            long installationId,
            long accountId,
            String login,
            GitHubAccountType accountType,
            @Nullable String avatarUrl) {
        var installation =
                new InstallationData(installationId, accountId, login, accountType, avatarUrl, List.of(), null);
        var attempt = new ConnectAttempt(workspace.getId(), IntegrationKind.GITHUB, Instant.now(), ownerOf(workspace));
        WorkFixtures.inWorkspace(
                workspace.getId(),
                () -> installationConnections.completeFirstConnection(
                        attempt, new VerifiedInstallation(installation).completed(installationApp.appId())));
        return installedWorkspaces.findById(workspace.getId()).orElseThrow();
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

    protected GitProviderRegistry.ActorProfile actor(ProviderUser user) {
        long id = Objects.requireNonNull(user.getId());
        return Objects.requireNonNull(fixtureActors.actors(List.of(id)).get(id));
    }

    protected IdentityProvider ensureGitHubProvider() {
        return fixtureSql.read(jdbc -> IdentityProviderFixtures.gitHub(gitProviderRepository));
    }

    protected IdentityProvider ensureGitLabProvider() {
        return fixtureSql.read(jdbc -> gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.com")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.com"))));
    }

    protected Account persistAccount(String displayName) {
        return fixtureSql.read(jdbc -> accountRepository.save(new Account(displayName)));
    }

    protected Account persistInstanceAdmin(String displayName) {
        return fixtureSql.read(jdbc -> accountRepository.save(AccountFixtures.instanceAdmin(displayName)));
    }

    protected Account persistOrganizationAdmin(String displayName) {
        return fixtureSql.read(jdbc -> accountRepository.save(AccountFixtures.organizationAdmin(displayName)));
    }

    protected ProviderUser persistUser(String login) {
        return fixtureSql.read(jdbc -> insertUser(login));
    }

    /** A person who can sign in, as each person who connects a tool. */
    protected ProviderUser persistUserWithAccount(String login) {
        ProviderUser user = persistUser(login);
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, fixtureIdentities, user);
        return user;
    }

    /** What an earlier connection of {@code workspace} to this organization leaves: its link and its confirmed root. */
    protected void keepEarlierOrganization(Workspace workspace, long organizationId, long nativeId, String login) {
        WorkspaceTestFixtures.linkOrganization(workspace, organizationId);
        fixtureSql.write(jdbc -> {
            var earlier =
                    activityConnections.findByWorkspaceId(workspace.getId()).getFirst();
            ConnectionFixtures.confirmRoot(earlier, new Connection.Root(nativeId, AccountType.ORG, login, null));
            activityConnections.save(earlier);
        });
    }

    private ProviderUser insertUser(String login) {
        IdentityProvider provider = ensureGitHubProvider();
        ProviderUser user = new ProviderUser();
        long nativeId = userIdGenerator.incrementAndGet();
        user.setNativeId(nativeId);
        user.setServerId(Objects.requireNonNull(provider.getId()));
        user.setLogin(login);
        user.setName("User " + login);
        user.setAvatarUrl("https://example.com/" + login + ".png");
        user.setHtmlUrl("https://github.com/" + login);
        user.setType(ProviderUser.Type.USER);
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        user = userRepository.save(user);
        if (Set.of("admin", "mentor", "testuser").contains(login)) {
            TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, fixtureIdentities, user);
        }
        return user;
    }

    /**
     * A workspace without a connection and without practices, as a test that brings its own needs it. The ways in which
     * a workspace is created in production also copy the practice catalog into it. Each budget has no limit
     * ({@link WorkspaceTestFixtures#chooseTestBudgets}). A test of the unchosen state calls {@code workspaceService}.
     */
    protected Workspace createWorkspace(
            String slug, String displayName, String accountLogin, AccountType accountType, ProviderUser owner) {
        if (owner == null || owner.getId() == null) {
            throw new IllegalArgumentException("Owner user must be persisted before creating a workspace");
        }
        Workspace workspace = WorkspaceTestFixtures.saveWithSettings(
                fixtureWorkspaces, fixtureSql, Workspace.create(slug, displayName, accountLogin, accountType));
        fixtureSql.write(jdbc -> workspaceMembershipService.createMembership(
                workspace, accountId(owner), Membership.WorkspaceRole.OWNER));
        return workspace;
    }

    /** A workspace that started with a token of {@code account}, as installations still have them. */
    protected Workspace createTokenWorkspace(
            String slug,
            String displayName,
            String account,
            ConnectionConfig config,
            String token,
            ProviderUser owner) {
        var workspace = Objects.requireNonNull(fixtureTransactions.execute(status ->
                workspaceService.createForAccount(slug, displayName, account, AccountType.ORG, accountId(owner))));
        TokenConnections.connect(fixtureBeans, workspace.getId(), config, account, token);
        WorkspaceTestFixtures.chooseTestBudgets(fixtureRows, workspace.getId());
        // The connection became the member source after the workspace was read.
        return fixtureWorkspaces.findById(workspace.getId()).orElseThrow();
    }

    /** {@link #createTokenWorkspace} with a group on the usual GitLab server. */
    protected Workspace createGitLabTokenWorkspace(
            String slug, String displayName, String group, String token, ProviderUser owner) {
        return createTokenWorkspace(
                slug, displayName, group, new GitLabConfig(gitLabWorkspaces.require(null), 42L, null), token, owner);
    }

    protected long accountId(ProviderUser user) {
        return fixtureSql.read(
                jdbc -> workspaceMembershipService.accountIdForUser(Objects.requireNonNull(user.getId())));
    }

    /** The account that {@link #createWorkspace} made the owner. */
    protected long ownerOf(Workspace workspace) {
        return fixtureSql.read(jdbc -> workspaceMembershipRepository.findByWorkspace_Id(workspace.getId()).stream()
                .filter(member -> member.getRole() == Membership.WorkspaceRole.OWNER)
                .map(member -> Objects.requireNonNull(member.getAccountId()))
                .findFirst()
                .orElseThrow());
    }

    protected Membership ensureMembership(Workspace workspace, ProviderUser user, Membership.WorkspaceRole role) {
        return fixtureSql.read(jdbc -> {
            long account = accountId(user);
            return workspaceMembershipRepository
                    .findByWorkspace_IdAndId_AccountId(workspace.getId(), account)
                    .orElseGet(() -> workspaceMembershipService.createMembership(workspace, account, role));
        });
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
        assertThat(fixtureRows.queryForList(
                        "SELECT failure_reason FROM auth_event WHERE acting_account_id = ? AND account_id = ?"
                                + " AND event_type = ? AND result = 'FAILURE'",
                        String.class,
                        accountId,
                        accountId,
                        event))
                .containsExactly("step_up_required");
    }

    /** Gives an instance admin emergency access for one hour. It counts only at {@link #emergencyAddress}. */
    protected long grantEmergencyAccess(Workspace workspace, long instanceAdmin) {
        return OrganizationJobs.workspace(workspace.getId())
                .call(() -> emergencyGrants
                        .saveAndFlush(new EmergencyAccess(workspace, instanceAdmin, "Check access", Instant.now()))
                        .getId());
    }

    /** What stands for the slug in an address that an instance admin enters with emergency access. */
    protected static String emergencyAddress(Workspace workspace) {
        return "~" + workspace.getId();
    }

    protected Membership ensureAdminMembership(Workspace workspace) {
        ProviderUser adminUser =
                TestUserFactory.ensureUser(fixtureSql, userRepository, "admin", 3L, ensureGitHubProvider());
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, fixtureIdentities, adminUser);
        return ensureMembership(workspace, adminUser, Membership.WorkspaceRole.ADMIN);
    }

    protected Membership ensureOwnerMembership(Workspace workspace) {
        ProviderUser adminUser =
                TestUserFactory.ensureUser(fixtureSql, userRepository, "admin", 3L, ensureGitHubProvider());
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, fixtureIdentities, adminUser);
        return ensureMembership(workspace, adminUser, Membership.WorkspaceRole.OWNER);
    }
}
