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
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.PatWorkspaceService;
import de.tum.cit.aet.hephaestus.connections.connection.identity.GitLabWorkspaceInstance;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationLifecycle;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationProvisioning;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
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
    protected GitHubInstallationProvisioning installationProvisioning;

    @Autowired
    protected MembershipService workspaceMembershipService;

    @Autowired
    protected MembershipRepository workspaceMembershipRepository;

    @Autowired
    protected AccountRepository accountRepository;

    @Autowired
    private IdentityRepository fixtureIdentities;

    @Autowired
    private GitProviderRegistry fixtureActors;

    @Autowired
    private ConnectionRepository activityConnections;

    @Autowired
    private ConnectionService activityConnectionService;

    @Autowired
    private PatWorkspaceService patWorkspaces;

    @Autowired
    private GitLabWorkspaceInstance gitLabWorkspaces;

    @Autowired
    private WorkspaceRepository budgetChoiceWorkspaces;

    private final AtomicLong userIdGenerator = new AtomicLong(50_000);

    @BeforeEach
    void resetWorkspaceDatabaseState() {
        databaseTestUtils.cleanDatabase();
    }

    protected void connectActivitySource(Workspace workspace, IdentityProvider provider) {
        ConnectionConfig config = switch (provider.getType()) {
            case GITHUB ->
                new ConnectionConfig.GitHubAppConfig(
                        workspace.getId(), workspace.getAccountLogin(), provider.getServerUrl(), Set.of());
            case GITLAB -> new ConnectionConfig.GitLabConfig(provider.getServerUrl(), 42L, null, Set.of(), null);
            default -> throw new IllegalArgumentException("Activity source must be GitHub or GitLab");
        };
        IntegrationKind kind =
                provider.getType() == IdentityProviderType.GITLAB ? IntegrationKind.GITLAB : IntegrationKind.GITHUB;
        Connection connection = activityConnections.saveAndFlush(
                new Connection(workspace, kind, Long.toString(workspace.getId()), config));
        activityConnectionService.transition(
                connection,
                new ConnectionService.TransitionRequest(
                        IntegrationState.ACTIVE,
                        "TEST_CONNECTED",
                        "SYSTEM",
                        "activity-fixture",
                        UUID.randomUUID().toString(),
                        "Source connected"));
    }

    protected GitProviderRegistry.ActorProfile actor(User user) {
        return fixtureActors.actor(Objects.requireNonNull(user.getId())).orElseThrow();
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
        Account account = new Account(displayName);
        account.setAppRole(Account.AppRole.APP_ADMIN);
        return accountRepository.save(account);
    }

    protected User persistUser(String login) {
        IdentityProvider provider = ensureGitHubProvider();
        User user = new User();
        long nativeId = userIdGenerator.incrementAndGet();
        user.setNativeId(nativeId);
        user.setProvider(provider);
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
     * Creates the workspace as the application does, then chooses no limit for each budget that nobody chose
     * ({@link WorkspaceTestFixtures#withBudgetsChosen}). A test of the unchosen state calls {@code workspaceService}.
     */
    protected Workspace createWorkspace(
            String slug, String displayName, String accountLogin, AccountType accountType, User owner) {
        if (owner == null || owner.getId() == null) {
            throw new IllegalArgumentException("Owner user must be persisted before creating a workspace");
        }
        return withBudgetsChosen(
                workspaceService.createWorkspace(slug, displayName, accountLogin, accountType, owner.getId()));
    }

    private Workspace withBudgetsChosen(Workspace created) {
        return budgetChoiceWorkspaces.save(WorkspaceTestFixtures.withBudgetsChosen(created));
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
            return withBudgetsChosen(patWorkspaces.createWorkspace(request).row());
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

    protected Membership ensureMembership(Workspace workspace, User user, Membership.WorkspaceRole role) {
        return workspaceMembershipRepository
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId(user))
                .orElseGet(() -> workspaceMembershipService.createMembership(workspace, accountId(user), role));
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
