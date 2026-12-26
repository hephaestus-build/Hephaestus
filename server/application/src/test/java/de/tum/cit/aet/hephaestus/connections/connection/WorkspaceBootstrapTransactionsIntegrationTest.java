package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.HumanAccountRefusedException;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.provider.BootstrapOwner;
import de.tum.cit.aet.hephaestus.connections.provider.FirstSourceRules;
import de.tum.cit.aet.hephaestus.connections.provider.SelectedRepository;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubDefaultWorkspace;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabDefaultWorkspace;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.BootstrapPeopleAdapter;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.NewWorkspaceBudget;
import de.tum.cit.aet.hephaestus.workspaces.spi.NewWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProvisioningHook;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

class WorkspaceBootstrapTransactionsIntegrationTest extends BaseIntegrationTest {
    private static final String GITLAB = "https://bootstrap.gitlab.example.test";

    @Autowired
    private ApplicationContext context;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionService connections;

    @Autowired
    private ConnectionProvisioning connect;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private PersonRemovals removals;

    @Autowired
    private PeopleRegistry people;

    @Test
    void shouldReadProviderIdentityOutsideTransactionsThenCommitTheWorkspaceAndItsCredentialTogether() {
        String group = "bootstrap-" + UUID.randomUUID();
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        var calls = new AtomicInteger();
        var service = service(group, nativeId, connect, calls);
        service.reconcile();
        var workspace = workspaces.findAllByAccountLoginIgnoreCase(group).stream()
                .findFirst()
                .orElseThrow();
        var config = (GitLabConfig) connections
                .findActiveConfig(workspace.getId(), IntegrationKind.GITLAB)
                .orElseThrow();
        assertThat(config.gitlabGroupId()).isEqualTo(42L);
        assertThat(connections
                        .findActiveBearerToken(workspace.getId(), IntegrationKind.GITLAB)
                        .orElseThrow()
                        .token())
                .isEqualTo("token-of-" + group);
        assertThat(jdbc.queryForObject(
                        "select count(*) from \"user\" where native_id = ? and login = ?", Long.class, nativeId, group))
                .isEqualTo(1L);
        assertThat(calls).hasValue(2);
        service.reconcile();
        assertThat(calls).hasValue(2);
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(group))
                .extracting(w -> w.getId())
                .containsExactly(workspace.getId());
    }

    @Test
    void shouldLeaveAMatchingWorkspaceWithoutGitLabAloneDuringTheCallAndOnRestart() {
        String group = "other-" + UUID.randomUUID();
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        var calls = new AtomicInteger();
        var service = service(
                group,
                nativeId,
                connect,
                calls,
                () -> workspaces.saveAndFlush(
                        Workspace.create(group, "Existing", group, AccountType.ORG, NewWorkspaceBudget.NOT_SET)));

        service.reconcile();
        service.reconcile();

        assertThat(calls).hasValue(2);
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(group))
                .singleElement()
                .satisfies(existing -> {
                    assertThat(existing.getDisplayName()).isEqualTo("Existing");
                    assertThat(connections.findActiveConfig(existing.getId(), IntegrationKind.GITLAB))
                            .isEmpty();
                });
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM \"user\" WHERE native_id = ? AND login = ?", Long.class, nativeId, group))
                .isZero();
    }

    @Test
    void shouldRollBackPreparedUserAndWorkspaceWhenTheConnectionWriteFails() {
        String group = "rollback-" + UUID.randomUUID();
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        var refused = mock(ConnectionProvisioning.class);
        doThrow(new IllegalStateException("write refused"))
                .when(refused)
                .withToken(anyLong(), any(), any(), any(), any());
        var service = service(group, nativeId, refused, new AtomicInteger());
        assertThatThrownBy(service::reconcile)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("write refused");
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(group)).isEmpty();
        assertThat(jdbc.queryForObject(
                        "select count(*) from \"user\" where native_id = ? and login = ?", Long.class, nativeId, group))
                .isZero();
    }

    @Test
    void shouldCreateTheDefaultWorkspaceWithThePracticesOnTheNextStartAfterAFailedCopy() {
        String group = "practices-" + UUID.randomUUID();
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        var service = service(group, nativeId, connect, new AtomicInteger());

        databaseTestUtils.withFailingCatalogCopy(
                () -> assertThatThrownBy(service::reconcile).isInstanceOf(InvalidInputException.class));
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(group)).isEmpty();

        service.reconcile();
        var workspace = workspaces.findAllByAccountLoginIgnoreCase(group).stream()
                .findFirst()
                .orElseThrow();
        assertThat(jdbc.queryForObject(
                        "select count(*) from practice where workspace_id = ? and state = 'ACTIVE'",
                        Long.class,
                        workspace.getId()))
                .isPositive();
    }

    @Test
    void shouldRefuseAnAmbientBootstrapTransactionBeforeProviderIo() {
        String group = "ambient-" + UUID.randomUUID();
        var calls = new AtomicInteger();
        var service = service(group, 123L, connect, calls);
        new TransactionTemplate(transactions)
                .executeWithoutResult(status -> assertThatThrownBy(service::reconcile)
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("cannot hold a transaction"));
        assertThat(calls).hasValue(0);
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(group)).isEmpty();
    }

    @Test
    void shouldRefuseAnErasedPatOwnerBeforeAnyLoginIsFreed() {
        databaseTestUtils.cleanDatabase();
        long providerId = gitHubProviderId();
        String reportedLogin = "held-" + UUID.randomUUID();
        long holderId = insertUser(ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE), reportedLogin);
        long erasedNativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        databaseTestUtils.erase(providerId, Long.toString(erasedNativeId), null);
        String configured = "pat-" + UUID.randomUUID();
        var service = gitHubService(configured, context.getBean(ErasedScmPeople.class), erasedNativeId, reportedLogin);

        assertThatThrownBy(service::reconcile)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("whose data was erased");

        assertThat(jdbc.queryForObject("SELECT login FROM \"user\" WHERE id=?", String.class, holderId))
                .as("no login was freed for the erased owner")
                .isEqualTo(reportedLogin);
        assertThat(userRows(erasedNativeId)).isZero();
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(configured)).isEmpty();
    }

    @Test
    void shouldReReadThePatOwnerByNativeIdWhenTheDatabaseRewroteItsLogin() {
        databaseTestUtils.cleanDatabase();
        long providerId = gitHubProviderId();
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        // The erasure commits after the bootstrap's own check: the upsert's trigger stores the tombstone, not the
        // login.
        databaseTestUtils.erase(providerId, Long.toString(nativeId), null);
        String configured = "pat-" + UUID.randomUUID();
        var service = gitHubService(configured, mock(ErasedScmPeople.class), nativeId, "reported-" + UUID.randomUUID());

        assertThatThrownBy(service::reconcile)
                .as("the owner row is found by its native ID, and the erased person takes no account")
                .isInstanceOf(HumanAccountRefusedException.class);

        assertThat(userRows(nativeId)).as("the bootstrap rolled back whole").isZero();
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(configured)).isEmpty();
    }

    @Test
    void shouldFollowTheNamedRepositoriesOfAConnectedGitHubWorkspace() {
        databaseTestUtils.cleanDatabase();
        gitHubProviderId();
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        String login = "pat-" + UUID.randomUUID();
        var repository = new SelectedRepository(4711L, login + "/course");

        gitHubService(login, context.getBean(ErasedScmPeople.class), nativeId, login, List.of(repository))
                .reconcile();

        assertThat(workspaces.findAllByAccountLoginIgnoreCase(login))
                .singleElement()
                .satisfies(created -> {
                    assertThat(connections.findActiveBearerToken(created.getId(), IntegrationKind.GITHUB))
                            .isPresent();
                    assertThat(jdbc.queryForObject(
                                    "SELECT repository_selection FROM workspace WHERE id = ?",
                                    String.class,
                                    created.getId()))
                            .isEqualTo("SELECTED");
                    assertThat(jdbc.queryForList(
                                    "SELECT native_id FROM repository_to_monitor WHERE workspace_id = ?",
                                    Long.class,
                                    created.getId()))
                            .containsExactly(repository.nativeId());
                });
    }

    @Test
    void shouldHoldNoOwnerWhileTheGitHubBootstrapWaitsForAnErasure() throws Exception {
        databaseTestUtils.cleanDatabase();
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        String login = "pat-" + UUID.randomUUID();
        var service = gitHubService(login, context.getBean(ErasedScmPeople.class), nativeId, login);

        assertOwnerFreeWhileWaiting(
                new PersonIdentity(gitHubProviderId(), Long.toString(nativeId), null), service::reconcile);

        assertThat(workspaces.findAllByAccountLoginIgnoreCase(login)).hasSize(1);
    }

    @Test
    void shouldCreateNoWorkspaceWhenTheErasureThatTheBootstrapWaitedForErasedTheOwner() {
        databaseTestUtils.cleanDatabase();
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        long providerId = gitHubProviderId();
        String login = "pat-" + UUID.randomUUID();
        var service = gitHubService(login, context.getBean(ErasedScmPeople.class), nativeId, login);

        assertThatThrownBy(() -> assertOwnerFreeWhileWaiting(
                        new PersonIdentity(providerId, Long.toString(nativeId), null),
                        service::reconcile,
                        () -> databaseTestUtils.erase(providerId, Long.toString(nativeId), null)))
                .hasCauseInstanceOf(IllegalStateException.class)
                .hasMessageContaining("whose data was erased");

        assertThat(workspaces.findAllByAccountLoginIgnoreCase(login)).isEmpty();
    }

    @Test
    void shouldHoldNoOwnerWhileTheGitLabBootstrapWaitsForAnErasure() throws Exception {
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        String group = "waits-" + UUID.randomUUID();
        long providerId = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> context.getBean(IdentityProviderLookup.Registration.class)
                        .registerIdentityProvider(IdentityProviderType.GITLAB, GITLAB)));
        var service = service(group, nativeId, connect, new AtomicInteger());

        assertOwnerFreeWhileWaiting(new PersonIdentity(providerId, Long.toString(nativeId), null), service::reconcile);

        assertThat(workspaces.findAllByAccountLoginIgnoreCase(group)).hasSize(1);
    }

    /**
     * Runs {@code bootstrap} while this thread holds the copy fence as an erasure does, and takes the owner's identity
     * key and account row once the bootstrap waits. A bootstrap that holds either one closes a deadlock.
     */
    private void assertOwnerFreeWhileWaiting(PersonIdentity owner, Runnable bootstrap) throws Exception {
        assertOwnerFreeWhileWaiting(owner, bootstrap, () -> {});
    }

    /** {@code erasure} runs in the transaction that holds the fence, before it commits. */
    private void assertOwnerFreeWhileWaiting(PersonIdentity owner, Runnable bootstrap, Runnable erasure)
            throws Exception {
        long account = people.ensureHuman(owner, "Bootstrap owner").requireAccountId();
        var thread = Executors.newSingleThreadExecutor();
        try {
            Future<?> waiting = Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
                copies.holdForErasure();
                int backend = Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                Future<?> started = thread.submit(bootstrap);
                awaitASessionBlockedBy(backend, started);
                removals.holdForErasure(List.of(owner));
                assertThat(jdbc.queryForList(
                                "SELECT id FROM account WHERE id = ? FOR UPDATE NOWAIT", Long.class, account))
                        .containsExactly(account);
                erasure.run();
                return started;
            }));
            waiting.get(30, TimeUnit.SECONDS);
        } finally {
            thread.shutdownNow();
        }
    }

    /** Reads pg_locks: pg_stat_activity would keep its first list of sessions until this transaction ends. */
    private void awaitASessionBlockedBy(int backend, Future<?> contender) {
        await().atMost(Duration.ofSeconds(30)).pollInSameThread().until(() -> {
            assertThat(contender.isDone())
                    .as("the bootstrap must wait for the erasure")
                    .isFalse();
            return Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM pg_locks WHERE NOT granted AND locktype = 'advisory'"
                            + " AND ? = ANY(pg_blocking_pids(pid)))",
                    Boolean.class,
                    backend));
        });
    }

    private long gitHubProviderId() {
        return Objects.requireNonNull(IdentityProviderFixtures.gitHub(providers).getId());
    }

    private long insertUser(long nativeId, String login) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO \"user\"(native_id,provider_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                Long.class,
                nativeId,
                gitHubProviderId(),
                login));
    }

    private long userRows(long nativeId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM \"user\" WHERE native_id=? AND provider_id=?",
                Long.class,
                nativeId,
                gitHubProviderId()));
    }

    /** The GitHub PAT bootstrap for {@code login}; this test answers for GitHub. */
    private WorkspaceProvisioningHook gitHubService(
            String login, ErasedScmPeople erasure, long reportedNativeId, String reportedLogin) {
        return gitHubService(login, erasure, reportedNativeId, reportedLogin, List.of());
    }

    private WorkspaceProvisioningHook gitHubService(
            String login,
            ErasedScmPeople erasure,
            long reportedNativeId,
            String reportedLogin,
            List<SelectedRepository> repositories) {
        Function<String, BootstrapOwner> github = asked -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            assertThat(asked).isEqualTo(login);
            return new BootstrapOwner(
                    reportedNativeId,
                    reportedLogin,
                    "Pat Owner",
                    "https://avatars.example.com/p",
                    "https://github.com/" + reportedLogin,
                    null);
        };
        var settings = new GitHubDefaultWorkspace.Settings(
                true,
                new GitHubDefaultWorkspace.Account(
                        login,
                        "pat-token",
                        repositories.stream()
                                .map(SelectedRepository::nameWithOwner)
                                .toList()));
        return new GitHubDefaultWorkspace(
                settings,
                new WorkspaceProvisioningService(
                        context.getBean(NewWorkspaces.class),
                        context.getBean(WorkspaceLookup.class),
                        context.getBean(ConnectedRepositories.class),
                        new BootstrapPeopleAdapter(context.getBean(UserRepository.class), erasure),
                        context.getBean(IdentityProviderLookup.class),
                        context.getBean(IdentityProviderLookup.Registration.class),
                        copies,
                        source(IntegrationKind.GITHUB, "https://github.com", connect, () -> {}, github, repositories),
                        context.getBean(ActiveConnections.class),
                        transactions,
                        List.of()));
    }

    private WorkspaceProvisioningHook service(
            String group, long nativeId, ConnectionProvisioning connector, AtomicInteger calls) {
        return service(group, nativeId, connector, calls, () -> {});
    }

    private WorkspaceProvisioningHook service(
            String group, long nativeId, ConnectionProvisioning connector, AtomicInteger calls, Runnable duringCall) {
        Function<String, BootstrapOwner> gitlab = asked -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            assertThat(workspaces.findAllByAccountLoginIgnoreCase(group)).isEmpty();
            calls.incrementAndGet();
            duringCall.run();
            return new BootstrapOwner(nativeId, group, "Bootstrap owner", null, null, false);
        };
        var settings = new GitLabDefaultWorkspace.Settings(
                true, new GitLabDefaultWorkspace.Account(group, "token-of-" + group, GITLAB));
        return new GitLabDefaultWorkspace(
                settings,
                new WorkspaceProvisioningService(
                        context.getBean(NewWorkspaces.class),
                        context.getBean(WorkspaceLookup.class),
                        context.getBean(ConnectedRepositories.class),
                        context.getBean(BootstrapPeople.class),
                        context.getBean(IdentityProviderLookup.class),
                        context.getBean(IdentityProviderLookup.Registration.class),
                        copies,
                        source(IntegrationKind.GITLAB, GITLAB, connector, calls::incrementAndGet, gitlab, List.of()),
                        context.getBean(ActiveConnections.class),
                        transactions,
                        List.of()));
    }

    /** Confirms every token without a provider, and connects as the real one does. */
    private static WorkspaceTokens source(
            IntegrationKind kind,
            String serverUrl,
            ConnectionProvisioning connect,
            Runnable onConfirm,
            Function<String, BootstrapOwner> owner,
            List<SelectedRepository> repositories) {
        var rules = mock(FirstSourceRules.class);
        when(rules.kind()).thenReturn(kind);
        when(rules.serverUrl(any())).thenReturn(serverUrl);
        when(rules.findOwner(any(), any(), any())).thenAnswer(call -> owner.apply(call.getArgument(2)));
        when(rules.findRepository(any(), any(), any()))
                .thenAnswer(call -> repositories.stream()
                        .filter(repository -> repository.nameWithOwner().equals(call.getArgument(2)))
                        .findFirst());
        doThrow(new AssertionError("The start of the server has no signed-in person"))
                .when(rules)
                .requireLinkedPerson(any());
        var check = mock(TokenCheck.class);
        when(check.kind()).thenReturn(kind);
        when(check.check(any())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            onConfirm.run();
            TokenCheck.Question request = call.getArgument(0);
            var config =
                    kind == IntegrationKind.GITHUB ? new GitHubPatConfig(null) : new GitLabConfig(serverUrl, 42L, null);
            return new TokenCheck.Answer.Confirmed(
                    config,
                    new TokenCheck.Account(Objects.requireNonNull(request.accountName()), AccountType.ORG),
                    List.of());
        });
        return new WorkspaceTokens(List.of(rules), new TokenChecks(List.of(check)), connect);
    }
}
