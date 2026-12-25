package de.tum.cit.aet.hephaestus.workspaces;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubApp;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OwnDoubles;
import de.tum.cit.aet.hephaestus.testconfig.OwnMock;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.StubInstallationRepositoryListing;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.common.FragmentMergingDocumentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.GitHubGraphQlFragments;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.InstallationRepositoryListing;
import de.tum.cit.aet.hephaestus.work.scm.github.workspace.GitHubDataSyncTrigger;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositoryAlreadyMonitoredException;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositoryManagementNotAllowedException;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositoryProviderNotConnectedException;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService.RepositoryRemoval;
import de.tum.cit.aet.hephaestus.work.spi.SyncProgress;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.sync.SyncJob;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobStatus;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.RepositorySyncTargets;
import de.tum.cit.aet.hephaestus.workspaces.event.MonitoredRepositoriesConfirmedEvent;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepository;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.VisibilityClass;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class WorkspaceRepositoryCoverageIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private GitHubDataSyncTrigger githubTrigger;

    @Autowired
    private SyncJobRepository syncJobs;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepositoryMonitorService workspaceRepositoryMonitorService;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private RepositoryToMonitorRepository repositoryToMonitorRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private StubInstallationRepositoryListing repositoryEnumerator;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private RepositorySyncTargets workspaceSyncTargetProvider;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private ReviewScopeRepositoryRepository reviewScopeRepositoryRepository;

    @Autowired
    private CredentialBundleConverter credentialConverter;

    /** GitHub itself is not reachable here; a token workspace's Add asks it with the token its connection stores. */
    @OwnMock
    private GitHubGraphQlClientProvider gitHubClients;

    @Autowired
    private WorkspaceScopeFilter scopeFilter;

    private static final String PAT = "synthetic-pat-token";

    private static final String GITLAB_SERVER_URL = "https://gitlab.example.com";
    private static final String INSTALLATION_REPOSITORIES =
            "https://api.github.com/installation/repositories?per_page=100";
    private static final String NEXT_REPOSITORY_PAGE = INSTALLATION_REPOSITORIES + "&page=2";
    private static final String REPOSITORY_A = """
            {"id":201,"name":"repo-a","full_name":"HephaestusTest/repo-a","private":true}
            """;
    private static final String REPOSITORY_B = """
            {"id":202,"name":"repo-b","full_name":"HephaestusTest/repo-b","private":true}
            """;
    private static final String REPOSITORY_C = """
            {"id":203,"name":"repo-c","full_name":"HephaestusTest/repo-c","private":true}
            """;

    private final long installationId = Unique.id();
    private final String org = Unique.name("HephaestusTest");
    private final String sharedName = org + "/shared-repo";

    /** The provider id of each repository that a test numbers. */
    private final Map<Long, Long> repositoryIds = new ConcurrentHashMap<>();

    @BeforeEach
    void setup() {
        repositoryEnumerator.reset();
        // Ensure GitHub IdentityProvider exists - required by
        // WorkspaceRepositoryMonitorService.ensureRepositoryFromSnapshot
        if (gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .isEmpty()) {
            IdentityProviderFixtures.provider(gitProviderRepository, IdentityProviderType.GITHUB, "https://github.com");
        }
        // GitHub confirms the shared repository, at its mirror's id, to a token workspace.
        when(gitHubClients.forConnection(anyLong(), any(), any()))
                .thenReturn(HttpGraphQlClient.builder(WebClient.builder()
                                .filter((_, _) -> Mono.just(ClientResponse.create(HttpStatus.OK)
                                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                        .body("""
                                        {"data":{"repository":{"databaseId":%d,"nameWithOwner":"%s"}}}
                                        """.formatted(id(9001L), sharedName))
                                        .build())))
                        .url("https://api.github.com/graphql")
                        .documentSource(new FragmentMergingDocumentSource(
                                List.of(
                                        new ClassPathResource("graphql/github/operations/"),
                                        new ClassPathResource("graphql/github/fragments/")),
                                List.of(".graphql", ".gql"),
                                List.of(
                                        new ClassPathResource(GitHubGraphQlFragments.ACTOR_FRAGMENTS_RESOURCE),
                                        new ClassPathResource(
                                                GitHubGraphQlFragments.COMMIT_ENRICHMENT_FIELDS_RESOURCE))))
                        .build());
    }

    @Test
    void shouldApplyInstallationEnumerationWithoutHoldingADatabaseTransaction() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        repositoryEnumerator.answers(id -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return List.of(snapshot(id(92L), org + "/outside-transaction", "outside-transaction", true));
        });

        workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(installationId, null, true);

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(RepositoryToMonitor::getNativeId)
                .containsExactly(id(92L));
    }

    @Test
    void shouldNotRestoreRepositoriesRemovedByAProviderEventWhileEnumerationWasInFlight() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository removed = persistGitHubRepository(id(95L), org + "/removed-during-read");
        monitorWithScope(workspace, removed.getNameWithOwner(), removed.getNativeId());
        Connection connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        Long version = connection.getVersion();
        repositoryEnumerator.answers(id -> {
            workspaceRepositoryMonitorService.removeRepositoryMonitorsForInstallation(
                    installationId, List.of(new RepositoryRemoval(removed.getNativeId(), removed.getNameWithOwner())));
            assertThat(connectionRepository
                            .findById(connection.getId())
                            .orElseThrow()
                            .getVersion())
                    .isGreaterThan(version);
            return List.of(
                    snapshot(id(95L), removed.getNameWithOwner(), removed.getName(), true),
                    snapshot(id(96L), org + "/stale-add", "stale-add", false));
        });

        workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(installationId, null, true);

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(removed.getNameWithOwner()))
                .isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(org + "/stale-add")).isEmpty();
    }

    @Test
    void shouldFenceARemovalOfARepositoryThatHasNoMonitorYet() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository retained = persistGitHubRepository(id(97L), org + "/already-present");
        monitorWithScope(workspace, retained.getNameWithOwner(), retained.getNativeId());
        repositoryEnumerator.answers(id -> {
            workspaceRepositoryMonitorService.removeRepositoryMonitorsForInstallation(
                    installationId, List.of(new RepositoryRemoval(id(98L), org + "/revoked-before-discovery")));
            return List.of(
                    snapshot(id(97L), retained.getNameWithOwner(), retained.getName(), true),
                    snapshot(id(98L), org + "/revoked-before-discovery", "revoked-before-discovery", true));
        });
        assertThat(workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(
                        installationId, null, true))
                .isFalse();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(RepositoryToMonitor::getNativeId)
                .containsExactly(id(97L));
        assertThat(repositoryRepository.findByNameWithOwner(org + "/revoked-before-discovery"))
                .isEmpty();
    }

    @Test
    void shouldNotRemoveARepositoryAddedByAProviderEventDuringEnumeration() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository retained = persistGitHubRepository(id(99L), org + "/existing-before-event");
        monitorWithScope(workspace, retained.getNameWithOwner(), retained.getNativeId());
        repositoryEnumerator.answers(id -> {
            workspaceRepositoryMonitorService.ensureRepositoryAndMonitorFromSnapshot(
                    installationId,
                    snapshot(id(100L), org + "/added-during-read", "added-during-read", true),
                    databaseTime());
            return List.of(snapshot(id(99L), retained.getNameWithOwner(), retained.getName(), true));
        });
        assertThat(workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(
                        installationId, null, true))
                .isFalse();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(RepositoryToMonitor::getNativeId)
                .containsExactlyInAnyOrder(id(99L), id(100L));
    }

    @Test
    void shouldDiscardEnumerationWhenTheWorkspaceIsPausedDuringTheCall() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        repositoryEnumerator.answers(id -> {
            lifecycle.suspendWorkspace(workspace.getWorkspaceSlug());
            return List.of(snapshot(id(101L), org + "/after-workspace-pause", "after-workspace-pause", true));
        });
        assertThat(workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(
                        installationId, null, true))
                .isFalse();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(org + "/after-workspace-pause"))
                .isEmpty();
    }

    @Test
    void shouldDiscardEnumerationWhenErasureDeletesItsConnection() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Connection connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        repositoryEnumerator.answers(id -> {
            connectionRepository.deleteById(connection.getId());
            return List.of(snapshot(id(102L), org + "/after-connection-erasure", "after-connection-erasure", true));
        });
        assertThat(workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(
                        installationId, null, true))
                .isFalse();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(org + "/after-connection-erasure"))
                .isEmpty();
    }

    @Test
    void shouldRecordIncompleteDiscoveryAsAWarningOnItsActualSyncJob() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Connection connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        repositoryEnumerator.returns(List.of());
        githubTrigger.syncOnStartup(workspace.getId(), true);
        var job = syncJobs.findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByCreatedAtDesc(
                        workspace.getId(), connection.getId(), Set.of(SyncJobStatus.SUCCEEDED_WITH_WARNINGS))
                .orElseThrow();
        assertThat(job.getProgress())
                .containsEntry(SyncProgress.KEY_CURRENT_STEP, "Repository discovery did not finish.");
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("incompleteRepositoryListings")
    void shouldKeepTheMonitorAndMirrorWhenRepositoryDiscoveryCannotFinish(
            String firstPage, @Nullable String secondPage) {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository mirror = persistGitHubRepository(id(202L), org + "/repo-b");
        RepositoryToMonitor monitor = monitorWithScope(workspace, mirror.getNameWithOwner(), mirror.getNativeId());
        var requests = answerInstallationRepositoryPages(firstPage, secondPage);

        githubTrigger.syncOnStartup(workspace.getId(), false);

        assertThat(requests)
                .containsExactlyElementsOf(
                        secondPage == null
                                ? List.of(INSTALLATION_REPOSITORIES)
                                : List.of(INSTALLATION_REPOSITORIES, NEXT_REPOSITORY_PAGE));
        assertMonitorAndMirrorKept(monitor, mirror);
        var job = repositoryDiscoveryJob(workspace);
        assertThat(job.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
        assertThat(job.getProgress())
                .containsEntry(SyncProgress.KEY_CURRENT_STEP, "Repository discovery did not finish.");
    }

    private static Stream<Arguments> incompleteRepositoryListings() {
        return Stream.of(
                Arguments.of(Named.of("the next page has no body", listing(2, REPOSITORY_A)), ""),
                Arguments.of(Named.of("the terminal page leaves the count short", listing(2, REPOSITORY_A)), null),
                Arguments.of(
                        Named.of("one repository repeats across two pages", listing(2, REPOSITORY_A)),
                        listing(2, REPOSITORY_A)),
                Arguments.of(
                        Named.of("the reported total changes between pages", listing(2, REPOSITORY_A)),
                        listing(3, REPOSITORY_C)),
                Arguments.of(
                        Named.of("a later page omits the repository array", listing(1, REPOSITORY_A)),
                        "{\"total_count\":1}"),
                Arguments.of(
                        Named.of("a later page omits the total", listing(2, REPOSITORY_A)),
                        "{\"repositories\":[" + REPOSITORY_C + "]}"),
                Arguments.of(Named.of("a repository has an invalid provider ID", listing(2, REPOSITORY_A, """
                                {"id":0,"name":"repo-c","full_name":"HephaestusTest/repo-c","private":true}
                                """)), null),
                Arguments.of(Named.of("a repository has no full name", listing(2, REPOSITORY_A, """
                                {"id":202,"name":"repo-b","private":true}
                                """)), null),
                Arguments.of(Named.of("a complete empty listing", listing(0)), null));
    }

    @Test
    void shouldKeepTheMonitorAndMirrorWhenACompleteListingIncludesTheRepository() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository mirror = persistGitHubRepository(id(202L), org + "/repo-b");
        RepositoryToMonitor monitor = monitorWithScope(workspace, mirror.getNameWithOwner(), mirror.getNativeId());
        var requests = answerInstallationRepositoryPages(listing(2, REPOSITORY_A), listing(2, REPOSITORY_B));

        githubTrigger.syncOnStartup(workspace.getId(), false);

        assertThat(requests).containsExactly(INSTALLATION_REPOSITORIES, NEXT_REPOSITORY_PAGE);
        assertThat(repositoryDiscoveryJob(workspace).getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
        assertMonitorAndMirrorKept(monitor, mirror);
    }

    @Test
    void shouldRemoveTheMonitorWhenACompleteListingOmitsTheRepository() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository mirror = persistGitHubRepository(id(202L), org + "/repo-b");
        RepositoryToMonitor monitor = monitorWithScope(workspace, mirror.getNameWithOwner(), mirror.getNativeId());
        var requests = answerInstallationRepositoryPages(listing(1, REPOSITORY_A), null);

        githubTrigger.syncOnStartup(workspace.getId(), false);

        assertThat(requests).containsExactly(INSTALLATION_REPOSITORIES);
        assertThat(repositoryDiscoveryJob(workspace).getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
        assertThat(repositoryToMonitorRepository.findById(monitor.getId())).isEmpty();
    }

    private static String listing(int totalCount, String... repositories) {
        return "{\"total_count\":%d,\"repositories\":[%s]}".formatted(totalCount, String.join(",", repositories));
    }

    private long id(long number) {
        return repositoryIds.computeIfAbsent(number, _ -> Unique.gitHubId());
    }

    /** The listing with the organization and the repository ids of this test. */
    private String own(String page) {
        String own = page.replace("HephaestusTest/", org + "/");
        for (long number : List.of(201L, 202L, 203L)) own = own.replace("\"id\":" + number, "\"id\":" + id(number));
        return own;
    }

    private List<String> answerInstallationRepositoryPages(String firstPage, @Nullable String secondPage) {
        var tokens = mock(GitHubApp.class);
        when(tokens.isAppConfigured()).thenReturn(true);
        var requests = new ArrayList<String>();
        ExchangeFilterFunction github = (request, _) -> {
            String url = request.url().toString();
            requests.add(url);
            var response = ClientResponse.create(HttpStatus.OK)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
            if (url.equals(INSTALLATION_REPOSITORIES)) {
                if (secondPage != null) {
                    response.header(HttpHeaders.LINK, "<" + NEXT_REPOSITORY_PAGE + ">; rel=\"next\"");
                }
                return Mono.just(response.body(own(firstPage)).build());
            }
            if (url.equals(NEXT_REPOSITORY_PAGE) && secondPage != null) {
                return Mono.just(
                        secondPage.isEmpty()
                                ? response.build()
                                : response.body(own(secondPage)).build());
            }
            throw new AssertionError("Unexpected installation repository request " + url);
        };
        var enumerator = new InstallationRepositoryListing(
                tokens,
                GitHubCallsFixture.over(github, "synthetic-installation-token"),
                new GitHubExceptionClassifier(new SimpleMeterRegistry()));
        repositoryEnumerator.answers(enumerator::enumerate);
        return requests;
    }

    private SyncJob repositoryDiscoveryJob(Workspace workspace) {
        var connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        return syncJobs.findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByCreatedAtDesc(
                        workspace.getId(), connection.getId(), SyncJobStatus.TERMINAL)
                .orElseThrow();
    }

    private void assertMonitorAndMirrorKept(RepositoryToMonitor monitor, Repository mirror) {
        assertThat(repositoryToMonitorRepository.findById(monitor.getId())).isPresent();
        assertThat(repositoryRepository.findById(mirror.getId())).isPresent();
        assertThat(repositoryToMonitorRepository.findSourceRepositoryIdsOfMonitor(monitor.getId()))
                .containsExactly(mirror.getId());
    }

    @Test
    void shouldRefuseInstallationEnumerationBeforeProviderIoWhenTheCallerHoldsATransaction() {
        persistWorkspace(RepositorySelection.ALL);
        var calls = new AtomicInteger();
        repositoryEnumerator.answers(id -> {
            calls.incrementAndGet();
            return List.of();
        });

        transactionTemplate.executeWithoutResult(status -> assertThatThrownBy(
                        () -> workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(
                                installationId, null, true))
                .isInstanceOf(IllegalTransactionStateException.class));
        assertThat(calls).hasValue(0);
    }

    @Test
    void shouldLetAnotherReplicaDisconnectAndReconnectDuringEnumerationAndDiscardTheOldGeneration() throws Exception {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository retained = persistGitHubRepository(id(93L), org + "/retained");
        RepositoryToMonitor monitor = monitorWithScope(workspace, retained.getNameWithOwner(), retained.getNativeId());
        Connection connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        long generation = connection.getLifecycleGeneration();
        var requested = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        repositoryEnumerator.answers(id -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            requested.countDown();
            awaitRelease(release);
            return List.of(snapshot(id(94L), org + "/obsolete-response", "obsolete-response", false));
        });
        try (var replica = Executors.newSingleThreadExecutor()) {
            var enumeration =
                    replica.submit(() -> workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(
                            installationId, null, true));
            try {
                assertThat(requested.await(20, SECONDS)).isTrue();
                // This session represents a second server: both authority rows remain writable during I/O.
                transactionTemplate.executeWithoutResult(status -> {
                    assertThat(jdbc.queryForObject(
                                    "SELECT id FROM workspace WHERE id=? FOR UPDATE NOWAIT",
                                    Long.class,
                                    workspace.getId()))
                            .isEqualTo(workspace.getId());
                    assertThat(jdbc.queryForObject(
                                    "SELECT id FROM connection WHERE id=? FOR UPDATE NOWAIT",
                                    Long.class,
                                    connection.getId()))
                            .isEqualTo(connection.getId());
                });
                ConnectionFixtures.end(connectionLifecycle, connection);
                Connection disconnected =
                        connectionRepository.findById(connection.getId()).orElseThrow();
                ConnectionFixtures.connect(connectionLifecycle, disconnected);
                Connection reconnected =
                        connectionRepository.findById(connection.getId()).orElseThrow();
                assertThat(reconnected.getState()).isEqualTo(ConnectionState.ACTIVE);
                assertThat(reconnected.getLifecycleGeneration()).isGreaterThan(generation);
            } finally {
                release.countDown();
            }
            enumeration.get(20, SECONDS);
        }
        assertThat(repositoryToMonitorRepository.findById(monitor.getId())).isPresent();
        assertThat(repositoryRepository.findById(retained.getId())).isPresent();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(RepositoryToMonitor::getNativeId)
                .containsExactly(id(93L));
        assertThat(repositoryRepository.findByNameWithOwner(org + "/obsolete-response"))
                .isEmpty();
    }

    @Test
    void shouldReconcileMonitorsForInstallation() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        repositoryToMonitorRepository.save(buildMonitor(workspace, org + "/Orphaned"));

        repositoryEnumerator.returns(List.of(
                snapshot(id(1L), org + "/demo-repository", "demo-repository", true),
                snapshot(id(2L), org + "/payload-fixture-repo-renamed", "payload-fixture-repo-renamed", false)));

        // Use deferSync=true to prevent async syncs from running during test
        workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(installationId, null, true);

        List<RepositoryToMonitor> monitors = repositoryToMonitorRepository.findByWorkspaceId(workspace.getId());
        assertThat(monitors)
                .extracting(RepositoryToMonitor::getNameWithOwner)
                .containsExactlyInAnyOrder(org + "/demo-repository", org + "/payload-fixture-repo-renamed");
        assertThat(repositoryRepository.findByNameWithOwner(org + "/demo-repository"))
                .isPresent();
        assertThat(repositoryRepository.findByNameWithOwner(org + "/payload-fixture-repo-renamed"))
                .isPresent();
        assertThat(repositoryRepository.findByNameWithOwner(org + "/Orphaned")).isEmpty();
        assertThat(monitoringChanges(workspace)).isNotEmpty();
        events.clear();

        workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(installationId, null, true);

        assertThat(monitoringChanges(workspace))
                .as("A comparison that finds the same repositories must not end the running answers of the workspace")
                .isEmpty();
        assertThat(events.of(
                        MonitoredRepositoriesConfirmedEvent.class,
                        MonitoredRepositoriesConfirmedEvent::workspaceId,
                        workspace.getId()))
                .hasSize(2);
    }

    private List<RepositoryMonitoringChangedEvent> monitoringChanges(Workspace workspace) {
        return events.of(
                RepositoryMonitoringChangedEvent.class,
                RepositoryMonitoringChangedEvent::workspaceId,
                workspace.getId());
    }

    @Test
    void shouldRespectSelectedInstallations() {
        Workspace workspace = persistWorkspace(RepositorySelection.SELECTED);

        repositoryEnumerator.returns(List.of(snapshot(id(3L), org + "/HelloWorld", "HelloWorld", true)));

        // Use deferSync=true to prevent async syncs from running during test
        workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(installationId, null, true);

        List<RepositoryToMonitor> monitors = repositoryToMonitorRepository.findByWorkspaceId(workspace.getId());
        assertThat(monitors).extracting(RepositoryToMonitor::getNameWithOwner).containsExactly(org + "/HelloWorld");
    }

    @Test
    void caseChangedRepositoryKeepsItsMonitorAndMirrorAcrossReconciliations() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository mirror = persistGitHubRepository(id(77L), org + "/explainer");
        RepositoryToMonitor monitor = monitorWithScope(workspace, org + "/explainer", id(77L));
        repositoryEnumerator.returns(List.of(snapshot(id(77L), org + "/explAIner", "explAIner", false)));

        workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(installationId, null, true);
        workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(installationId, null, true);

        assertRenamedInPlace(workspace, monitor, mirror, org + "/explAIner");
    }

    @Test
    void renamedRepositoryKeepsItsMonitorMirrorAndReviewScope() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository mirror = persistGitHubRepository(id(78L), org + "/old-name");
        RepositoryToMonitor monitor = monitorWithScope(workspace, org + "/old-name", id(78L));
        repositoryEnumerator.returns(List.of(snapshot(id(78L), org + "/new-name", "new-name", false)));

        workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(installationId, null, true);

        assertRenamedInPlace(workspace, monitor, mirror, org + "/new-name");
    }

    @Test
    void shouldKeepButNotSyncAMonitoredRepositoryWhoseNewNameIsOutsideTheAllowList() {
        String renamedOrg = Unique.name("RenamedOrganization");
        String outside = renamedOrg + "/moved";
        String neverMonitored = renamedOrg + "/never-monitored";
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository mirror = persistGitHubRepository(id(79L), org + "/moved");
        RepositoryToMonitor monitor = monitorWithScope(workspace, mirror.getNameWithOwner(), mirror.getNativeId());
        assertThat(repositorySyncTargets(workspace)).containsExactly(monitor.getId());
        allowOnly(org);
        repositoryEnumerator.returns(List.of(
                snapshot(id(79L), outside, "moved", true), snapshot(id(80L), neverMonitored, "never-monitored", true)));

        workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(installationId, null, true);
        workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(installationId, null, true);

        assertRenamedInPlace(workspace, monitor, mirror, outside);
        assertThat(repositorySyncTargets(workspace)).isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(neverMonitored)).isEmpty();

        // The operator adds the new name to the list: the same monitor syncs again.
        allowOnly(org, renamedOrg);
        assertThat(repositorySyncTargets(workspace)).containsExactly(monitor.getId());
    }

    /** For this test, the operator lets only {@code organizations} sync. */
    private void allowOnly(String... organizations) {
        var settings = new SyncSchedulerProperties(
                false,
                7,
                "0 0 3 * * *",
                15,
                null,
                new SyncSchedulerProperties.FilterProperties(Set.of(organizations), Set.of()));
        OwnDoubles.use(scopeFilter, new WorkspaceScopeFilter(settings, List.of()));
    }

    private List<Long> repositorySyncTargets(Workspace workspace) {
        return workspaceSyncTargetProvider.getSyncTargetsForScope(workspace.getId()).stream()
                .map(SyncTargetProvider.SyncTarget::id)
                .toList();
    }

    @Test
    void shouldRemoveAMonitoredRepositoryOutsideTheAllowListWhenTheInstallationNoLongerListsIt() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository mirror = persistGitHubRepository(id(79L), Unique.name("RenamedOrganization") + "/moved");
        RepositoryToMonitor monitor = monitorWithScope(workspace, mirror.getNameWithOwner(), mirror.getNativeId());
        allowOnly(org);
        repositoryEnumerator.returns(List.of(snapshot(id(81L), org + "/other", "other", true)));

        workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(installationId, null, true);

        assertThat(repositoryToMonitorRepository.findById(monitor.getId())).isEmpty();
        assertThat(repositoryRepository.findById(mirror.getId())).isEmpty();
    }

    @Test
    void delayedPrivateInstallationSnapshotCannotClearARecordedAccessLoss() {
        Workspace workspace = persistWorkspace(RepositorySelection.SELECTED);
        Repository mirror = persistGitHubRepository(id(78L), org + "/current");
        RepositoryToMonitor monitor = monitorWithScope(workspace, mirror.getNameWithOwner(), mirror.getNativeId());
        var captured = workspaceSyncTargetProvider
                .beginRepositoryReads(workspace.getId(), mirror.getProviderId())
                .forRepository(mirror.getNativeId());
        var queued = snapshot(mirror.getNativeId(), org + "/old-path", "old-path", true);

        workspaceSyncTargetProvider.recordRepositoryLoss(captured);
        var loss = repositoryToMonitorRepository.findById(monitor.getId()).orElseThrow();
        assertThat(loss.getUnavailableSince()).isAfter(captured.requestedAt());
        assertThat(loss.getUnavailableRetryAt()).isNotNull();

        workspaceRepositoryMonitorService.ensureRepositoryAndMonitorFromSnapshot(
                installationId, queued, captured.requestedAt());

        var retained = repositoryToMonitorRepository.findById(monitor.getId()).orElseThrow();
        assertThat(retained.getUnavailableSince()).isEqualTo(loss.getUnavailableSince());
        assertThat(retained.getUnavailableRetryAt()).isEqualTo(loss.getUnavailableRetryAt());
        assertThat(retained.getNameWithOwner()).isEqualTo(mirror.getNameWithOwner());
        assertThat(repositoryRepository.findById(mirror.getId())).hasValueSatisfying(current -> {
            assertThat(current.getNameWithOwner()).isEqualTo(mirror.getNameWithOwner());
            assertThat(current.getVisibility()).isEqualTo(Repository.Visibility.PRIVATE);
        });
    }

    @Test
    void shouldMonitorAListedRepositoryAtThePathOfAnOlderCopy() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository holder = persistGitHubRepository(id(85L), org + "/taken");
        repositoryEnumerator.returns(List.of(
                snapshot(id(86L), org + "/taken", "taken", false), snapshot(id(87L), org + "/free", "free", false)));

        workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(installationId, null, true);

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(RepositoryToMonitor::getNativeId, RepositoryToMonitor::getNameWithOwner)
                .containsExactlyInAnyOrder(tuple(id(86L), org + "/taken"), tuple(id(87L), org + "/free"));
        assertThat(repositoryRepository.findByNameWithOwner(org + "/taken"))
                .hasValueSatisfying(
                        repository -> assertThat(repository.getNativeId()).isEqualTo(id(86L)));
        assertThat(repositoryRepository.findById(holder.getId())).hasValueSatisfying(repository -> {
            assertThat(repository.getNativeId()).isEqualTo(id(85L));
            assertThat(repository.getNameWithOwner()).isEqualTo(org + "/taken~" + id(85L));
        });
    }

    @Test
    void reusedPathReplacesTheMonitorOfTheRepositoryThatLeftIt() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository departed = persistGitHubRepository(id(80L), org + "/reused");
        RepositoryToMonitor previous = buildMonitor(workspace, org + "/reused");
        previous.setNativeId(id(80L));
        previous = repositoryToMonitorRepository.saveAndFlush(previous);
        repositoryEnumerator.returns(List.of(snapshot(id(81L), org + "/reused", "reused", false)));

        workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(installationId, null, true);

        assertThat(repositoryToMonitorRepository.findById(previous.getId())).isEmpty();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .singleElement()
                .satisfies(current -> {
                    assertThat(current.getNameWithOwner()).isEqualTo(org + "/reused");
                    assertThat(current.getNativeId()).isEqualTo(id(81L));
                });
        assertThat(repositoryRepository.findById(departed.getId())).isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(org + "/reused"))
                .hasValueSatisfying(current -> assertThat(current.getNativeId()).isEqualTo(id(81L)));
    }

    @Test
    void shouldKeepTheMonitorAndRepositoryWhenAnInstallationRemovalOmitsItsNativeId() {
        Workspace workspace = persistWorkspace(RepositorySelection.SELECTED);
        Repository mirror = persistGitHubRepository(id(84L), org + "/kept");
        RepositoryToMonitor monitor = monitorWithScope(workspace, org + "/kept", id(84L));

        workspaceRepositoryMonitorService.removeRepositoryMonitorsForInstallation(
                installationId, List.of(new RepositoryRemoval(null, org + "/kept")));

        assertThat(repositoryToMonitorRepository.findById(monitor.getId())).isPresent();
        assertThat(repositoryRepository.findById(mirror.getId())).isPresent();
    }

    /** Its workspace is the last user, so an accepted removal would erase the repository. */
    @Test
    void shouldLeaveARefusedRemovalToTheFirstSyncOfTheNextInstallation() {
        long nextInstallationId = Unique.id();
        Workspace workspace = persistWorkspace(RepositorySelection.SELECTED);
        Repository removed = persistGitHubRepository(id(85L), org + "/removed-too-late");
        RepositoryToMonitor monitor = monitorWithScope(workspace, removed.getNameWithOwner(), id(85L));
        ConnectionFixtures.end(
                connectionLifecycle,
                connectionRepository
                        .findActive(workspace.getId(), IntegrationKind.GITHUB)
                        .orElseThrow());

        workspaceRepositoryMonitorService.removeRepositoryMonitorsForInstallation(
                installationId, List.of(new RepositoryRemoval(id(85L), removed.getNameWithOwner())));

        assertThat(repositoryToMonitorRepository.findById(monitor.getId())).isPresent();
        assertThat(repositoryRepository.findById(removed.getId())).isPresent();

        Connection next = new Connection(
                workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(nextInstallationId, null));
        ConnectionFixtures.reachState(next, ConnectionState.ACTIVE);
        connectionRepository.saveAndFlush(next);
        repositoryEnumerator.answers(id -> List.of(snapshot(id(86L), org + "/covered", "covered", true)));

        assertThat(workspaceRepositoryMonitorService.ensureAllInstallationRepositoriesCovered(
                        nextInstallationId, null, true))
                .isTrue();

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(RepositoryToMonitor::getNativeId)
                .containsExactly(id(86L));
        assertThat(repositoryRepository.findById(removed.getId())).isEmpty();
    }

    @Test
    void repositoryRemovalNamesTheMonitorByItsId() {
        Workspace workspace = persistWorkspace(RepositorySelection.SELECTED);
        RepositoryToMonitor renamedAway = buildMonitor(workspace, org + "/stale-name");
        renamedAway.setNativeId(id(82L));
        renamedAway = repositoryToMonitorRepository.saveAndFlush(renamedAway);
        RepositoryToMonitor reusedPath = buildMonitor(workspace, org + "/shared-path");
        reusedPath.setNativeId(id(83L));
        reusedPath = repositoryToMonitorRepository.saveAndFlush(reusedPath);

        workspaceRepositoryMonitorService.removeRepositoryMonitorsForInstallation(
                installationId, List.of(new RepositoryRemoval(id(82L), org + "/current-name")));
        workspaceRepositoryMonitorService.removeRepositoryMonitorsForInstallation(
                installationId, List.of(new RepositoryRemoval(id(84L), org + "/shared-path")));

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(RepositoryToMonitor::getId)
                .containsExactly(reusedPath.getId());
        assertThat(repositoryToMonitorRepository.findById(renamedAway.getId())).isEmpty();
    }

    @Test
    void identityReconciliationDoesNotTakeAnIdOrPathAnotherMonitorHolds() {
        Workspace workspace = persistGitHubTokenWorkspace();
        RepositoryToMonitor holder = buildMonitor(workspace, org + "/held");
        holder.setNativeId(id(90L));
        holder = repositoryToMonitorRepository.saveAndFlush(holder);
        RepositoryToMonitor other = buildMonitor(workspace, org + "/other");
        other.setNativeId(id(91L));
        other = repositoryToMonitorRepository.saveAndFlush(other);
        RepositoryToMonitor unresolved =
                repositoryToMonitorRepository.saveAndFlush(buildMonitor(workspace, org + "/new"));

        workspaceSyncTargetProvider.reconcileSyncTargetIdentity(other.getId(), id(91L), org + "/held");
        workspaceSyncTargetProvider.reconcileSyncTargetIdentity(unresolved.getId(), id(90L), org + "/new");

        assertThat(repositoryToMonitorRepository.findById(other.getId()))
                .hasValueSatisfying(
                        monitor -> assertThat(monitor.getNameWithOwner()).isEqualTo(org + "/other"));
        assertThat(repositoryToMonitorRepository.findById(unresolved.getId()))
                .hasValueSatisfying(monitor -> assertThat(monitor.getNativeId()).isEqualTo(id(99999L)));
        assertThat(repositoryToMonitorRepository.findById(holder.getId()))
                .hasValueSatisfying(monitor -> assertThat(monitor.getNativeId()).isEqualTo(id(90L)));
    }

    @Test
    void tokenWorkspaceRefusesToMonitorARepositoryItAlreadyMonitorsUnderAnotherPath() {
        Workspace workspace = persistGitHubTokenWorkspace();
        persistRepository(IdentityProviderType.GITHUB, "https://github.com", id(9001L));
        RepositoryToMonitor existing = buildMonitor(workspace, org + "/previous-name");
        existing.setNativeId(id(9001L));
        existing = repositoryToMonitorRepository.saveAndFlush(existing);

        assertThatThrownBy(() -> workspaceRepositoryMonitorService.addRepositoryToMonitor(
                        workspace.getWorkspaceSlug(), sharedName))
                .isInstanceOf(RepositoryAlreadyMonitoredException.class);
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(RepositoryToMonitor::getId)
                .containsExactly(existing.getId());
    }

    @Test
    void shouldKeepANameHolderWhenTheInstallationReportsARecreatedRepository() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        RepositoryToMonitor holder = buildMonitor(workspace, sharedName);
        holder.setNativeId(id(90L));
        var checkpoint = Instant.parse("2025-01-03T10:11:12Z");
        holder.setRepositorySyncedAt(checkpoint);
        holder = repositoryToMonitorRepository.saveAndFlush(holder);

        workspaceRepositoryMonitorService.ensureRepositoryAndMonitorFromSnapshot(
                installationId, snapshot(id(9001L), sharedName, "shared", true), databaseTime());
        workspaceRepositoryMonitorService.ensureRepositoryAndMonitorFromSnapshot(
                installationId, snapshot(id(9002L), org + "/other", "other", true), databaseTime());

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(RepositoryToMonitor::getNativeId)
                .containsExactlyInAnyOrder(id(90L), id(9002L));
        assertThat(repositoryToMonitorRepository.findById(holder.getId())).hasValueSatisfying(monitor -> {
            assertThat(monitor.getNameWithOwner()).isEqualTo(sharedName);
            assertThat(monitor.getRepositorySyncedAt()).isEqualTo(checkpoint);
        });
    }

    @Test
    void replayedRepositoryAddCannotRepopulateAPurgedWorkspace() {
        Workspace workspace = persistWorkspace(RepositorySelection.SELECTED);
        purge(workspace);

        workspaceRepositoryMonitorService.ensureRepositoryAndMonitorFromSnapshot(
                installationId, snapshot(id(4L), org + "/replayed", "replayed", true), databaseTime());

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(org + "/replayed")).isEmpty();
    }

    @Test
    void replayedRepositoryRemovalCannotMutateAPurgedWorkspace() {
        Workspace workspace = persistWorkspace(RepositorySelection.SELECTED);
        repositoryToMonitorRepository.saveAndFlush(buildMonitor(workspace, org + "/retained"));
        purge(workspace);

        workspaceRepositoryMonitorService.removeRepositoryMonitorsForInstallation(
                installationId, List.of(new RepositoryRemoval(id(99999L), org + "/retained")));

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(RepositoryToMonitor::getNameWithOwner)
                .containsExactly(org + "/retained");
    }

    @Test
    void tokenWorkspaceTakesTheIdThatGitHubNamesAndNotThatOfAGitLabRepositoryOfTheSameName() {
        Workspace workspace = persistGitHubTokenWorkspace();
        persistRepository(IdentityProviderType.GITLAB, GITLAB_SERVER_URL, id(701L));

        workspaceRepositoryMonitorService.addRepositoryToMonitor(workspace.getWorkspaceSlug(), sharedName);

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(RepositoryToMonitor::getNativeId)
                .containsExactly(id(9001L));
    }

    @Test
    void reconcileReplacesAnIdTakenFromAGitLabRepositoryOfTheSameName() {
        Workspace workspace = persistGitHubTokenWorkspace();
        persistRepository(IdentityProviderType.GITLAB, GITLAB_SERVER_URL, id(701L));
        persistRepository(IdentityProviderType.GITHUB, "https://github.com", id(9001L));
        RepositoryToMonitor monitor = buildMonitor(workspace, sharedName);
        monitor.setNativeId(id(701L));
        monitor = repositoryToMonitorRepository.saveAndFlush(monitor);
        long previousGeneration = monitor.getReaders().getProofGeneration();
        jdbc.update("""
                UPDATE repository_to_monitor
                SET visibility_class = 'WORKSPACE', proof_state = 'PROVEN', proof_reason = 'PUBLIC_ON_PROVIDER',
                    repository_visibility_confirmed_at = statement_timestamp(),
                    public_observation_at = statement_timestamp()
                WHERE id = ?
                """, monitor.getId());

        workspaceSyncTargetProvider.reconcileSyncTargetIdentity(monitor.getId(), id(9001L), sharedName);

        var rebound = repositoryToMonitorRepository.findById(monitor.getId()).orElseThrow();
        assertThat(rebound.getNativeId()).isEqualTo(id(9001L));
        assertThat(rebound.getReaders().getVisibilityClass()).isEqualTo(VisibilityClass.UNPROVEN);
        assertThat(rebound.getReaders().getProofGeneration()).isGreaterThan(previousGeneration);
        assertThat(rebound.getRepositoryVisibilityConfirmedAt()).isNull();
        assertThat(rebound.getPublicObservationAt()).isNull();
    }

    @Test
    void shouldRefusePatMonitorCreationWhenDisconnectCommitsWhileItWaits() throws Exception {
        Workspace workspace = persistGitHubTokenWorkspace();
        persistRepository(IdentityProviderType.GITHUB, "https://github.com", id(9001L));
        Workspace other = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace(Unique.name("ws-other-pat")));
        repositoryToMonitorRepository.saveAndFlush(buildMonitor(other, sharedName));
        Connection connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        assertThatThrownBy(() -> holdLockWhile(() -> disconnect(connection), List.of(() -> {
                    workspaceRepositoryMonitorService.addRepositoryToMonitor(workspace.getWorkspaceSlug(), sharedName);
                    return true;
                })))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(RepositoryProviderNotConnectedException.class);
        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNameWithOwner(other.getId(), sharedName))
                .isPresent();
        assertThat(repositoryRepository.findByNameWithOwner(sharedName)).isPresent();
    }

    @Test
    void shouldErasePatMonitorWhenCreationCommitsBeforeDisconnect() throws Exception {
        Workspace workspace = persistGitHubTokenWorkspace();
        persistRepository(IdentityProviderType.GITHUB, "https://github.com", id(9001L));
        Connection connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        // Row-lock waiters are granted in arrival order: creation commits first, then disconnect erases its monitor.
        holdLockWhile(
                () -> connectionRepository.acquireLifecycleLock(connection.getId(), workspace.getId()),
                List.of(
                        () -> {
                            workspaceRepositoryMonitorService.addRepositoryToMonitor(
                                    workspace.getWorkspaceSlug(), sharedName);
                            return true;
                        },
                        () -> {
                            disconnect(connection);
                            return true;
                        }));
        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(sharedName)).isEmpty();
    }

    @Test
    void shouldRefuseManualCreationWhenPatConnectionBecomesAnAppWhileItWaits() throws Exception {
        Workspace workspace = persistGitHubTokenWorkspace();
        persistRepository(IdentityProviderType.GITHUB, "https://github.com", id(9001L));
        Connection connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        assertThatThrownBy(() -> holdLockWhile(
                        () -> {
                            connectionRepository.acquireLifecycleLock(connection.getId(), workspace.getId());
                            var current = connectionRepository
                                    .findById(connection.getId())
                                    .orElseThrow();
                            current.setConfig(new GitHubAppConfig(installationId, null));
                            connectionRepository.saveAndFlush(current);
                        },
                        List.of(() -> {
                            workspaceRepositoryMonitorService.addRepositoryToMonitor(
                                    workspace.getWorkspaceSlug(), sharedName);
                            return true;
                        })))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(RepositoryManagementNotAllowedException.class);
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();
    }

    @Test
    void shouldCreateOnePatMonitorWhenConcurrentCreatorsWaitOnTheLifecycleLock() throws Exception {
        Workspace workspace = persistGitHubTokenWorkspace();
        persistRepository(IdentityProviderType.GITHUB, "https://github.com", id(9001L));
        Connection connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        Callable<Boolean> create = () -> {
            try {
                workspaceRepositoryMonitorService.addRepositoryToMonitor(workspace.getWorkspaceSlug(), sharedName);
                return true;
            } catch (RepositoryAlreadyMonitoredException exception) {
                return false;
            }
        };
        assertThat(holdLockWhile(
                        () -> connectionRepository.acquireLifecycleLock(connection.getId(), workspace.getId()),
                        List.of(create, create)))
                .containsExactlyInAnyOrder(true, false);
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .singleElement()
                .satisfies(monitor -> assertThat(monitor.getNativeId()).isEqualTo(id(9001L)));
    }

    /** As a purge leaves the workspace: its connection ended. */
    private void purge(Workspace workspace) {
        ConnectionFixtures.end(
                connectionLifecycle,
                connectionRepository
                        .findActive(workspace.getId(), IntegrationKind.GITHUB)
                        .orElseThrow());
        WorkspaceStatusFixture.markPurged(workspace);
        workspaceRepository.saveAndFlush(workspace);
    }

    private void disconnect(Connection connection) {
        ConnectionFixtures.disconnect(
                connectionLifecycle,
                erasures,
                connection,
                new ConnectionLifecycle.Cause(
                        "DISCONNECT", "SYSTEM", "test", UUID.randomUUID().toString(), null),
                mock(ConnectionStrategy.class));
    }

    /**
     * Holds the lifecycle lock in {@code holder}'s open transaction while each contender, in order, waits behind it.
     * Contenders run like a request, with no transaction around them, so provider calls happen before their writes.
     */
    private <T> List<T> holdLockWhile(Runnable holder, List<Callable<T>> contenders) throws Exception {
        var release = new CountDownLatch(1);
        var blocker = new CompletableFuture<Integer>();
        try (var threads = Executors.newFixedThreadPool(contenders.size() + 1)) {
            var holding = threads.submit(() -> {
                try {
                    transactionTemplate.executeWithoutResult(status -> {
                        holder.run();
                        blocker.complete(
                                Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                        awaitRelease(release);
                    });
                } catch (RuntimeException error) {
                    blocker.completeExceptionally(error);
                    throw error;
                }
            });
            try {
                int holderPid = blocker.get(20, SECONDS);
                var pending = new ArrayList<Future<T>>();
                for (var operation : contenders) {
                    pending.add(threads.submit(operation));
                    int waiting = pending.size();
                    await().atMost(Duration.ofSeconds(20))
                            .untilAsserted(() -> assertThat(jdbc.queryForObject("""
                                            WITH RECURSIVE waiters(pid) AS (
                                                SELECT a.pid FROM pg_stat_activity a WHERE ? = ANY(pg_blocking_pids(a.pid))
                                                UNION
                                                SELECT a.pid FROM pg_stat_activity a
                                                JOIN waiters w ON w.pid = ANY(pg_blocking_pids(a.pid))
                                            )
                                            SELECT count(*) FROM waiters
                                            """, Integer.class, holderPid))
                                    .isEqualTo(waiting));
                }
                release.countDown();
                holding.get(20, SECONDS);
                var results = new ArrayList<T>();
                for (var future : pending) results.add(future.get(20, SECONDS));
                return results;
            } finally {
                release.countDown();
            }
        }
    }

    private static void awaitRelease(CountDownLatch release) {
        try {
            if (!release.await(20, SECONDS)) {
                throw new IllegalStateException("Lifecycle transaction was not released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Lifecycle transaction interrupted", e);
        }
    }

    private Workspace persistGitHubTokenWorkspace() {
        Workspace saved =
                workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace(Unique.name("ws-github-token")));
        Connection connection = new Connection(saved.getId(), IntegrationKind.GITHUB, new GitHubPatConfig(null));
        connection.setCredentials(new BearerToken(PAT, null), credentialConverter);
        connection.setDisplayName(saved.getAccountLogin());
        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        connectionRepository.save(connection);
        return saved;
    }

    private void persistRepository(IdentityProviderType type, String serverUrl, long nativeId) {
        IdentityProvider provider = IdentityProviderFixtures.provider(gitProviderRepository, type, serverUrl);
        Repository repository = new Repository();
        repository.setNativeId(nativeId);
        repository.setName("shared-repo");
        repository.setNameWithOwner(sharedName);
        repository.setHtmlUrl(serverUrl + "/" + sharedName);
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setPushedAt(Instant.now());
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repositoryRepository.save(repository);
    }

    private Workspace persistWorkspace(RepositorySelection selection) {
        var builder = WorkspaceTestFixtures.installationWorkspace(installationId, org)
                .withRepositorySelection(selection)
                .withSlug(
                        "ws-install-" + installationId + "-" + selection.name().toLowerCase(Locale.ENGLISH));
        // the provider classification used by
        // WorkspaceRepositoryMonitorService.isGitHubAppWorkspace pulls from the
        // Connection registry, so the fixture must persist the GitHub App connection
        // alongside the Workspace.
        return WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaceRepository, connectionRepository, builder, installationId);
    }

    private void assertRenamedInPlace(
            Workspace workspace, RepositoryToMonitor monitor, Repository mirror, String canonicalName) {
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .singleElement()
                .satisfies(kept -> {
                    assertThat(kept.getId()).isEqualTo(monitor.getId());
                    assertThat(kept.getNameWithOwner()).isEqualTo(canonicalName);
                });
        assertThat(repositoryRepository.findById(mirror.getId())).hasValueSatisfying(repository -> {
            assertThat(repository.getNameWithOwner()).isEqualTo(canonicalName);
            assertThat(repository.getNativeId()).isEqualTo(mirror.getNativeId());
            assertThat(repository.getDefaultBranch()).isEqualTo("develop");
        });
        assertThat(repositoryToMonitorRepository.findSourceRepositoryIdsOfMonitor(monitor.getId()))
                .containsExactly(mirror.getId());
        assertThat(reviewScopeRepositoryRepository.findByWorkspaceId(workspace.getId()))
                .extracting(ReviewScopeRepository::getRepositoryMonitorId)
                .containsExactly(monitor.getId());
    }

    private Repository persistGitHubRepository(long nativeId, String nameWithOwner) {
        IdentityProvider provider = IdentityProviderFixtures.gitHub(gitProviderRepository);
        Repository repository = new Repository();
        repository.setNativeId(nativeId);
        repository.setName(nameWithOwner.substring(nameWithOwner.indexOf('/') + 1));
        repository.setNameWithOwner(nameWithOwner);
        repository.setHtmlUrl("https://github.com/" + nameWithOwner);
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setDefaultBranch("develop");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setPushedAt(Instant.now());
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        return repositoryRepository.saveAndFlush(repository);
    }

    private Instant databaseTime() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT clock_timestamp()", (row, number) -> row.getTimestamp(1).toInstant()));
    }

    private RepositoryToMonitor monitorWithScope(Workspace workspace, String nameWithOwner, long nativeId) {
        RepositoryToMonitor monitor = buildMonitor(workspace, nameWithOwner);
        monitor.setNativeId(nativeId);
        monitor = repositoryToMonitorRepository.saveAndFlush(monitor);
        reviewScopeRepositoryRepository.saveAndFlush(
                new ReviewScopeRepository(workspace.getId(), monitor.getId(), List.of("main")));
        return monitor;
    }

    private RepositoryToMonitor buildMonitor(Workspace workspace, String nameWithOwner) {
        return WorkspaceTestFixtures.repositoryMonitor(workspace, nameWithOwner, id(99999L));
    }

    private InstallationRepositoryListing.InstallationRepository snapshot(
            long id, String nameWithOwner, String name, boolean isPrivate) {
        return new InstallationRepositoryListing.InstallationRepository(id, nameWithOwner, name, isPrivate);
    }
}
