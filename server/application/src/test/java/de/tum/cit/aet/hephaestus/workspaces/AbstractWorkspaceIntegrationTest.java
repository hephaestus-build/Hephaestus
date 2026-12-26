package de.tum.cit.aet.hephaestus.workspaces;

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
import de.tum.cit.aet.hephaestus.connections.connection.oauth.OpenConnectAttempts;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubAccountType;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationBinding;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.InstallationData;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.ConfiguredGitLabInstance;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.mentor.settings.FeedbackSettingsFixtures;
import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.CurrentTest;
import de.tum.cit.aet.hephaestus.testconfig.OwnDoubles;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationLifecycle;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.NewWorkspaceBudget;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;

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

    @Autowired
    private OpenConnectAttempts connectAttempts;

    /** The person who sends the requests of {@code @WithAdminUser}, once this test made one. */
    private @Nullable User admin;

    @BeforeEach
    void resetWorkspaceDatabaseState() {
        databaseTestUtils.cleanDatabase();
    }

    /**
     * The workspace of an installation that GitHub reports on all repositories of the account. Another test can be
     * connecting a workspace to GitHub now, and that would hold the installation back, so this test sees no attempt.
     */
    protected Workspace installationReported(
            long installationId,
            long accountId,
            String login,
            GitHubAccountType accountType,
            @Nullable String avatarUrl) {
        OwnDoubles.use(connectAttempts, Mockito.mock(OpenConnectAttempts.class));
        var installation = new InstallationData(installationId, accountId, login, accountType, avatarUrl, List.of());
        var reported = installations.report(installation, RepositorySelection.ALL);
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
        return IdentityProviderFixtures.provider(
                gitProviderRepository, IdentityProviderType.GITLAB, "https://gitlab.com");
    }

    protected Account persistAccount(String displayName) {
        return accountRepository.save(new Account(displayName));
    }

    protected Account persistInstanceAdmin(String displayName) {
        return accountRepository.save(AccountFixtures.instanceAdmin(displayName));
    }

    /**
     * A person with a login of their own that starts with {@code role}, or is {@code role} in a test that runs alone. The roles {@code admin}, {@code mentor} and
     * {@code testuser} also sign this person in: a request of this test with the mock token of the role is theirs.
     */
    protected User persistUser(String role) {
        String login = CurrentTest.isIsolated() ? role : Unique.name(role);
        IdentityProvider provider = ensureGitHubProvider();
        User user = new User();
        user.setNativeId(Unique.id());
        user.setProviderId(Objects.requireNonNull(provider.getId()));
        user.setLogin(login);
        user.setName("User " + login);
        user.setAvatarUrl("https://example.com/" + login + ".png");
        user.setHtmlUrl("https://github.com/" + login);
        user.setType(User.Type.USER);
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        user = userRepository.save(user);
        if (Set.of("admin", "mentor", "testuser").contains(role)) {
            TestUserFactory.ensureAccountForUser(
                    accountRepository,
                    fixtureIdentities,
                    user,
                    role.equals("admin") ? Account.AppRole.APP_ADMIN : Account.AppRole.USER);
            CurrentTest.signInAs(role, accountId(user));
        }
        if (role.equals("admin")) admin = user;
        return user;
    }

    /**
     * A workspace of its own, whose slug starts with {@code slug}, or is {@code slug} in a test that runs alone, without a connection and without practices, as a test
     * that brings its own needs it. The ways in which a workspace is created in production also copy the practice catalog
     * into it. Each budget has no limit ({@link WorkspaceTestFixtures#withBudgetsChosen}). A test of the unchosen state
     * calls {@code workspaceService}.
     */
    protected Workspace createWorkspace(
            String slug, String displayName, String accountLogin, AccountType accountType, User owner) {
        if (owner == null || owner.getId() == null) {
            throw new IllegalArgumentException("Owner user must be persisted before creating a workspace");
        }
        Workspace workspace = fixtureWorkspaces.saveAndFlush(WorkspaceTestFixtures.withBudgetsChosen(Workspace.create(
                CurrentTest.isIsolated() ? slug : Unique.slug(slug),
                displayName,
                accountLogin,
                accountType,
                NewWorkspaceBudget.NOT_SET)));
        CurrentTest.owns(Objects.requireNonNull(workspace.getId()));
        PracticeSettingsFixtures.row(fixtureJdbc, workspace.getId());
        FeedbackSettingsFixtures.row(fixtureJdbc, workspace.getId());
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
        IdentityProvider provider = request.kind() == IntegrationKind.GITLAB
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
            Workspace workspace = fixtureWorkspaces.save(
                    WorkspaceTestFixtures.withBudgetsChosen(workspaceCreation.create(request, false)));
            CurrentTest.owns(Objects.requireNonNull(workspace.getId()));
            return workspace;
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private IdentityProvider gitLabInstance(String serverUrl) {
        return IdentityProviderFixtures.provider(gitProviderRepository, IdentityProviderType.GITLAB, serverUrl);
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

    protected Membership ensureAdminMembership(Workspace workspace) {
        return ensureMembership(workspace, admin(), Membership.WorkspaceRole.ADMIN);
    }

    protected Membership ensureOwnerMembership(Workspace workspace) {
        return ensureMembership(workspace, admin(), Membership.WorkspaceRole.OWNER);
    }

    private User admin() {
        User known = admin;
        if (known != null) return known;
        if (!CurrentTest.isIsolated()) return persistUser("admin");
        User stored = TestUserFactory.ensureUser(userRepository, "admin", 3L, ensureGitHubProvider());
        TestUserFactory.ensureAccountForUser(accountRepository, fixtureIdentities, stored);
        return stored;
    }
}
