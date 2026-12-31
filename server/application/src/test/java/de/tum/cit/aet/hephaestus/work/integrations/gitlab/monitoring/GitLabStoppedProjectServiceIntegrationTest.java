package de.tum.cit.aet.hephaestus.work.integrations.gitlab.monitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.client.GitLabClient;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEventRecorder;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.events.RepositoryAboutToBeDeletedEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositorySelectionChangedException;
import de.tum.cit.aet.hephaestus.work.scm.workspace.ScmWorkspaceContentEraser;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.PayloadApplicationEvent;
import org.springframework.context.event.ApplicationEventMulticaster;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

class GitLabStoppedProjectServiceIntegrationTest extends BaseIntegrationTest {
    private static final String GITLAB_URL = "https://gitlab.example.test";
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Autowired
    private ApplicationEventMulticaster multicaster;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private GitLabStoppedProjectService stoppedProjects;

    @Autowired
    private ScmItemEventRecorder recorder;

    @Autowired
    private WorkspaceRepositoryMonitorService monitorService;

    @Autowired
    private ScmWorkspaceContentEraser eraser;

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ActiveGitLabStops stops;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private PullRequestRepository pulls;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ConnectionService connectionService;

    @Autowired
    private ReplaceToken tokenReplacement;

    @Autowired
    private CredentialBundleConverter credentialConverter;

    /** GitLab itself: a manual Add asks it whether the workspace's own stored token reads the project. */
    @Autowired
    private GitLabClient gitlab;

    @Autowired
    private StoredCredentials sourceCredentials;

    @AfterEach
    void forgetProjectAnswers() {
        reset(gitlab);
    }

    @Test
    void shouldReactivateTheKeptItemsAndClearTheReceiptWhenAStoppedProjectIsAddedAgain() {
        var own = gitLabWorkspace();
        var repository = repository(own.getAccountLogin() + "/kept");
        long pullId = pull(repository);
        long root = monitorAndIndex(own, repository);
        long pullItem = member(own, pullId, root);

        stop(own, repository);
        assertThat(stoppedProjects.getStoppedProjects(own.getId(), WorkspaceTestFixtures.sourceId(own.getId())))
                .singleElement()
                .satisfies(project -> {
                    assertThat(project.itemId()).isEqualTo(root);
                    assertThat(project.path()).isEqualTo(repository.getNameWithOwner());
                });
        confirmTo(own, repository);
        monitorService.addRepositoryToMonitor(
                own.getWorkspaceSlug(), WorkspaceTestFixtures.sourceId(own.getId()), repository.getNameWithOwner());

        assertThat(stoppedProjects.getStoppedProjects(own.getId(), WorkspaceTestFixtures.sourceId(own.getId())))
                .isEmpty();
        assertThat(stops.find(own.getId()).orElseThrow().excludes(repository.getNativeId()))
                .isFalse();
        assertThat(monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), repository.getNameWithOwner()))
                .isPresent();
        assertThat(active(own, root)).isTrue();
        assertThat(member(own, pullId, root)).isEqualTo(pullItem);
    }

    @Test
    void shouldRejectTheRightItemAndReceiptOnAnotherActiveConnection() {
        var own = gitLabWorkspace();
        var repository = repository(own.getAccountLogin() + "/kept");
        long workspaceId = own.getId();
        long source = WorkspaceTestFixtures.sourceId(workspaceId);
        long root = monitorAndIndex(own, repository);
        stop(own, repository);
        var receipt = receipt(own, root);
        var server = "https://peer.example.org";
        if (providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, server)
                .isEmpty()) {
            providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, server));
        }
        var other = new Connection(workspaceId, IntegrationKind.GITLAB, new GitLabConfig(server, 42L, null));
        ConnectionFixtures.reachState(other, ConnectionState.ACTIVE);
        long peer = connections.saveAndFlush(other).getId();

        assertStatus(
                () -> stoppedProjects.removeStoppedProject(workspaceId, peer, repository.getNativeId(), receipt),
                HttpStatus.NOT_FOUND);
        assertThat(stoppedProjects.getStoppedProjects(workspaceId, source))
                .extracting(GitLabStoppedProjectService.KeptProject::receipt)
                .containsExactly(receipt);
        assertThat(active(own, root)).isTrue();
    }

    @Test
    void shouldNotSpendAReplacementConnectionsReceiptOnThePreviousImport() {
        var own = gitLabWorkspace();
        var repository = repository(own.getAccountLogin() + "/reconnected");
        long root = monitorAndIndex(own, repository);
        stop(own, repository);
        var previous =
                connections.findActive(own.getId(), IntegrationKind.GITLAB).orElseThrow();
        ConnectionFixtures.reachState(previous, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(previous);
        WorkspaceTestFixtures.connectGitLab(connections, own, GITLAB_URL);
        var replacementReceipt = UUID.randomUUID();
        transactions.executeWithoutResult(status -> assertThat(stops.stop(
                        own.getId(),
                        WorkspaceTestFixtures.sourceId(own.getId()),
                        repository.getNativeId(),
                        replacementReceipt))
                .isTrue());

        assertThat(stoppedProjects.getStoppedProjects(own.getId(), WorkspaceTestFixtures.sourceId(own.getId())))
                .isEmpty();
        assertStatus(
                () -> stoppedProjects.removeStoppedProject(
                        own.getId(),
                        WorkspaceTestFixtures.sourceId(own.getId()),
                        repository.getNativeId(),
                        replacementReceipt),
                HttpStatus.NOT_FOUND);
        assertThat(active(own, root)).isTrue();
        assertThat(stops.find(own.getId()).orElseThrow().receipt(repository.getNativeId()))
                .contains(replacementReceipt);
    }

    @Test
    void shouldRefuseTheRemovalWhenItsReceiptNamesAnEarlierStopOfTheSameProject() {
        var own = gitLabWorkspace();
        var repository = repository(own.getAccountLogin() + "/restopped");
        long root = monitorAndIndex(own, repository);

        stop(own, repository);
        UUID first = receipt(own, root);
        confirmTo(own, repository);
        monitorService.addRepositoryToMonitor(
                own.getWorkspaceSlug(), WorkspaceTestFixtures.sourceId(own.getId()), repository.getNameWithOwner());
        assertStatus(
                () -> stoppedProjects.removeStoppedProject(
                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), repository.getNativeId(), first),
                HttpStatus.NOT_FOUND);
        stop(own, repository);
        UUID second = receipt(own, root);

        assertThat(second).isNotEqualTo(first);
        assertStatus(
                () -> stoppedProjects.removeStoppedProject(
                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), repository.getNativeId(), first),
                HttpStatus.CONFLICT);
        assertThat(active(own, root)).isTrue();
        assertThat(repositories.findById(repository.getId())).isPresent();

        stoppedProjects.removeStoppedProject(
                own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), repository.getNativeId(), second);

        assertThat(active(own, root)).isFalse();
        assertThat(repositories.findById(repository.getId())).isEmpty();
        assertThat(stops.find(own.getId()).orElseThrow().excludes(repository.getNativeId()))
                .isTrue();
        assertThat(stoppedProjects.getStoppedProjects(own.getId(), WorkspaceTestFixtures.sourceId(own.getId())))
                .isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT refs->>'connectionId' FROM privacy_journal WHERE entry_id = ?", Long.class, second))
                .as("a recovery finds the project's server through it, also after a disconnect")
                .isEqualTo(stops.find(own.getId()).orElseThrow().connectionId());
    }

    /**
     * An Add of a stopped project adds nothing unless GitLab confirms the project to the connection's current token:
     * GitLab names no project to the token, or it answers for a token that was replaced while the answer was on the
     * way. Either way the stop, its receipt and the kept items stay, and that receipt still removes them.
     */
    @ParameterizedTest
    @ValueSource(strings = {"DENIED", "TOKEN_REPLACED"})
    void shouldKeepTheStopAndItsReceiptWhenTheAddIsNotConfirmedToTheCurrentToken(String answer) throws Exception {
        boolean replaced = answer.equals("TOKEN_REPLACED");
        var own = gitLabWorkspace();
        var repository = repository(own.getAccountLogin() + "/unconfirmed");
        long pullId = pull(repository);
        long root = monitorAndIndex(own, repository);
        long pullItem = member(own, pullId, root);
        stop(own, repository);
        UUID stopReceipt = receipt(own, root);
        Connection before =
                connections.findActive(own.getId(), IntegrationKind.GITLAB).orElseThrow();
        String noProject = "{\"data\":{\"project\":null}}";
        var asked = new CountDownLatch(1);
        var answered = new CompletableFuture<String>();
        answer(own, request -> {
            asked.countDown();
            return Mono.fromFuture(answered).map(GitLabStoppedProjectServiceIntegrationTest::ok);
        });
        if (!replaced) answered.complete(noProject);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            var add = CompletableFuture.runAsync(
                    () -> monitorService.addRepositoryToMonitor(
                            own.getWorkspaceSlug(),
                            WorkspaceTestFixtures.sourceId(own.getId()),
                            repository.getNameWithOwner()),
                    executor);
            assertThat(asked.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS))
                    .as("the Add's lookup reached GitLab")
                    .isTrue();
            if (replaced) {
                var replacement = new BearerToken(tokenOf(own) + "-replaced", null);
                ConnectionFixtures.storeToken(
                        tokenReplacement, connections, own.getId(), IntegrationKind.GITLAB, replacement.token());
                assertThat(connectionService.findActiveBearerToken(own.getId(), IntegrationKind.GITLAB))
                        .contains(replacement);
                answered.complete(project(repository));
            }
            await().atMost(TIMEOUT).until(add::isDone);
            var failure = assertThrows(CompletionException.class, add::join);
            assertThat(failure.getCause())
                    .isInstanceOf(replaced ? RepositorySelectionChangedException.class : EntityNotFoundException.class);
        } finally {
            answered.complete(noProject);
            executor.shutdownNow();
            assertThat(executor.awaitTermination(TIMEOUT.toSeconds(), TimeUnit.SECONDS))
                    .isTrue();
        }
        if (replaced) {
            assertThat(connections
                            .findById(Objects.requireNonNull(before.getId()))
                            .orElseThrow()
                            .getVersion())
                    .as("the token was replaced on the same row")
                    .isNotEqualTo(before.getVersion());
        }
        assertThat(monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), repository.getNameWithOwner()))
                .isEmpty();
        assertThat(stops.find(own.getId()).orElseThrow().receipt(repository.getNativeId()))
                .contains(stopReceipt);
        assertThat(receipt(own, root)).isEqualTo(stopReceipt);
        assertThat(active(own, root)).isTrue();
        assertThat(member(own, pullId, root)).isEqualTo(pullItem);

        stoppedProjects.removeStoppedProject(
                own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), repository.getNativeId(), stopReceipt);

        assertThat(active(own, root)).isFalse();
        assertThat(repositories.findById(repository.getId())).isEmpty();
    }

    @Test
    void shouldRefuseTheRemovalWhenTheWorkspaceDoesNotKeepTheProjectOrHasNoGitLabConnection() {
        var own = gitLabWorkspace();
        var repository = repository(own.getAccountLogin() + "/foreign-request");
        long root = monitorAndIndex(own, repository);
        stop(own, repository);
        UUID receipt = receipt(own, root);
        var other = gitLabWorkspace();
        long installation = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        String slug = "stopped-github-" + UUID.randomUUID();
        var github = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(installation, slug).withSlug(slug),
                installation);

        assertStatus(
                () -> stoppedProjects.removeStoppedProject(
                        other.getId(),
                        WorkspaceTestFixtures.sourceId(other.getId()),
                        repository.getNativeId(),
                        receipt),
                HttpStatus.NOT_FOUND);
        assertStatus(
                () -> stoppedProjects.removeStoppedProject(
                        github.getId(),
                        WorkspaceTestFixtures.sourceId(github.getId()),
                        repository.getNativeId(),
                        receipt),
                HttpStatus.CONFLICT);
        assertThat(stoppedProjects.getStoppedProjects(other.getId(), WorkspaceTestFixtures.sourceId(other.getId())))
                .isEmpty();
        assertThat(stoppedProjects.getStoppedProjects(github.getId(), WorkspaceTestFixtures.sourceId(github.getId())))
                .isEmpty();
        assertThat(active(own, root)).isTrue();
        assertThat(receipt(own, root)).isEqualTo(receipt);
    }

    @Test
    void shouldKeepTheSharedSourceUntilItsLastReleaseAndRestoreItsItemWhenTheProjectIsAddedAgain() {
        var keeping = gitLabWorkspace();
        var removing = gitLabWorkspace();
        var monitoring = gitLabWorkspace();
        var repository = repository(keeping.getAccountLogin() + "/shared");
        long kept = monitorAndIndex(keeping, repository);
        long removed = monitorAndIndex(removing, repository);
        long monitored = monitorAndIndex(monitoring, repository);

        stop(keeping, repository);
        stop(removing, repository);
        stoppedProjects.removeStoppedProject(
                removing.getId(),
                WorkspaceTestFixtures.sourceId(removing.getId()),
                repository.getNativeId(),
                receipt(removing, removed));
        assertThat(active(removing, removed)).isFalse();
        confirmTo(removing, repository);
        monitorService.addRepositoryToMonitor(
                removing.getWorkspaceSlug(),
                WorkspaceTestFixtures.sourceId(removing.getId()),
                repository.getNameWithOwner());
        assertThat(active(removing, removed)).isTrue();

        eraser.eraseWorkspaceScmMirror(monitoring.getId());
        eraser.eraseWorkspaceScmMirror(removing.getId());
        assertThat(active(monitoring, monitored)).isFalse();
        assertThat(active(removing, removed)).isFalse();
        assertThat(active(keeping, kept)).isTrue();
        assertThat(repositories.findById(repository.getId())).isPresent();

        eraser.eraseWorkspaceScmMirror(keeping.getId());
        assertThat(active(keeping, kept)).isFalse();
        assertThat(repositories.findById(repository.getId())).isEmpty();
    }

    /** Neither workspace monitors the project any more, so only the kept items of the two hold the shared source. */
    @Test
    void shouldEraseTheSharedSourceWhenTheLastTwoWorkspacesRemoveTheirKeptWorkAtTheSameTime() throws Exception {
        var first = gitLabWorkspace();
        var second = gitLabWorkspace();
        var repository = repository(first.getAccountLogin() + "/shared");
        long pullId = pull(repository);
        long firstRoot = monitorAndIndex(first, repository);
        long secondRoot = monitorAndIndex(second, repository);
        stop(first, repository);
        stop(second, repository);
        UUID firstReceipt = receipt(first, firstRoot);
        UUID secondReceipt = receipt(second, secondRoot);

        try (var executor = Executors.newSingleThreadExecutor()) {
            var held = HeldTransaction.holdIn(
                    transactions,
                    jdbc,
                    () -> stoppedProjects.removeStoppedProject(
                            first.getId(),
                            WorkspaceTestFixtures.sourceId(first.getId()),
                            repository.getNativeId(),
                            firstReceipt));
            var following = CompletableFuture.runAsync(
                    () -> stoppedProjects.removeStoppedProject(
                            second.getId(),
                            WorkspaceTestFixtures.sourceId(second.getId()),
                            repository.getNativeId(),
                            secondReceipt),
                    executor);
            held.commitAfter(following);
            following.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        }

        assertThat(active(first, firstRoot)).isFalse();
        assertThat(active(second, secondRoot)).isFalse();
        assertThat(repositories.findById(repository.getId())).isEmpty();
        assertThat(pulls.findById(pullId)).isEmpty();
    }

    /**
     * A Stop that commits while GitLab answers an Add is the later choice: the Add changes nothing, and the new receipt
     * stays. No row of the connection changes on a Stop, so the version that the Add compares does not show it.
     */
    @Test
    void shouldKeepALaterStopWhenItCommitsWhileGitLabAnswersTheAdd() throws Exception {
        var own = gitLabWorkspace();
        var repository = repository(own.getAccountLogin() + "/stopped-again");
        long root = monitorAndIndex(own, repository);
        stop(own, repository);
        UUID first = receipt(own, root);
        UUID second = UUID.randomUUID();
        var asked = new CountDownLatch(1);
        var answered = new CompletableFuture<String>();
        answer(own, request -> {
            asked.countDown();
            return Mono.fromFuture(answered).map(GitLabStoppedProjectServiceIntegrationTest::ok);
        });
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            var add = CompletableFuture.runAsync(
                    () -> monitorService.addRepositoryToMonitor(
                            own.getWorkspaceSlug(),
                            WorkspaceTestFixtures.sourceId(own.getId()),
                            repository.getNameWithOwner()),
                    executor);
            assertThat(asked.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS))
                    .as("the Add's lookup reached GitLab")
                    .isTrue();
            assertThat(stops.stop(
                            own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), repository.getNativeId(), second))
                    .isTrue();
            answered.complete(project(repository));
            await().atMost(TIMEOUT).until(add::isDone);
            assertThat(assertThrows(CompletionException.class, add::join).getCause())
                    .isInstanceOf(RepositorySelectionChangedException.class);
        } finally {
            answered.complete(project(repository));
            executor.shutdownNow();
            assertThat(executor.awaitTermination(TIMEOUT.toSeconds(), TimeUnit.SECONDS))
                    .isTrue();
        }
        assertThat(receipt(own, root)).isEqualTo(second).isNotEqualTo(first);
        assertThat(monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), repository.getNameWithOwner()))
                .isEmpty();
    }

    /**
     * Another workspace adds the project while a removal decides whether the shared source is still needed. The
     * removal is held where it publishes that it deletes the source, after its checks; the claim is held before its
     * commit. Whether the removal waits there or on a lock the claim holds, the source must outlive it.
     */
    @Test
    void shouldKeepBothWorkspacesWorkAndTheStopReceiptWhenAConcurrentClaimRefusesRemoval() throws Exception {
        var removing = gitLabWorkspace();
        var claiming = gitLabWorkspace();
        var repository = repository(removing.getAccountLogin() + "/claimed");
        long repositoryId = Objects.requireNonNull(repository.getId());
        long pullId = pull(repository);
        long root = monitorAndIndex(removing, repository);
        stop(removing, repository);
        UUID stopReceipt = receipt(removing, root);
        confirmTo(claiming, repository);
        var claimed = new CountDownLatch(1);
        var releaseClaim = new CountDownLatch(1);
        var claimedRoot = new AtomicLong();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var claim = CompletableFuture.runAsync(
                    () -> transactions.executeWithoutResult(status -> {
                        monitorService.addRepositoryToMonitor(
                                claiming.getWorkspaceSlug(),
                                WorkspaceTestFixtures.sourceId(claiming.getId()),
                                repository.getNameWithOwner());
                        claimedRoot.set(activeRoot(claiming, repositoryId));
                        claimed.countDown();
                        hold(releaseClaim);
                    }),
                    executor);
            await().atMost(TIMEOUT).until(() -> claimed.getCount() == 0 || claim.isDone());
            if (claim.isDone()) claim.join();
            var removal = CompletableFuture.runAsync(
                    () -> transactions.executeWithoutResult(status -> stoppedProjects.removeStoppedProject(
                            removing.getId(),
                            WorkspaceTestFixtures.sourceId(removing.getId()),
                            repository.getNativeId(),
                            stopReceipt)),
                    executor);
            await().atMost(TIMEOUT).until(removal::isDone);
            var failure = assertThrows(CompletionException.class, removal::join);
            assertThat(failure.getCause())
                    .isInstanceOfSatisfying(
                            ConcurrencyFailureException.class,
                            GitLabStoppedProjectServiceIntegrationTest::assertLockConflict);
            releaseClaim.countDown();
            claim.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        } finally {
            releaseClaim.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(TIMEOUT.toSeconds(), TimeUnit.SECONDS))
                    .isTrue();
        }
        assertThat(active(removing, root)).isTrue();
        assertThat(receipt(removing, root)).isEqualTo(stopReceipt);
        assertThat(monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        claiming.getId(),
                        WorkspaceTestFixtures.sourceId(claiming.getId()),
                        repository.getNameWithOwner()))
                .isPresent();
        assertThat(activeRoot(claiming, repositoryId)).isEqualTo(claimedRoot.get());
        assertThat(repositories.findById(repositoryId)).isPresent();
        assertThat(pulls.findById(pullId)).isPresent();
        member(claiming, pullId, claimedRoot.get());
    }

    @Test
    void shouldAllowConcurrentSourceClaimsWhenTwoWorkspacesAddTheSameProject() throws Exception {
        var owner = gitLabWorkspace();
        var first = gitLabWorkspace();
        var second = gitLabWorkspace();
        var repository = repository(owner.getAccountLogin() + "/shared");
        long repositoryId = Objects.requireNonNull(repository.getId());
        long pullId = pull(repository);
        monitorAndIndex(owner, repository);
        confirmTo(first, repository);
        confirmTo(second, repository);
        var claimed = new CountDownLatch(1);
        var releaseClaim = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var firstClaim = CompletableFuture.runAsync(
                    () -> transactions.executeWithoutResult(status -> {
                        monitorService.addRepositoryToMonitor(
                                first.getWorkspaceSlug(),
                                WorkspaceTestFixtures.sourceId(first.getId()),
                                repository.getNameWithOwner());
                        claimed.countDown();
                        hold(releaseClaim);
                    }),
                    executor);
            await().atMost(TIMEOUT).until(() -> claimed.getCount() == 0 || firstClaim.isDone());
            if (firstClaim.isDone()) firstClaim.join();
            var secondClaim = CompletableFuture.runAsync(
                    () -> monitorService.addRepositoryToMonitor(
                            second.getWorkspaceSlug(),
                            WorkspaceTestFixtures.sourceId(second.getId()),
                            repository.getNameWithOwner()),
                    executor);
            secondClaim.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            member(second, pullId, activeRoot(second, repositoryId));
            releaseClaim.countDown();
            firstClaim.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        } finally {
            releaseClaim.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(TIMEOUT.toSeconds(), TimeUnit.SECONDS))
                    .isTrue();
        }
        member(first, pullId, activeRoot(first, repositoryId));
        member(second, pullId, activeRoot(second, repositoryId));
    }

    @Test
    void shouldRollBackANewClaimWhenDeletionAlreadyOwnsTheSource() throws Exception {
        var removing = gitLabWorkspace();
        var claiming = gitLabWorkspace();
        var repository = repository(removing.getAccountLogin() + "/deleting");
        long repositoryId = Objects.requireNonNull(repository.getId());
        long pullId = pull(repository);
        long root = monitorAndIndex(removing, repository);
        stop(removing, repository);
        UUID stopReceipt = receipt(removing, root);
        // GitLab confirms the project to the claim, so the claim reaches the deletion's lock.
        confirmTo(claiming, repository);
        var deletionStarted = new CountDownLatch(1);
        var releaseDeletion = new CountDownLatch(1);
        ApplicationListener<ApplicationEvent> deletionBarrier = event -> {
            if (event instanceof PayloadApplicationEvent<?> published
                    && published.getPayload() instanceof RepositoryAboutToBeDeletedEvent deleted
                    && deleted.repositoryId() == repositoryId) {
                deletionStarted.countDown();
                hold(releaseDeletion);
            }
        };
        ExecutorService executor = Executors.newSingleThreadExecutor();
        multicaster.addApplicationListener(deletionBarrier);
        try {
            var removal = CompletableFuture.runAsync(
                    () -> stoppedProjects.removeStoppedProject(
                            removing.getId(),
                            WorkspaceTestFixtures.sourceId(removing.getId()),
                            repository.getNativeId(),
                            stopReceipt),
                    executor);
            await().atMost(TIMEOUT).until(() -> deletionStarted.getCount() == 0 || removal.isDone());
            if (removal.isDone()) removal.join();
            var failure = assertThrows(
                    ConcurrencyFailureException.class,
                    () -> monitorService.addRepositoryToMonitor(
                            claiming.getWorkspaceSlug(),
                            WorkspaceTestFixtures.sourceId(claiming.getId()),
                            repository.getNameWithOwner()));
            assertLockConflict(failure);
            assertThat(monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                            claiming.getId(),
                            WorkspaceTestFixtures.sourceId(claiming.getId()),
                            repository.getNameWithOwner()))
                    .isEmpty();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM item WHERE workspace_id=? AND kind='scm.repository' AND source_id=?",
                            Long.class,
                            claiming.getId(),
                            repositoryId))
                    .isZero();
            releaseDeletion.countDown();
            removal.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        } finally {
            releaseDeletion.countDown();
            multicaster.removeApplicationListener(deletionBarrier);
            executor.shutdownNow();
            assertThat(executor.awaitTermination(TIMEOUT.toSeconds(), TimeUnit.SECONDS))
                    .isTrue();
        }
        assertThat(active(removing, root)).isFalse();
        assertThat(stoppedProjects.getStoppedProjects(
                        removing.getId(), WorkspaceTestFixtures.sourceId(removing.getId())))
                .isEmpty();
        assertThat(repositories.findById(repositoryId)).isEmpty();
        assertThat(pulls.findById(pullId)).isEmpty();
    }

    @Test
    void shouldRefuseToPinTheEventWhenItsSourceWasRemoved() {
        var workspace = gitLabWorkspace();
        var repository = repository(workspace.getAccountLogin() + "/removed");
        long pullId = pull(repository);
        long root = monitorAndIndex(workspace, repository);
        var captured = Objects.requireNonNull(transactions.execute(status -> {
            var snapshot =
                    ScmEventPayload.PullRequestData.from(pulls.findById(pullId).orElseThrow());
            return new ScmDomainEvent.PullRequestUpdated(
                    snapshot,
                    Set.of("title"),
                    EventContext.forSync(
                            workspace.getId(), snapshot.repository(), IdentityProviderType.GITLAB, Instant.now()));
        }));
        stop(workspace, repository);
        stoppedProjects.removeStoppedProject(
                workspace.getId(),
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                repository.getNativeId(),
                receipt(workspace, root));
        assertThat(repositories.findById(repository.getId())).isEmpty();

        assertThrows(
                ObjectOptimisticLockingFailureException.class,
                () -> transactions.executeWithoutResult(status -> recorder.onPullRequest(captured)));
        assertThat(active(workspace, root)).isFalse();
    }

    private static void assertLockConflict(ConcurrencyFailureException conflict) {
        assertThat(conflict.getMostSpecificCause())
                .isInstanceOfSatisfying(
                        SQLException.class, sql -> assertThat(sql.getSQLState()).isEqualTo("55P03"));
    }

    private static void hold(CountDownLatch release) {
        try {
            if (!release.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS))
                throw new IllegalStateException("Timed out waiting for the other transaction");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the other transaction", interrupted);
        }
    }

    private long activeRoot(Workspace workspace, long repositoryId) {
        var rows = jdbc.queryForList(
                "SELECT id FROM item WHERE workspace_id=? AND kind='scm.repository' AND parent_id IS NULL"
                        + " AND source_id=? AND removed_at IS NULL",
                Long.class,
                workspace.getId(),
                repositoryId);
        assertThat(rows).hasSize(1);
        return Objects.requireNonNull(rows.getFirst());
    }

    private void stop(Workspace workspace, Repository repository) {
        monitorService.removeRepositoryFromMonitor(
                workspace.getWorkspaceSlug(),
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                repository.getNameWithOwner());
    }

    private UUID receipt(Workspace workspace, long root) {
        return stoppedProjects
                .getStoppedProjects(workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()))
                .stream()
                .filter(project -> project.itemId() == root)
                .findFirst()
                .orElseThrow()
                .receipt();
    }

    private static void assertStatus(Runnable request, HttpStatus status) {
        assertThatThrownBy(request::run)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(status));
    }

    private Workspace gitLabWorkspace() {
        String slug = "stopped-" + UUID.randomUUID();
        Workspace workspace = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.gitLabPatWorkspace(slug).withSlug(slug),
                GITLAB_URL);
        // The connection stores its own token, which a manual Add sends to GitLab to confirm the project.
        Connection connection = connections
                .findActive(workspace.getId(), IntegrationKind.GITLAB)
                .orElseThrow();
        connection.setCredentials(new BearerToken(tokenOf(workspace), null), credentialConverter);
        connections.saveAndFlush(connection);
        return workspace;
    }

    /** The synthetic token stored with the workspace's connection; no real credential is read anywhere here. */
    private static String tokenOf(Workspace workspace) {
        return "synthetic-token-" + workspace.getWorkspaceSlug();
    }

    /** GitLab confirms {@code repository}, at its stored id and path, to the workspace's own stored token. */
    private void confirmTo(Workspace workspace, Repository repository) {
        answer(workspace, request -> Mono.just(ok(project(repository))));
    }

    private static String project(Repository repository) {
        String path = repository.getNameWithOwner();
        return """
            {"data":{"project":{"id":"gid://gitlab/Project/%s","fullPath":"%s","name":"%s",
              "webUrl":"%s/%s","visibility":"public","group":null}}}
            """.formatted(
                        repository.getNativeId(), path, path.substring(path.lastIndexOf('/') + 1), GITLAB_URL, path);
    }

    private static ClientResponse ok(String body) {
        return ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body)
                .build();
    }

    /** GitLab answers this workspace, if the request carries its stored token to its stored server. */
    private void answer(Workspace workspace, ExchangeFunction answers) {
        ExchangeFunction exchange = request -> {
            assertThat(request.url()).hasToString(GITLAB_URL + "/api/graphql");
            assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer " + tokenOf(workspace));
            return answers.exchange(request);
        };
        // ScriptedGitLabTransport wraps the real client. Stubbing must not read the token before the Add.
        long workspaceId = workspace.getId();
        var grant = connections
                .findByIdAndWorkspaceId(WorkspaceTestFixtures.sourceId(workspaceId), workspaceId)
                .orElseThrow()
                .fencingToken();
        doAnswer(call -> GitLabCallsFixture.answeredBy(sourceCredentials, exchange)
                        .ofWorkspace(workspaceId, grant))
                .when(gitlab)
                .ofWorkspace(workspaceId, grant);
    }

    private Repository repository(String nameWithOwner) {
        IdentityProvider provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, GITLAB_URL)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, GITLAB_URL)));
        var repository = new Repository();
        repository.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName(nameWithOwner.substring(nameWithOwner.lastIndexOf('/') + 1));
        repository.setNameWithOwner(nameWithOwner);
        repository.setHtmlUrl(GITLAB_URL + "/" + nameWithOwner);
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        return repositories.saveAndFlush(repository);
    }

    private long pull(Repository repository) {
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProviderId(repository.getProviderId());
        pull.setRepository(repository);
        pull.setNumber(1);
        pull.setTitle("Kept pull request");
        pull.setState(Issue.State.OPEN);
        pull.setHtmlUrl(repository.getHtmlUrl() + "/-/merge_requests/1");
        pull.setCreatedAt(Instant.now());
        pull.setUpdatedAt(Instant.now());
        return pulls.saveAndFlush(pull).getId();
    }

    /** Binds a monitor the way sync does and returns the workspace's repository item. */
    private long monitorAndIndex(Workspace workspace, Repository repository) {
        var monitor = monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId()));
        syncTargets.reconcileSyncTargetIdentity(
                monitor.getId(), repository.getNativeId(), repository.getNameWithOwner());
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM item WHERE workspace_id=? AND kind='scm.repository' AND source_id=?",
                Long.class,
                workspace.getId(),
                repository.getId()));
    }

    private long member(Workspace workspace, long pullId, long root) {
        var rows = jdbc.queryForList(
                "SELECT id FROM item WHERE workspace_id=? AND kind='scm.pull_request' AND source_id=? AND parent_id=?"
                        + " AND removed_at IS NULL",
                Long.class,
                workspace.getId(),
                pullId,
                root);
        assertThat(rows).hasSize(1);
        return Objects.requireNonNull(rows.getFirst());
    }

    private boolean active(Workspace workspace, long itemId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT removed_at IS NULL FROM item WHERE workspace_id=? AND id=?",
                Boolean.class,
                workspace.getId(),
                itemId));
    }
}
