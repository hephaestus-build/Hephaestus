package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmWorkItemIndex;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositorySelectionChangedException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.ScmWorkspaceContentEraser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.events.GitLabPayloads;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectVisibility;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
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
    private TransactionTemplate transactions;

    @Autowired
    private GitLabStoppedProjectService stoppedProjects;

    @Autowired
    private ScmWorkItemIndex index;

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
    private ProjectRepository projects;

    @Autowired
    private ConnectedProjectRepository connected;

    @Autowired
    private MergeRequestRepository mergeRequests;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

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

    /** Each call is a request or a job of the workspace that it names. */
    @BeforeEach
    void callInTheNamedWorkspace() {
        stoppedProjects = fixtureSql.asWorkspaceCaller(stoppedProjects);
        monitorService = fixtureSql.asWorkspaceCaller(monitorService);
        eraser = fixtureSql.asWorkspaceCaller(eraser);
        stops = fixtureSql.asWorkspaceCaller(stops);
    }

    @AfterEach
    void forgetProjectAnswers() {
        reset(gitlab);
    }

    @Test
    void shouldReactivateTheKeptItemsAndClearTheReceiptWhenAStoppedProjectIsAddedAgain() {
        var own = gitLabWorkspace();
        var project = storedProject(own.getAccountLogin() + "/kept");
        long mergeRequestId = mergeRequest(project);
        long root = monitorAndIndex(own, project);
        long mergeRequestItem = member(own, mergeRequestId, root);

        stop(own, project);
        assertThat(stoppedProjects.getStoppedProjects(own.getId(), WorkspaceTestFixtures.sourceId(own.getId())))
                .singleElement()
                .satisfies(stopped -> {
                    assertThat(stopped.itemId()).isEqualTo(root);
                    assertThat(stopped.path()).isEqualTo(project.getPathWithNamespace());
                });
        confirmTo(own, project);
        monitorService.addRepositoryToMonitor(
                own.getWorkspaceSlug(), WorkspaceTestFixtures.sourceId(own.getId()), project.getPathWithNamespace());

        assertThat(stoppedProjects.getStoppedProjects(own.getId(), WorkspaceTestFixtures.sourceId(own.getId())))
                .isEmpty();
        assertThat(stops.find(own.getId()).orElseThrow().excludes(project.getNativeId()))
                .isFalse();
        assertThat(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), project.getPathWithNamespace()))
                .isPresent();
        assertThat(active(own, root)).isTrue();
        assertThat(member(own, mergeRequestId, root)).isEqualTo(mergeRequestItem);
    }

    @Test
    void shouldRejectTheRightItemAndReceiptOnAnotherActiveConnection() {
        var own = gitLabWorkspace();
        var project = storedProject(own.getAccountLogin() + "/kept");
        long workspaceId = own.getId();
        long source = WorkspaceTestFixtures.sourceId(workspaceId);
        long root = monitorAndIndex(own, project);
        stop(own, project);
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
                () -> stoppedProjects.removeStoppedProject(workspaceId, peer, project.getNativeId(), receipt),
                HttpStatus.NOT_FOUND);
        assertThat(stoppedProjects.getStoppedProjects(workspaceId, source))
                .extracting(GitLabStoppedProjectService.KeptProject::receipt)
                .containsExactly(receipt);
        assertThat(active(own, root)).isTrue();
    }

    @Test
    void shouldNotSpendAReplacementConnectionsReceiptOnThePreviousImport() {
        var own = gitLabWorkspace();
        var project = storedProject(own.getAccountLogin() + "/reconnected");
        long root = monitorAndIndex(own, project);
        stop(own, project);
        var previous =
                connections.findActive(own.getId(), IntegrationKind.GITLAB).orElseThrow();
        ConnectionFixtures.reachState(previous, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(previous);
        WorkspaceTestFixtures.connectGitLab(connections, own, GITLAB_URL);
        var replacementReceipt = UUID.randomUUID();
        assertThat(stops.stop(
                        own.getId(),
                        WorkspaceTestFixtures.sourceId(own.getId()),
                        project.getNativeId(),
                        replacementReceipt))
                .isTrue();

        assertThat(stoppedProjects.getStoppedProjects(own.getId(), WorkspaceTestFixtures.sourceId(own.getId())))
                .isEmpty();
        assertStatus(
                () -> stoppedProjects.removeStoppedProject(
                        own.getId(),
                        WorkspaceTestFixtures.sourceId(own.getId()),
                        project.getNativeId(),
                        replacementReceipt),
                HttpStatus.NOT_FOUND);
        assertThat(active(own, root)).isTrue();
        assertThat(stops.find(own.getId()).orElseThrow().receipt(project.getNativeId()))
                .contains(replacementReceipt);
    }

    @Test
    void shouldRefuseTheRemovalWhenItsReceiptNamesAnEarlierStopOfTheSameProject() {
        var own = gitLabWorkspace();
        var project = storedProject(own.getAccountLogin() + "/restopped");
        long root = monitorAndIndex(own, project);

        stop(own, project);
        UUID first = receipt(own, root);
        assertThat(OrganizationJobs.workspace(own.getId())
                        .call(() -> jdbc.queryForObject(
                                "SELECT public.acting_connection(?, ?)", Long.class, own.getId(), root)))
                .isNull();
        confirmTo(own, project);
        monitorService.addRepositoryToMonitor(
                own.getWorkspaceSlug(), WorkspaceTestFixtures.sourceId(own.getId()), project.getPathWithNamespace());
        assertStatus(
                () -> stoppedProjects.removeStoppedProject(
                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), project.getNativeId(), first),
                HttpStatus.NOT_FOUND);
        assertThat(OrganizationJobs.workspace(own.getId())
                        .call(() -> jdbc.queryForObject(
                                "SELECT public.acting_connection(?, ?)", Long.class, own.getId(), root)))
                .isEqualTo(WorkspaceTestFixtures.sourceId(own.getId()));
        stop(own, project);
        UUID second = receipt(own, root);

        assertThat(second).isNotEqualTo(first);
        assertStatus(
                () -> stoppedProjects.removeStoppedProject(
                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), project.getNativeId(), first),
                HttpStatus.CONFLICT);
        assertThat(active(own, root)).isTrue();
        assertThat(projects.findById(project.getId())).isPresent();

        stoppedProjects.removeStoppedProject(
                own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), project.getNativeId(), second);

        assertThat(active(own, root)).isFalse();
        assertThat(projects.findById(project.getId())).isEmpty();
        assertThat(stops.find(own.getId()).orElseThrow().excludes(project.getNativeId()))
                .isTrue();
        assertThat(stoppedProjects.getStoppedProjects(own.getId(), WorkspaceTestFixtures.sourceId(own.getId())))
                .isEmpty();
        assertThat(fixtureRows.queryForObject(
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
        var project = storedProject(own.getAccountLogin() + "/unconfirmed");
        long mergeRequestId = mergeRequest(project);
        long root = monitorAndIndex(own, project);
        long mergeRequestItem = member(own, mergeRequestId, root);
        stop(own, project);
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
                    OrganizationJobs.capture(() -> monitorService.addRepositoryToMonitor(
                            own.getWorkspaceSlug(),
                            WorkspaceTestFixtures.sourceId(own.getId()),
                            project.getPathWithNamespace())),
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
                answered.complete(confirmed(project));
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
        assertThat(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), project.getPathWithNamespace()))
                .isEmpty();
        assertThat(stops.find(own.getId()).orElseThrow().receipt(project.getNativeId()))
                .contains(stopReceipt);
        assertThat(receipt(own, root)).isEqualTo(stopReceipt);
        assertThat(active(own, root)).isTrue();
        assertThat(member(own, mergeRequestId, root)).isEqualTo(mergeRequestItem);

        stoppedProjects.removeStoppedProject(
                own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), project.getNativeId(), stopReceipt);

        assertThat(active(own, root)).isFalse();
        assertThat(projects.findById(project.getId())).isEmpty();
    }

    @Test
    void shouldRefuseTheRemovalWhenTheWorkspaceDoesNotKeepTheProjectOrHasNoGitLabConnection() {
        var own = gitLabWorkspace();
        var project = storedProject(own.getAccountLogin() + "/foreign-request");
        long root = monitorAndIndex(own, project);
        stop(own, project);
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
                        other.getId(), WorkspaceTestFixtures.sourceId(other.getId()), project.getNativeId(), receipt),
                HttpStatus.NOT_FOUND);
        assertStatus(
                () -> stoppedProjects.removeStoppedProject(
                        github.getId(), WorkspaceTestFixtures.sourceId(github.getId()), project.getNativeId(), receipt),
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
        var project = storedProject(keeping.getAccountLogin() + "/shared");
        long kept = monitorAndIndex(keeping, project);
        long removed = monitorAndIndex(removing, project);
        long monitored = monitorAndIndex(monitoring, project);

        stop(keeping, project);
        stop(removing, project);
        stoppedProjects.removeStoppedProject(
                removing.getId(),
                WorkspaceTestFixtures.sourceId(removing.getId()),
                project.getNativeId(),
                receipt(removing, removed));
        assertThat(active(removing, removed)).isFalse();
        confirmTo(removing, project);
        monitorService.addRepositoryToMonitor(
                removing.getWorkspaceSlug(),
                WorkspaceTestFixtures.sourceId(removing.getId()),
                project.getPathWithNamespace());
        assertThat(active(removing, removed)).isTrue();

        eraser.eraseWorkspaceScmMirror(monitoring.getId());
        eraser.eraseWorkspaceScmMirror(removing.getId());
        assertThat(active(monitoring, monitored)).isFalse();
        assertThat(active(removing, removed)).isFalse();
        assertThat(active(keeping, kept)).isTrue();
        assertThat(projects.findById(project.getId())).isPresent();

        eraser.eraseWorkspaceScmMirror(keeping.getId());
        assertThat(active(keeping, kept)).isFalse();
        assertThat(projects.findById(project.getId())).isEmpty();
    }

    /** Neither workspace monitors the project any more, so only the kept items of the two hold the shared source. */
    @Test
    void shouldEraseTheSharedSourceWhenTheLastTwoWorkspacesRemoveTheirKeptWorkAtTheSameTime() throws Exception {
        var first = gitLabWorkspace();
        var second = gitLabWorkspace();
        var project = storedProject(first.getAccountLogin() + "/shared");
        long mergeRequestId = mergeRequest(project);
        long firstRoot = monitorAndIndex(first, project);
        long secondRoot = monitorAndIndex(second, project);
        stop(first, project);
        stop(second, project);
        UUID firstReceipt = receipt(first, firstRoot);
        UUID secondReceipt = receipt(second, secondRoot);

        try (var executor = Executors.newSingleThreadExecutor()) {
            var held = OrganizationJobs.workspace(first.getId())
                    .call(() -> HeldTransaction.holdIn(
                            transactions,
                            jdbc,
                            () -> stoppedProjects.removeStoppedProject(
                                    first.getId(),
                                    WorkspaceTestFixtures.sourceId(first.getId()),
                                    project.getNativeId(),
                                    firstReceipt)));
            var following = CompletableFuture.runAsync(
                    OrganizationJobs.capture(() -> stoppedProjects.removeStoppedProject(
                            second.getId(),
                            WorkspaceTestFixtures.sourceId(second.getId()),
                            project.getNativeId(),
                            secondReceipt)),
                    executor);
            held.commitAfter(following);
            following.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        }

        assertThat(active(first, firstRoot)).isFalse();
        assertThat(active(second, secondRoot)).isFalse();
        assertThat(projects.findById(project.getId())).isEmpty();
        assertThat(mergeRequests.findById(mergeRequestId)).isEmpty();
    }

    /**
     * A Stop that commits while GitLab answers an Add is the later choice: the Add changes nothing, and the new receipt
     * stays. No row of the connection changes on a Stop, so the version that the Add compares does not show it.
     */
    @Test
    void shouldKeepALaterStopWhenItCommitsWhileGitLabAnswersTheAdd() throws Exception {
        var own = gitLabWorkspace();
        var project = storedProject(own.getAccountLogin() + "/stopped-again");
        long root = monitorAndIndex(own, project);
        stop(own, project);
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
                    OrganizationJobs.capture(() -> monitorService.addRepositoryToMonitor(
                            own.getWorkspaceSlug(),
                            WorkspaceTestFixtures.sourceId(own.getId()),
                            project.getPathWithNamespace())),
                    executor);
            assertThat(asked.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS))
                    .as("the Add's lookup reached GitLab")
                    .isTrue();
            assertThat(stops.stop(
                            own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), project.getNativeId(), second))
                    .isTrue();
            answered.complete(confirmed(project));
            await().atMost(TIMEOUT).until(add::isDone);
            assertThat(assertThrows(CompletionException.class, add::join).getCause())
                    .isInstanceOf(RepositorySelectionChangedException.class);
        } finally {
            answered.complete(confirmed(project));
            executor.shutdownNow();
            assertThat(executor.awaitTermination(TIMEOUT.toSeconds(), TimeUnit.SECONDS))
                    .isTrue();
        }
        assertThat(receipt(own, root)).isEqualTo(second).isNotEqualTo(first);
        assertThat(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), project.getPathWithNamespace()))
                .isEmpty();
    }

    /**
     * Another workspace adds the project while a removal decides whether the shared source is still needed. The claim is
     * held before its commit, and the removal is refused at once on the lock of the claim.
     */
    @Test
    void shouldKeepBothWorkspacesWorkAndTheStopReceiptWhenAConcurrentClaimRefusesRemoval() throws Exception {
        var removing = gitLabWorkspace();
        var claiming = gitLabWorkspace();
        var project = storedProject(removing.getAccountLogin() + "/claimed");
        long repositoryId = Objects.requireNonNull(project.getId());
        long mergeRequestId = mergeRequest(project);
        long root = monitorAndIndex(removing, project);
        stop(removing, project);
        UUID stopReceipt = receipt(removing, root);
        confirmTo(claiming, project);
        var claimed = new CountDownLatch(1);
        var releaseClaim = new CountDownLatch(1);
        var claimedRoot = new AtomicLong();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var claim = CompletableFuture.runAsync(
                    asRequestOf(
                            claiming,
                            () -> transactions.executeWithoutResult(status -> {
                                monitorService.addRepositoryToMonitor(
                                        claiming.getWorkspaceSlug(),
                                        WorkspaceTestFixtures.sourceId(claiming.getId()),
                                        project.getPathWithNamespace());
                                claimedRoot.set(activeRoot(claiming, repositoryId));
                                claimed.countDown();
                                hold(releaseClaim);
                            })),
                    executor);
            await().atMost(TIMEOUT).until(() -> claimed.getCount() == 0 || claim.isDone());
            if (claim.isDone()) claim.join();
            var removal = CompletableFuture.runAsync(
                    asRequestOf(
                            removing,
                            () -> transactions.executeWithoutResult(status -> stoppedProjects.removeStoppedProject(
                                    removing.getId(),
                                    WorkspaceTestFixtures.sourceId(removing.getId()),
                                    project.getNativeId(),
                                    stopReceipt))),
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
        assertThat(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        claiming.getId(),
                        WorkspaceTestFixtures.sourceId(claiming.getId()),
                        project.getPathWithNamespace()))
                .isPresent();
        assertThat(activeRoot(claiming, repositoryId)).isEqualTo(claimedRoot.get());
        assertThat(projects.findById(repositoryId)).isPresent();
        assertThat(mergeRequests.findById(mergeRequestId)).isPresent();
        member(claiming, mergeRequestId, claimedRoot.get());
    }

    @Test
    void shouldAllowConcurrentSourceClaimsWhenTwoWorkspacesAddTheSameProject() throws Exception {
        var owner = gitLabWorkspace();
        var first = gitLabWorkspace();
        var second = gitLabWorkspace();
        var project = storedProject(owner.getAccountLogin() + "/shared");
        long repositoryId = Objects.requireNonNull(project.getId());
        long mergeRequestId = mergeRequest(project);
        monitorAndIndex(owner, project);
        confirmTo(first, project);
        confirmTo(second, project);
        var claimed = new CountDownLatch(1);
        var releaseClaim = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var firstClaim = CompletableFuture.runAsync(
                    asRequestOf(
                            first,
                            () -> transactions.executeWithoutResult(status -> {
                                monitorService.addRepositoryToMonitor(
                                        first.getWorkspaceSlug(),
                                        WorkspaceTestFixtures.sourceId(first.getId()),
                                        project.getPathWithNamespace());
                                claimed.countDown();
                                hold(releaseClaim);
                            })),
                    executor);
            await().atMost(TIMEOUT).until(() -> claimed.getCount() == 0 || firstClaim.isDone());
            if (firstClaim.isDone()) firstClaim.join();
            var secondClaim = CompletableFuture.runAsync(
                    OrganizationJobs.capture(() -> monitorService.addRepositoryToMonitor(
                            second.getWorkspaceSlug(),
                            WorkspaceTestFixtures.sourceId(second.getId()),
                            project.getPathWithNamespace())),
                    executor);
            secondClaim.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            member(second, mergeRequestId, activeRoot(second, repositoryId));
            releaseClaim.countDown();
            firstClaim.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        } finally {
            releaseClaim.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(TIMEOUT.toSeconds(), TimeUnit.SECONDS))
                    .isTrue();
        }
        member(first, mergeRequestId, activeRoot(first, repositoryId));
        member(second, mergeRequestId, activeRoot(second, repositoryId));
    }

    @Test
    void shouldRollBackANewClaimWhenDeletionAlreadyOwnsTheSource() throws Exception {
        var removing = gitLabWorkspace();
        var claiming = gitLabWorkspace();
        var project = storedProject(removing.getAccountLogin() + "/deleting");
        long repositoryId = Objects.requireNonNull(project.getId());
        long mergeRequestId = mergeRequest(project);
        long root = monitorAndIndex(removing, project);
        stop(removing, project);
        UUID stopReceipt = receipt(removing, root);
        // GitLab confirms the project to the claim, so the claim reaches the deletion's lock.
        confirmTo(claiming, project);
        var deletionStarted = new CountDownLatch(1);
        var releaseDeletion = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            // The deletion holds the row until its transaction ends.
            var removal = CompletableFuture.runAsync(
                    asRequestOf(
                            removing,
                            () -> transactions.executeWithoutResult(status -> {
                                stoppedProjects.removeStoppedProject(
                                        removing.getId(),
                                        WorkspaceTestFixtures.sourceId(removing.getId()),
                                        project.getNativeId(),
                                        stopReceipt);
                                deletionStarted.countDown();
                                hold(releaseDeletion);
                            })),
                    executor);
            await().atMost(TIMEOUT).until(() -> deletionStarted.getCount() == 0 || removal.isDone());
            if (removal.isDone()) removal.join();
            var failure = assertThrows(
                    ConcurrencyFailureException.class,
                    () -> monitorService.addRepositoryToMonitor(
                            claiming.getWorkspaceSlug(),
                            WorkspaceTestFixtures.sourceId(claiming.getId()),
                            project.getPathWithNamespace()));
            assertLockConflict(failure);
            assertThat(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                            claiming.getId(),
                            WorkspaceTestFixtures.sourceId(claiming.getId()),
                            project.getPathWithNamespace()))
                    .isEmpty();
            assertThat(fixtureRows.queryForObject(
                            "SELECT count(*) FROM item i JOIN gitlab.project p ON p.server_id=i.server_id AND CAST(p.native_id AS text)=i.native_id WHERE i.workspace_id=? AND i.kind='gitlab.project' AND p.id=?",
                            Long.class,
                            claiming.getId(),
                            repositoryId))
                    .isZero();
            releaseDeletion.countDown();
            removal.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        } finally {
            releaseDeletion.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(TIMEOUT.toSeconds(), TimeUnit.SECONDS))
                    .isTrue();
        }
        assertThat(active(removing, root)).isFalse();
        assertThat(stoppedProjects.getStoppedProjects(
                        removing.getId(), WorkspaceTestFixtures.sourceId(removing.getId())))
                .isEmpty();
        assertThat(projects.findById(repositoryId)).isEmpty();
        assertThat(mergeRequests.findById(mergeRequestId)).isEmpty();
    }

    @Test
    void shouldRefuseToPinTheEventWhenItsSourceWasRemoved() {
        var workspace = gitLabWorkspace();
        var project = storedProject(workspace.getAccountLogin() + "/removed");
        long mergeRequestId = mergeRequest(project);
        long root = monitorAndIndex(workspace, project);
        var captured = Objects.requireNonNull(transactions.execute(status -> {
            var snapshot = GitLabPayloads.pullRequest(
                    mergeRequests.findById(mergeRequestId).orElseThrow());
            return new ScmDomainEvent.PullRequestUpdated(
                    snapshot,
                    Set.of("title"),
                    EventContext.forSync(
                            workspace.getId(), snapshot.repository(), IdentityProviderType.GITLAB, Instant.now()));
        }));
        stop(workspace, project);
        stoppedProjects.removeStoppedProject(
                workspace.getId(),
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                project.getNativeId(),
                receipt(workspace, root));
        assertThat(projects.findById(project.getId())).isEmpty();

        assertThrows(
                ObjectOptimisticLockingFailureException.class,
                asRequestOf(workspace, () -> transactions.executeWithoutResult(status -> index.onPullRequest(captured)))
                        ::run);
        assertThat(active(workspace, root)).isFalse();
    }

    private static void assertLockConflict(ConcurrencyFailureException conflict) {
        assertThat(conflict.getMostSpecificCause())
                .isInstanceOfSatisfying(
                        SQLException.class, sql -> assertThat(sql.getSQLState()).isEqualTo("55P03"));
    }

    /** Work of another request, which binds its workspace before its transaction begins. */
    private static Runnable asRequestOf(Workspace workspace, Runnable work) {
        return OrganizationJobs.workspace(workspace.getId()).call(() -> OrganizationJobs.capture(work));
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
        var rows = fixtureRows.queryForList(
                "SELECT i.id FROM item i JOIN gitlab.project p ON p.server_id=i.server_id AND CAST(p.native_id AS text)=i.native_id WHERE i.workspace_id=? AND i.kind='gitlab.project' AND p.id=? AND i.removed_at IS NULL",
                Long.class,
                workspace.getId(),
                repositoryId);
        assertThat(rows).hasSize(1);
        return Objects.requireNonNull(rows.getFirst());
    }

    private void stop(Workspace workspace, Project project) {
        monitorService.removeRepositoryFromMonitor(
                workspace.getWorkspaceSlug(),
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                project.getPathWithNamespace());
    }

    private UUID receipt(Workspace workspace, long root) {
        return stoppedProjects
                .getStoppedProjects(workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()))
                .stream()
                .filter(stopped -> stopped.itemId() == root)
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

    /** GitLab confirms the project, at its stored id and path, to the workspace's own stored token. */
    private void confirmTo(Workspace workspace, Project project) {
        answer(workspace, request -> Mono.just(ok(confirmed(project))));
    }

    private static String confirmed(Project project) {
        String path = project.getPathWithNamespace();
        return """
            {"data":{"project":{"id":"gid://gitlab/Project/%s","fullPath":"%s","name":"%s",
              "webUrl":"%s/%s","visibility":"public","group":null}}}
            """.formatted(project.getNativeId(), path, path.substring(path.lastIndexOf('/') + 1), GITLAB_URL, path);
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

    private Project storedProject(String path) {
        IdentityProvider provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, GITLAB_URL)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, GITLAB_URL)));
        var project = new Project();
        project.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        project.setServerId(Objects.requireNonNull(provider.getId()));
        project.setName(path.substring(path.lastIndexOf('/') + 1));
        project.setPathWithNamespace(path);
        project.setWebUrl(GITLAB_URL + "/" + path);
        project.setDefaultBranch("main");
        project.setVisibility(ProjectVisibility.PUBLIC);
        return projects.saveAndFlush(project);
    }

    private long mergeRequest(Project project) {
        var mergeRequest = new MergeRequest();
        mergeRequest.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        mergeRequest.setServerId(project.getServerId());
        mergeRequest.setProject(project);
        mergeRequest.setIid(1);
        mergeRequest.setTitle("Kept merge request");
        mergeRequest.setState(MergeRequest.State.OPENED);
        mergeRequest.setWebUrl(project.getWebUrl() + "/-/merge_requests/1");
        mergeRequest.setCreatedAt(Instant.now());
        mergeRequest.setUpdatedAt(Instant.now());
        return mergeRequests.saveAndFlush(mergeRequest).getId();
    }

    /** Connects the project the way the sync does and returns the workspace's item of it. */
    private long monitorAndIndex(Workspace workspace, Project project) {
        var stored = connected.saveAndFlush(ConnectedProjectFixtures.connected(workspace.getId(), project));
        OrganizationJobs.workspace(workspace.getId())
                .run(() -> syncTargets.reconcileSyncTargetIdentity(
                        stored.getId(), project.getNativeId(), project.getPathWithNamespace()));
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT i.id FROM item i JOIN gitlab.project p ON p.server_id=i.server_id AND CAST(p.native_id AS text)=i.native_id WHERE i.workspace_id=? AND i.kind='gitlab.project' AND p.id=?",
                Long.class,
                workspace.getId(),
                project.getId()));
    }

    private long member(Workspace workspace, long mergeRequestId, long root) {
        var rows = fixtureRows.queryForList(
                "SELECT DISTINCT i.id FROM item i JOIN item_connection c ON c.workspace_id=i.workspace_id AND c.item_id=i.id JOIN gitlab.merge_request m ON m.server_id=i.server_id AND CAST(m.native_id AS text)=i.native_id WHERE i.workspace_id=? AND i.kind='gitlab.merge_request' AND m.id=? AND c.parent_item_id=?"
                        + " AND removed_at IS NULL",
                Long.class,
                workspace.getId(),
                mergeRequestId,
                root);
        assertThat(rows).hasSize(1);
        return Objects.requireNonNull(rows.getFirst());
    }

    private boolean active(Workspace workspace, long itemId) {
        return Boolean.TRUE.equals(fixtureRows.queryForObject(
                "SELECT removed_at IS NULL FROM item WHERE workspace_id=? AND id=?",
                Boolean.class,
                workspace.getId(),
                itemId));
    }
}
