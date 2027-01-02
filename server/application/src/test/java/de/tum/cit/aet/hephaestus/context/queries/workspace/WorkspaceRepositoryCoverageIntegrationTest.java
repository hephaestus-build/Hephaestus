package de.tum.cit.aet.hephaestus.context.queries.workspace;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.FragmentMergingDocumentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositoryAlreadyMonitoredException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositorySelectionChangedException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService.RepositoryRemoval;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.MonitoredRepositoriesConfirmedEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTarget;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.AppInstallations;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubApp;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlFragments;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.InstallationRepositoryListing;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.InstallationRepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncJob;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobStatus;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.context.sync.SyncRuns;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceStatusFixture;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.VisibilityClass;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeRepository;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeRepositoryRepository;
import de.tum.cit.aet.hephaestus.testconfig.AcrossWorkspaces;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StubInstallationRepositoryListing;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@ExtendWith(RealAuthIntegrationTest.FirstOrganization.class)
class WorkspaceRepositoryCoverageIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private SyncRuns runs;

    @Autowired
    private SyncJobRepository syncJobs;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private static final long INSTALLATION_ID = 9912345L;

    @Autowired
    private WorkspaceRepositoryMonitorService workspaceRepositoryMonitorService;

    @Autowired
    private InstallationRepositoryMonitors installationMonitors;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ConnectedRepositoryRepository repositoryToMonitorRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private StubInstallationRepositoryListing repositoryEnumerator;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private SyncTargetProvider workspaceSyncTargetProvider;

    @Autowired
    private RepositoryObservationStore observations;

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

    /* GitHub itself is not reachable here; a token workspace's Add asks it with the token its connection stores. */
    @MockitoBean
    private GitHubGraphQlClientProvider gitHubClients;

    @MockitoSpyBean
    private AppInstallations installations;

    @MockitoSpyBean
    private GitHubCalls calls;

    @MockitoSpyBean
    private WorkspaceScopeFilter scopeFilter;

    private static final String PAT = "synthetic-pat-token";

    private static final String SHARED_NAME = "shared-org/shared-repo";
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

    @BeforeEach
    void setup() {
        workspaceRepositoryMonitorService = fixtureSql.asWorkspaceCaller(workspaceRepositoryMonitorService);
        installationMonitors = fixtureSql.asWorkspaceCaller(installationMonitors);
        databaseTestUtils.cleanDatabase();
        repositoryEnumerator.reset();
        // Ensure GitHub IdentityProvider exists - required by
        // WorkspaceRepositoryMonitorService.ensureRepositoryFromSnapshot
        if (gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .isEmpty()) {
            gitProviderRepository.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com"));
        }
        // GitHub confirms the shared repository, at its mirror's id, to a token workspace.
        when(gitHubClients.forConnection(anyLong(), any(), any())).thenReturn(graphQl("""
                    {"data":{"repository":{"databaseId":9001,"nameWithOwner":"%s"}}}
                    """.formatted(SHARED_NAME)));
    }

    private static HttpGraphQlClient graphQl(String reply) {
        return HttpGraphQlClient.builder(WebClient.builder()
                        .filter((_, _) -> Mono.just(ClientResponse.create(HttpStatus.OK)
                                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                .body(reply)
                                .build())))
                .url("https://api.github.com/graphql")
                .documentSource(new FragmentMergingDocumentSource(
                        List.of(
                                new ClassPathResource("graphql/github/operations/"),
                                new ClassPathResource("graphql/github/fragments/")),
                        List.of(".graphql", ".gql"),
                        List.of(
                                new ClassPathResource(GitHubGraphQlFragments.ACTOR_FRAGMENTS_RESOURCE),
                                new ClassPathResource(GitHubGraphQlFragments.COMMIT_ENRICHMENT_FIELDS_RESOURCE))))
                .build();
    }

    @Test
    void installationEventAndFullSyncAgreeOnTheTargetConnection() {
        var workspace = persistWorkspace(RepositorySelection.ALL);
        var project = snapshot(92L, "HephaestusTest/added", "added", true);

        assertThat(OrganizationJobs.currentWorkspace()).isEmpty();
        installationMonitors.ensureRepositoryAndMonitorFromSnapshot(
                workspace.getId(),
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                INSTALLATION_ID,
                project,
                Instant.now());
        var monitor = repositoryToMonitorRepository.findByWorkspaceId(workspace.getId());
        assertThat(monitor).extracting(ConnectedRepository::getNativeId).containsExactly(92L);

        repositoryEnumerator.returns(List.of(project));
        installationMonitors.ensureAllInstallationRepositoriesCovered(
                workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), INSTALLATION_ID, null, true);
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(ConnectedRepository::getId)
                .containsExactly(monitor.getFirst().getId());
    }

    @Test
    void shouldApplyInstallationEnumerationWithoutHoldingADatabaseTransaction() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        repositoryEnumerator.answers(id -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return List.of(snapshot(92L, "HephaestusTest/outside-transaction", "outside-transaction", true));
        });

        installationMonitors.ensureAllInstallationRepositoriesCovered(
                workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), INSTALLATION_ID, null, true);

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(ConnectedRepository::getNativeId)
                .containsExactly(92L);
    }

    @Test
    void enablingReviewsDuringDiscoveryKeepsTheRepositorySelection() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        repositoryEnumerator.answers(id -> {
            transactionTemplate.executeWithoutResult(status -> {
                var connection = connectionRepository
                        .findActive(workspace.getId(), IntegrationKind.GITHUB)
                        .orElseThrow();
                connection.setDisplayName("Changed during setup");
                connectionRepository.saveAndFlush(connection);
            });
            return List.of(snapshot(92L, "HephaestusTest/during-setup", "during-setup", true));
        });

        assertThat(installationMonitors.ensureAllInstallationRepositoriesCovered(
                        workspace.getId(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()),
                        INSTALLATION_ID,
                        null,
                        true))
                .isTrue();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(ConnectedRepository::getNativeId)
                .containsExactly(92L);
    }

    @Test
    void shouldNotRestoreRepositoriesRemovedByAProviderEventWhileEnumerationWasInFlight() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository removed = persistGitHubRepository(95L, "HephaestusTest/removed-during-read");
        monitorWithScope(workspace, removed.getNameWithOwner(), removed.getNativeId());
        Connection connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        Long version = connection.getVersion();
        repositoryEnumerator.answers(id -> {
            workspaceRepositoryMonitorService.removeRepositoryMonitorsForInstallation(
                    workspace.getId(),
                    WorkspaceTestFixtures.sourceId(workspace.getId()),
                    INSTALLATION_ID,
                    List.of(new RepositoryRemoval(removed.getNativeId(), removed.getNameWithOwner())));
            assertThat(connectionRepository
                            .findById(connection.getId())
                            .orElseThrow()
                            .getVersion())
                    .isGreaterThan(version);
            return List.of(
                    snapshot(95L, removed.getNameWithOwner(), removed.getName(), true),
                    snapshot(96L, "HephaestusTest/stale-add", "stale-add", false));
        });

        installationMonitors.ensureAllInstallationRepositoriesCovered(
                workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), INSTALLATION_ID, null, true);

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(removed.getNameWithOwner()))
                .isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner("HephaestusTest/stale-add"))
                .isEmpty();
    }

    @Test
    void shouldFenceARemovalOfARepositoryThatHasNoMonitorYet() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository retained = persistGitHubRepository(97L, "HephaestusTest/already-present");
        monitorWithScope(workspace, retained.getNameWithOwner(), retained.getNativeId());
        repositoryEnumerator.answers(id -> {
            workspaceRepositoryMonitorService.removeRepositoryMonitorsForInstallation(
                    workspace.getId(),
                    WorkspaceTestFixtures.sourceId(workspace.getId()),
                    INSTALLATION_ID,
                    List.of(new RepositoryRemoval(98L, "HephaestusTest/revoked-before-discovery")));
            return List.of(
                    snapshot(97L, retained.getNameWithOwner(), retained.getName(), true),
                    snapshot(98L, "HephaestusTest/revoked-before-discovery", "revoked-before-discovery", true));
        });
        assertThat(installationMonitors.ensureAllInstallationRepositoriesCovered(
                        workspace.getId(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()),
                        INSTALLATION_ID,
                        null,
                        true))
                .isFalse();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(ConnectedRepository::getNativeId)
                .containsExactly(97L);
        assertThat(repositoryRepository.findByNameWithOwner("HephaestusTest/revoked-before-discovery"))
                .isEmpty();
    }

    @Test
    void shouldNotRemoveARepositoryAddedByAProviderEventDuringEnumeration() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository retained = persistGitHubRepository(99L, "HephaestusTest/existing-before-event");
        monitorWithScope(workspace, retained.getNameWithOwner(), retained.getNativeId());
        repositoryEnumerator.answers(id -> {
            installationMonitors.ensureRepositoryAndMonitorFromSnapshot(
                    workspace.getId(),
                    WorkspaceTestFixtures.sourceId(workspace.getId()),
                    INSTALLATION_ID,
                    snapshot(100L, "HephaestusTest/added-during-read", "added-during-read", true),
                    databaseTime());
            return List.of(snapshot(99L, retained.getNameWithOwner(), retained.getName(), true));
        });
        assertThat(installationMonitors.ensureAllInstallationRepositoriesCovered(
                        workspace.getId(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()),
                        INSTALLATION_ID,
                        null,
                        true))
                .isFalse();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(ConnectedRepository::getNativeId)
                .containsExactlyInAnyOrder(99L, 100L);
    }

    @Test
    void shouldNotAskTheProviderForAPausedWorkspace() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        lifecycle.suspendWorkspace(workspace.getWorkspaceSlug());
        var asked = new AtomicBoolean();
        repositoryEnumerator.answers(id -> {
            asked.set(true);
            return List.of();
        });

        assertThat(installationMonitors.ensureAllInstallationRepositoriesCovered(
                        workspace.getId(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()),
                        INSTALLATION_ID,
                        null,
                        true))
                .isFalse();
        assertThat(asked).isFalse();
    }

    @Test
    void shouldDiscardEnumerationWhenTheWorkspaceIsPausedDuringTheCall() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        repositoryEnumerator.answers(id -> {
            lifecycle.suspendWorkspace(workspace.getWorkspaceSlug());
            return List.of(snapshot(101L, "HephaestusTest/after-workspace-pause", "after-workspace-pause", true));
        });
        assertThat(installationMonitors.ensureAllInstallationRepositoriesCovered(
                        workspace.getId(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()),
                        INSTALLATION_ID,
                        null,
                        true))
                .isFalse();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner("HephaestusTest/after-workspace-pause"))
                .isEmpty();
    }

    @Test
    void shouldDiscardEnumerationWhenErasureDeletesItsConnection() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Connection connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        repositoryEnumerator.answers(id -> {
            var owner = PostgreSQLTestContainer.ownerJdbc();
            assertThat(owner.update(
                            "DELETE FROM workspace_sync_state WHERE workspace_id=? AND connection_id=?",
                            workspace.getId(),
                            connection.getId()))
                    .isOne();
            connectionRepository.deleteById(connection.getId());
            return List.of(snapshot(102L, "HephaestusTest/after-connection-erasure", "after-connection-erasure", true));
        });
        assertThat(installationMonitors.ensureAllInstallationRepositoriesCovered(
                        workspace.getId(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()),
                        INSTALLATION_ID,
                        null,
                        true))
                .isFalse();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner("HephaestusTest/after-connection-erasure"))
                .isEmpty();
    }

    @Test
    void shouldRecordIncompleteDiscoveryAsAWarningOnItsActualSyncJob() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Connection connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        repositoryEnumerator.returns(List.of());
        requestInitialRead(workspace);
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
        Repository mirror = persistGitHubRepository(202L, "HephaestusTest/repo-b");
        ConnectedRepository monitor = monitorWithScope(workspace, mirror.getNameWithOwner(), mirror.getNativeId());
        var requests = answerInstallationRepositoryPages(firstPage, secondPage);

        requestInitialRead(workspace);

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
        Repository mirror = persistGitHubRepository(202L, "HephaestusTest/repo-b");
        ConnectedRepository monitor = monitorWithScope(workspace, mirror.getNameWithOwner(), mirror.getNativeId());
        var requests = answerInstallationRepositoryPages(listing(2, REPOSITORY_A), listing(2, REPOSITORY_B));

        assertThat(installationMonitors.ensureAllInstallationRepositoriesCovered(
                        workspace.getId(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()),
                        INSTALLATION_ID,
                        null,
                        true))
                .isTrue();

        assertThat(requests).containsExactly(INSTALLATION_REPOSITORIES, NEXT_REPOSITORY_PAGE);
        assertMonitorAndMirrorKept(monitor, mirror);
    }

    @Test
    void shouldRemoveTheMonitorWhenACompleteListingOmitsTheRepository() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository mirror = persistGitHubRepository(202L, "HephaestusTest/repo-b");
        ConnectedRepository monitor = monitorWithScope(workspace, mirror.getNameWithOwner(), mirror.getNativeId());
        var requests = answerInstallationRepositoryPages(listing(1, REPOSITORY_A), null);

        assertThat(installationMonitors.ensureAllInstallationRepositoriesCovered(
                        workspace.getId(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()),
                        INSTALLATION_ID,
                        null,
                        true))
                .isTrue();

        assertThat(requests).containsExactly(INSTALLATION_REPOSITORIES);
        assertThat(repositoryToMonitorRepository.findById(monitor.getId())).isEmpty();
    }

    private static String listing(int totalCount, String... repositories) {
        return "{\"total_count\":%d,\"repositories\":[%s]}".formatted(totalCount, String.join(",", repositories));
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
                return Mono.just(response.body(firstPage).build());
            }
            if (url.equals(NEXT_REPOSITORY_PAGE) && secondPage != null) {
                return Mono.just(
                        secondPage.isEmpty()
                                ? response.build()
                                : response.body(secondPage).build());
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

    private void requestInitialRead(Workspace workspace) {
        // Sync binds the installation's author before reading the selection.
        doReturn("coverage[bot]").when(installations).appLogin();
        // A read of an existing monitor can fail too. Keep the first warning on the job.
        when(gitHubClients.forScope(anyLong(), any())).thenReturn(graphQl("""
                {"errors":[{"message":"Repository metadata unavailable."}]}
                """));
        ExchangeFilterFunction bot = (request, _) -> {
            assertThat(request.url().getPath()).isEqualTo("/users/coverage[bot]");
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body("{\"id\":1234}")
                    .build());
        };
        doReturn(GitHubCallsFixture.over(bot, "synthetic-installation-token").ofWorkspace(workspace.getId()))
                .when(calls)
                .ofWorkspace(anyLong(), any(ConnectionFencingToken.class), any(ConnectionPurpose.class));
        var connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        runs.request(
                new SyncJobRequest(
                        workspace.getId(),
                        connection.getId(),
                        IntegrationKind.GITHUB,
                        SyncJobType.INITIAL,
                        SyncJobTrigger.LIFECYCLE,
                        null),
                null);
    }

    private SyncJob repositoryDiscoveryJob(Workspace workspace) {
        var connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        return syncJobs.findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByCreatedAtDesc(
                        workspace.getId(), connection.getId(), SyncJobStatus.TERMINAL)
                .orElseThrow();
    }

    private void assertMonitorAndMirrorKept(ConnectedRepository monitor, Repository mirror) {
        assertThat(repositoryToMonitorRepository.findById(monitor.getId())).isPresent();
        assertThat(repositoryRepository.findById(mirror.getId())).isPresent();
        assertThat(repositoryToMonitorRepository.findSourceRepositoryIdsOfMonitor(monitor.getId()))
                .containsExactly(mirror.getId());
    }

    @Test
    void shouldRefuseInstallationEnumerationBeforeProviderIoWhenTheCallerHoldsATransaction() {
        var workspace = persistWorkspace(RepositorySelection.ALL);
        var calls = new AtomicInteger();
        repositoryEnumerator.answers(id -> {
            calls.incrementAndGet();
            return List.of();
        });

        transactionTemplate.executeWithoutResult(status -> assertThatThrownBy(
                        () -> installationMonitors.ensureAllInstallationRepositoriesCovered(
                                workspace.getId(),
                                WorkspaceTestFixtures.sourceId(workspace.getId()),
                                INSTALLATION_ID,
                                null,
                                true))
                .isInstanceOf(IllegalTransactionStateException.class));
        assertThat(calls).hasValue(0);
    }

    @Test
    void shouldLetAnotherReplicaDisconnectAndReconnectDuringEnumerationAndDiscardTheOldGeneration() throws Exception {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository retained = persistGitHubRepository(93L, "HephaestusTest/retained");
        ConnectedRepository monitor = monitorWithScope(workspace, retained.getNameWithOwner(), retained.getNativeId());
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
            return List.of(snapshot(94L, "HephaestusTest/obsolete-response", "obsolete-response", false));
        });
        try (var replica = Executors.newSingleThreadExecutor()) {
            var enumeration = replica.submit(
                    OrganizationJobs.captureCall(() -> installationMonitors.ensureAllInstallationRepositoriesCovered(
                            workspace.getId(),
                            WorkspaceTestFixtures.sourceId(workspace.getId()),
                            INSTALLATION_ID,
                            null,
                            true)));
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
                .extracting(ConnectedRepository::getNativeId)
                .containsExactly(93L);
        assertThat(repositoryRepository.findByNameWithOwner("HephaestusTest/obsolete-response"))
                .isEmpty();
    }

    @Test
    void shouldReconcileMonitorsForInstallation() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        repositoryToMonitorRepository.save(buildMonitor(workspace, "HephaestusTest/Orphaned"));

        repositoryEnumerator.returns(List.of(
                snapshot(1L, "HephaestusTest/demo-repository", "demo-repository", true),
                snapshot(2L, "HephaestusTest/payload-fixture-repo-renamed", "payload-fixture-repo-renamed", false)));

        // Use deferSync=true to prevent async syncs from running during test
        installationMonitors.ensureAllInstallationRepositoriesCovered(
                workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), INSTALLATION_ID, null, true);

        List<ConnectedRepository> monitors = repositoryToMonitorRepository.findByWorkspaceId(workspace.getId());
        assertThat(monitors)
                .extracting(ConnectedRepository::getNameWithOwner)
                .containsExactlyInAnyOrder(
                        "HephaestusTest/demo-repository", "HephaestusTest/payload-fixture-repo-renamed");
        assertThat(repositoryRepository.findByNameWithOwner("HephaestusTest/demo-repository"))
                .isPresent();
        assertThat(repositoryRepository.findByNameWithOwner("HephaestusTest/payload-fixture-repo-renamed"))
                .isPresent();
        assertThat(repositoryRepository.findByNameWithOwner("HephaestusTest/Orphaned"))
                .isEmpty();
        assertThat(monitoringChanges(workspace)).isNotEmpty();
        events.clear();

        installationMonitors.ensureAllInstallationRepositoriesCovered(
                workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), INSTALLATION_ID, null, true);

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

        repositoryEnumerator.returns(List.of(snapshot(3L, "HephaestusTest/HelloWorld", "HelloWorld", true)));

        // Use deferSync=true to prevent async syncs from running during test
        installationMonitors.ensureAllInstallationRepositoriesCovered(
                workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), INSTALLATION_ID, null, true);

        List<ConnectedRepository> monitors = repositoryToMonitorRepository.findByWorkspaceId(workspace.getId());
        assertThat(monitors)
                .extracting(ConnectedRepository::getNameWithOwner)
                .containsExactly("HephaestusTest/HelloWorld");
    }

    @Test
    void caseChangedRepositoryKeepsItsMonitorAndMirrorAcrossReconciliations() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository mirror = persistGitHubRepository(77L, "HephaestusTest/explainer");
        ConnectedRepository monitor = monitorWithScope(workspace, "HephaestusTest/explainer", 77L);
        repositoryEnumerator.returns(List.of(snapshot(77L, "HephaestusTest/explAIner", "explAIner", false)));

        installationMonitors.ensureAllInstallationRepositoriesCovered(
                workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), INSTALLATION_ID, null, true);
        installationMonitors.ensureAllInstallationRepositoriesCovered(
                workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), INSTALLATION_ID, null, true);

        assertRenamedInPlace(workspace, monitor, mirror, "HephaestusTest/explAIner");
    }

    @Test
    void renamedRepositoryKeepsItsMonitorMirrorAndReviewScope() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository mirror = persistGitHubRepository(78L, "HephaestusTest/old-name");
        ConnectedRepository monitor = monitorWithScope(workspace, "HephaestusTest/old-name", 78L);
        repositoryEnumerator.returns(List.of(snapshot(78L, "HephaestusTest/new-name", "new-name", false)));

        installationMonitors.ensureAllInstallationRepositoriesCovered(
                workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), INSTALLATION_ID, null, true);

        assertRenamedInPlace(workspace, monitor, mirror, "HephaestusTest/new-name");
    }

    @Test
    void shouldKeepButNotSyncAMonitoredRepositoryWhoseNewNameIsOutsideTheAllowList() {
        String outside = "RenamedOrganization/moved";
        String neverMonitored = "RenamedOrganization/never-monitored";
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository mirror = persistGitHubRepository(79L, "HephaestusTest/moved");
        ConnectedRepository monitor = monitorWithScope(workspace, mirror.getNameWithOwner(), mirror.getNativeId());
        assertThat(repositorySyncTargets(workspace)).containsExactly(monitor.getId());
        doReturn(false).when(scopeFilter).isRepositoryAllowed(outside);
        doReturn(false).when(scopeFilter).isRepositoryAllowed(neverMonitored);
        repositoryEnumerator.returns(
                List.of(snapshot(79L, outside, "moved", true), snapshot(80L, neverMonitored, "never-monitored", true)));

        installationMonitors.ensureAllInstallationRepositoriesCovered(
                workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), INSTALLATION_ID, null, true);
        installationMonitors.ensureAllInstallationRepositoriesCovered(
                workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), INSTALLATION_ID, null, true);

        assertRenamedInPlace(workspace, monitor, mirror, outside);
        assertThat(repositorySyncTargets(workspace)).isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(neverMonitored)).isEmpty();

        // The operator adds the new name to the list: the same monitor syncs again.
        doReturn(true).when(scopeFilter).isRepositoryAllowed(outside);
        assertThat(repositorySyncTargets(workspace)).containsExactly(monitor.getId());
    }

    private List<Long> repositorySyncTargets(Workspace workspace) {
        return workspaceSyncTargetProvider.getSyncTargetsForScope(workspace.getId(), IntegrationKind.GITHUB).stream()
                .map(SyncTarget::id)
                .toList();
    }

    @Test
    void shouldRemoveAMonitoredRepositoryOutsideTheAllowListWhenTheInstallationNoLongerListsIt() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository mirror = persistGitHubRepository(79L, "RenamedOrganization/moved");
        ConnectedRepository monitor = monitorWithScope(workspace, mirror.getNameWithOwner(), mirror.getNativeId());
        doReturn(false).when(scopeFilter).isRepositoryAllowed(mirror.getNameWithOwner());
        repositoryEnumerator.returns(List.of(snapshot(81L, "HephaestusTest/other", "other", true)));

        installationMonitors.ensureAllInstallationRepositoriesCovered(
                workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), INSTALLATION_ID, null, true);

        assertThat(repositoryToMonitorRepository.findById(monitor.getId())).isEmpty();
        assertThat(repositoryRepository.findById(mirror.getId())).isEmpty();
    }

    @Test
    void delayedPrivateInstallationSnapshotCannotClearARecordedAccessLoss() {
        Workspace workspace = persistWorkspace(RepositorySelection.SELECTED);
        Repository mirror = persistGitHubRepository(78L, "HephaestusTest/current");
        ConnectedRepository monitor = monitorWithScope(workspace, mirror.getNameWithOwner(), mirror.getNativeId());
        var captured = observations
                .capture(workspace.getId(), mirror.getServerId(), monitor.getConnectionId(), null)
                .forRepository(mirror.getNativeId());
        var queued = snapshot(mirror.getNativeId(), "HephaestusTest/old-path", "old-path", true);

        workspaceSyncTargetProvider.recordRepositoryLoss(captured);
        var loss = repositoryToMonitorRepository.findById(monitor.getId()).orElseThrow();
        assertThat(loss.getUnavailableSince()).isAfter(captured.requestedAt());
        assertThat(loss.getUnavailableRetryAt()).isNotNull();

        installationMonitors.ensureRepositoryAndMonitorFromSnapshot(
                workspace.getId(),
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                INSTALLATION_ID,
                queued,
                captured.requestedAt());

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
        Repository holder = persistGitHubRepository(85L, "HephaestusTest/taken");
        repositoryEnumerator.returns(List.of(
                snapshot(86L, "HephaestusTest/taken", "taken", false),
                snapshot(87L, "HephaestusTest/free", "free", false)));

        installationMonitors.ensureAllInstallationRepositoriesCovered(
                workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), INSTALLATION_ID, null, true);

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(ConnectedRepository::getNativeId, ConnectedRepository::getNameWithOwner)
                .containsExactlyInAnyOrder(tuple(86L, "HephaestusTest/taken"), tuple(87L, "HephaestusTest/free"));
        assertThat(repositoryRepository.findByNameWithOwner("HephaestusTest/taken"))
                .hasValueSatisfying(
                        repository -> assertThat(repository.getNativeId()).isEqualTo(86L));
        assertThat(repositoryRepository.findById(holder.getId())).hasValueSatisfying(repository -> {
            assertThat(repository.getNativeId()).isEqualTo(85L);
            assertThat(repository.getNameWithOwner()).isEqualTo("HephaestusTest/taken~85");
        });
    }

    @Test
    void reusedPathReplacesTheMonitorOfTheRepositoryThatLeftIt() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        Repository departed = persistGitHubRepository(80L, "HephaestusTest/reused");
        ConnectedRepository previous = buildMonitor(workspace, "HephaestusTest/reused");
        previous.setNativeId(80L);
        previous = repositoryToMonitorRepository.saveAndFlush(previous);
        repositoryEnumerator.returns(List.of(snapshot(81L, "HephaestusTest/reused", "reused", false)));

        installationMonitors.ensureAllInstallationRepositoriesCovered(
                workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), INSTALLATION_ID, null, true);

        assertThat(repositoryToMonitorRepository.findById(previous.getId())).isEmpty();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .singleElement()
                .satisfies(current -> {
                    assertThat(current.getNameWithOwner()).isEqualTo("HephaestusTest/reused");
                    assertThat(current.getNativeId()).isEqualTo(81L);
                });
        assertThat(repositoryRepository.findById(departed.getId())).isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner("HephaestusTest/reused"))
                .hasValueSatisfying(current -> assertThat(current.getNativeId()).isEqualTo(81L));
    }

    @Test
    void shouldKeepTheMonitorAndRepositoryWhenAnInstallationRemovalOmitsItsNativeId() {
        Workspace workspace = persistWorkspace(RepositorySelection.SELECTED);
        Repository mirror = persistGitHubRepository(84L, "HephaestusTest/kept");
        ConnectedRepository monitor = monitorWithScope(workspace, "HephaestusTest/kept", 84L);

        workspaceRepositoryMonitorService.removeRepositoryMonitorsForInstallation(
                workspace.getId(),
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                INSTALLATION_ID,
                List.of(new RepositoryRemoval(null, "HephaestusTest/kept")));

        assertThat(repositoryToMonitorRepository.findById(monitor.getId())).isPresent();
        assertThat(repositoryRepository.findById(mirror.getId())).isPresent();
    }

    /* Its workspace is the last user, so an accepted removal would erase the repository. */
    @Test
    void shouldKeepThePreviousImportsMonitorWhenTheNextInstallationSyncs() {
        long nextInstallationId = INSTALLATION_ID + 1;
        Workspace workspace = persistWorkspace(RepositorySelection.SELECTED);
        Repository removed = persistGitHubRepository(85L, "HephaestusTest/removed-too-late");
        ConnectedRepository monitor = monitorWithScope(workspace, removed.getNameWithOwner(), 85L);
        ConnectionFixtures.end(
                connectionLifecycle,
                connectionRepository
                        .findActive(workspace.getId(), IntegrationKind.GITHUB)
                        .orElseThrow());

        workspaceRepositoryMonitorService.removeRepositoryMonitorsForInstallation(
                workspace.getId(),
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                INSTALLATION_ID,
                List.of(new RepositoryRemoval(85L, removed.getNameWithOwner())));

        assertThat(repositoryToMonitorRepository.findById(monitor.getId())).isPresent();
        assertThat(repositoryRepository.findById(removed.getId())).isPresent();

        Connection next = new Connection(
                workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(nextInstallationId, null));
        ConnectionFixtures.bindServer(next, gitHubServer());
        ConnectionFixtures.reachState(next, ConnectionState.ACTIVE);
        connectionRepository.saveAndFlush(next);
        repositoryEnumerator.answers(id -> List.of(snapshot(86L, "HephaestusTest/covered", "covered", true)));

        assertThat(installationMonitors.ensureAllInstallationRepositoriesCovered(
                        workspace.getId(), next.getId(), nextInstallationId, null, true))
                .isTrue();

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .filteredOn(row -> row.getConnectionId() == next.getId())
                .extracting(ConnectedRepository::getNativeId)
                .containsExactly(86L);
        assertThat(repositoryToMonitorRepository.findById(monitor.getId())).isPresent();
        assertThat(repositoryRepository.findById(removed.getId())).isPresent();
    }

    @Test
    void repositoryRemovalNamesTheMonitorByItsId() {
        Workspace workspace = persistWorkspace(RepositorySelection.SELECTED);
        ConnectedRepository renamedAway = buildMonitor(workspace, "HephaestusTest/stale-name");
        renamedAway.setNativeId(82L);
        renamedAway = repositoryToMonitorRepository.saveAndFlush(renamedAway);
        ConnectedRepository reusedPath = buildMonitor(workspace, "HephaestusTest/shared-path");
        reusedPath.setNativeId(83L);
        reusedPath = repositoryToMonitorRepository.saveAndFlush(reusedPath);

        workspaceRepositoryMonitorService.removeRepositoryMonitorsForInstallation(
                workspace.getId(),
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                INSTALLATION_ID,
                List.of(new RepositoryRemoval(82L, "HephaestusTest/current-name")));
        workspaceRepositoryMonitorService.removeRepositoryMonitorsForInstallation(
                workspace.getId(),
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                INSTALLATION_ID,
                List.of(new RepositoryRemoval(84L, "HephaestusTest/shared-path")));

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(ConnectedRepository::getId)
                .containsExactly(reusedPath.getId());
        assertThat(repositoryToMonitorRepository.findById(renamedAway.getId())).isEmpty();
    }

    @Test
    void identityReconciliationDoesNotTakeAnIdOrPathAnotherMonitorHolds() {
        Workspace workspace = persistGitHubTokenWorkspace();
        ConnectedRepository holder = buildMonitor(workspace, "acme/held");
        holder.setNativeId(90L);
        holder = repositoryToMonitorRepository.saveAndFlush(holder);
        ConnectedRepository other = buildMonitor(workspace, "acme/other");
        other.setNativeId(91L);
        other = repositoryToMonitorRepository.saveAndFlush(other);
        ConnectedRepository unresolved =
                repositoryToMonitorRepository.saveAndFlush(buildMonitor(workspace, "acme/new"));

        workspaceSyncTargetProvider.reconcileSyncTargetIdentity(other.getId(), 91L, "acme/held");
        workspaceSyncTargetProvider.reconcileSyncTargetIdentity(unresolved.getId(), 90L, "acme/new");

        assertThat(repositoryToMonitorRepository.findById(other.getId()))
                .hasValueSatisfying(
                        monitor -> assertThat(monitor.getNameWithOwner()).isEqualTo("acme/other"));
        assertThat(repositoryToMonitorRepository.findById(unresolved.getId()))
                .hasValueSatisfying(monitor -> assertThat(monitor.getNativeId()).isEqualTo(99999L));
        assertThat(repositoryToMonitorRepository.findById(holder.getId()))
                .hasValueSatisfying(monitor -> assertThat(monitor.getNativeId()).isEqualTo(90L));
    }

    @Test
    void tokenWorkspaceRefusesToMonitorARepositoryItAlreadyMonitorsUnderAnotherPath() {
        Workspace workspace = persistGitHubTokenWorkspace();
        persistRepository(9001L);
        ConnectedRepository existing = buildMonitor(workspace, "shared-org/previous-name");
        existing.setNativeId(9001L);
        existing = repositoryToMonitorRepository.saveAndFlush(existing);

        assertThatThrownBy(() -> workspaceRepositoryMonitorService.addRepositoryToMonitor(
                        workspace.getWorkspaceSlug(), WorkspaceTestFixtures.sourceId(workspace.getId()), SHARED_NAME))
                .isInstanceOf(RepositoryAlreadyMonitoredException.class);
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(ConnectedRepository::getId)
                .containsExactly(existing.getId());
    }

    @Test
    void shouldKeepANameHolderWhenTheInstallationReportsARecreatedRepository() {
        Workspace workspace = persistWorkspace(RepositorySelection.ALL);
        ConnectedRepository holder = buildMonitor(workspace, SHARED_NAME);
        holder.setNativeId(90L);
        var checkpoint = Instant.parse("2025-01-03T10:11:12Z");
        holder.setRepositorySyncedAt(checkpoint);
        holder = repositoryToMonitorRepository.saveAndFlush(holder);

        installationMonitors.ensureRepositoryAndMonitorFromSnapshot(
                workspace.getId(),
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                INSTALLATION_ID,
                snapshot(9001L, SHARED_NAME, "shared", true),
                databaseTime());
        installationMonitors.ensureRepositoryAndMonitorFromSnapshot(
                workspace.getId(),
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                INSTALLATION_ID,
                snapshot(9002L, "shared-org/other", "other", true),
                databaseTime());

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(ConnectedRepository::getNativeId)
                .containsExactlyInAnyOrder(90L, 9002L);
        assertThat(repositoryToMonitorRepository.findById(holder.getId())).hasValueSatisfying(monitor -> {
            assertThat(monitor.getNameWithOwner()).isEqualTo(SHARED_NAME);
            assertThat(monitor.getRepositorySyncedAt()).isEqualTo(checkpoint);
        });
    }

    @Test
    void replayedRepositoryAddCannotRepopulateAPurgedWorkspace() {
        Workspace workspace = persistWorkspace(RepositorySelection.SELECTED);
        long previous = WorkspaceTestFixtures.sourceId(workspace.getId());
        purge(workspace);

        installationMonitors.ensureRepositoryAndMonitorFromSnapshot(
                workspace.getId(),
                previous,
                INSTALLATION_ID,
                snapshot(4L, "HephaestusTest/replayed", "replayed", true),
                databaseTime());

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner("HephaestusTest/replayed"))
                .isEmpty();
    }

    @Test
    void replayedRepositoryRemovalCannotMutateAPurgedWorkspace() {
        Workspace workspace = persistWorkspace(RepositorySelection.SELECTED);
        repositoryToMonitorRepository.saveAndFlush(buildMonitor(workspace, "HephaestusTest/retained"));
        long previous = WorkspaceTestFixtures.sourceId(workspace.getId());
        purge(workspace);

        workspaceRepositoryMonitorService.removeRepositoryMonitorsForInstallation(
                workspace.getId(),
                previous,
                INSTALLATION_ID,
                List.of(new RepositoryRemoval(99999L, "HephaestusTest/retained")));

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(ConnectedRepository::getNameWithOwner)
                .containsExactly("HephaestusTest/retained");
    }

    @Test
    void tokenWorkspaceTakesTheIdThatGitHubNamesAndNotThatOfAStoredRepositoryOfTheSameName() {
        Workspace workspace = persistGitHubTokenWorkspace();
        persistRepository(701L);

        workspaceRepositoryMonitorService.addRepositoryToMonitor(
                workspace.getWorkspaceSlug(), WorkspaceTestFixtures.sourceId(workspace.getId()), SHARED_NAME);

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(ConnectedRepository::getNativeId)
                .containsExactly(9001L);
    }

    @Test
    void reconcileDoesNotMoveAProofToAnotherRepositoryWithTheSameName() {
        Workspace workspace = persistGitHubTokenWorkspace();
        persistRepository(9001L);
        ConnectedRepository monitor = buildMonitor(workspace, SHARED_NAME);
        monitor.setNativeId(701L);
        monitor = repositoryToMonitorRepository.saveAndFlush(monitor);
        long previousGeneration = monitor.getReaders().getProofGeneration();
        jdbc.update("""
                UPDATE github.connected_repository
                SET visibility_class = 'WORKSPACE', proof_state = 'PROVEN', proof_reason = 'PUBLIC_ON_PROVIDER',
                    repository_visibility_confirmed_at = statement_timestamp(),
                    public_observation_at = statement_timestamp(), %s
                WHERE id = ?
                """.formatted(WITH_CURRENT_ACCESS), monitor.getId());

        workspaceSyncTargetProvider.reconcileSyncTargetIdentity(monitor.getId(), 9001L, SHARED_NAME);

        var rebound = repositoryToMonitorRepository.findById(monitor.getId()).orElseThrow();
        assertThat(rebound.getNativeId()).isEqualTo(701L);
        assertThat(rebound.getReaders().getVisibilityClass()).isEqualTo(VisibilityClass.WORKSPACE);
        assertThat(rebound.getReaders().getProofGeneration()).isEqualTo(previousGeneration);
        assertThat(rebound.getRepositoryVisibilityConfirmedAt()).isNotNull();
        assertThat(rebound.getPublicObservationAt()).isNotNull();
    }

    @Test
    void shouldRefusePatMonitorCreationWhenDisconnectCommitsWhileItWaits() throws Exception {
        Workspace workspace = persistGitHubTokenWorkspace();
        persistRepository(9001L);
        Workspace other = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("ws-other-pat"));
        WorkspaceTestFixtures.retainedSource(other.getId());
        repositoryToMonitorRepository.saveAndFlush(buildMonitor(other, SHARED_NAME));
        Connection connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        assertThatThrownBy(() -> holdLockWhile(workspace, () -> disconnect(connection), List.of(() -> {
                    workspaceRepositoryMonitorService.addRepositoryToMonitor(
                            workspace.getWorkspaceSlug(), connection.getId(), SHARED_NAME);
                    return true;
                })))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(RepositorySelectionChangedException.class);
        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        other.getId(), WorkspaceTestFixtures.sourceId(other.getId()), SHARED_NAME))
                .isPresent();
        assertThat(repositoryRepository.findByNameWithOwner(SHARED_NAME)).isPresent();
    }

    @Test
    void shouldErasePatMonitorWhenCreationCommitsBeforeDisconnect() throws Exception {
        Workspace workspace = persistGitHubTokenWorkspace();
        persistRepository(9001L);
        Connection connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        // Row-lock waiters are granted in arrival order: creation commits first, then disconnect erases its monitor.
        holdLockWhile(
                workspace,
                () -> connectionRepository.acquireLifecycleLock(connection.getId(), workspace.getId()),
                List.of(
                        () -> {
                            workspaceRepositoryMonitorService.addRepositoryToMonitor(
                                    workspace.getWorkspaceSlug(), connection.getId(), SHARED_NAME);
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
        assertThat(repositoryRepository.findByNameWithOwner(SHARED_NAME)).isEmpty();
    }

    @Test
    void shouldRefuseManualCreationWhenPatConnectionBecomesAnAppWhileItWaits() throws Exception {
        Workspace workspace = persistGitHubTokenWorkspace();
        persistRepository(9001L);
        Connection connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        assertThatThrownBy(() -> holdLockWhile(
                        workspace,
                        () -> {
                            connectionRepository.acquireLifecycleLock(connection.getId(), workspace.getId());
                            var current = connectionRepository
                                    .findById(connection.getId())
                                    .orElseThrow();
                            current.setConfig(new GitHubAppConfig(INSTALLATION_ID, null));
                            connectionRepository.saveAndFlush(current);
                        },
                        List.of(() -> {
                            workspaceRepositoryMonitorService.addRepositoryToMonitor(
                                    workspace.getWorkspaceSlug(), connection.getId(), SHARED_NAME);
                            return true;
                        })))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(RepositorySelectionChangedException.class);
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();
    }

    @Test
    void shouldCreateOnePatMonitorWhenConcurrentCreatorsWaitOnTheLifecycleLock() throws Exception {
        Workspace workspace = persistGitHubTokenWorkspace();
        persistRepository(9001L);
        Connection connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        Callable<Boolean> create = () -> {
            try {
                workspaceRepositoryMonitorService.addRepositoryToMonitor(
                        workspace.getWorkspaceSlug(), connection.getId(), SHARED_NAME);
                return true;
            } catch (RepositoryAlreadyMonitoredException exception) {
                return false;
            }
        };
        assertThat(holdLockWhile(
                        workspace,
                        () -> connectionRepository.acquireLifecycleLock(connection.getId(), workspace.getId()),
                        List.of(create, create)))
                .containsExactlyInAnyOrder(true, false);
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .singleElement()
                .satisfies(monitor -> assertThat(monitor.getNativeId()).isEqualTo(9001L));
    }

    /* As a purge leaves the workspace: its connection ended. */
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
        OrganizationJobs.workspace(connection.getWorkspaceId())
                .run(() -> ConnectionFixtures.disconnect(
                        connectionLifecycle,
                        erasures,
                        connection,
                        new ConnectionLifecycle.Cause(
                                "DISCONNECT",
                                "SYSTEM",
                                "test",
                                UUID.randomUUID().toString(),
                                null),
                        mock(ConnectionStrategy.class)));
    }

    /**
     * Holds the lifecycle lock in {@code holder}'s open transaction while each contender, in order, waits behind it.
     * Contenders run like a request, with no transaction around them, so provider calls happen before their writes.
     */
    private <T> List<T> holdLockWhile(Workspace workspace, Runnable holder, List<Callable<T>> contenders)
            throws Exception {
        var release = new CountDownLatch(1);
        var blocker = new CompletableFuture<Integer>();
        try (var threads = Executors.newFixedThreadPool(contenders.size() + 1)) {
            var inWorkspace = OrganizationJobs.workspace(workspace.getId());
            var holding = threads.submit(OrganizationJobs.capture(() -> inWorkspace.run(() -> {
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
            })));
            try {
                int holderPid = blocker.get(20, SECONDS);
                var pending = new ArrayList<Future<T>>();
                for (var operation : contenders) {
                    pending.add(threads.submit(OrganizationJobs.captureCall(operation)));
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
        Workspace saved = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("ws-github-token"));
        Connection connection = new Connection(saved.getId(), IntegrationKind.GITHUB, new GitHubPatConfig(null));
        connection.setCredentials(new BearerToken(PAT, null), credentialConverter);
        connection.setDisplayName(saved.getAccountLogin());
        ConnectionFixtures.bindServer(connection, gitHubServer());
        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        connectionRepository.save(connection);
        return saved;
    }

    private long gitHubServer() {
        return Objects.requireNonNull(gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")))
                .getId());
    }

    private void persistRepository(long nativeId) {
        Repository repository = new Repository();
        repository.setNativeId(nativeId);
        repository.setName("shared-repo");
        repository.setNameWithOwner(SHARED_NAME);
        repository.setHtmlUrl("https://github.com/" + SHARED_NAME);
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setServerId(gitHubServer());
        repositoryRepository.save(repository);
    }

    private Workspace persistWorkspace(RepositorySelection selection) {
        var builder = WorkspaceTestFixtures.installationWorkspace(INSTALLATION_ID, "HephaestusTest")
                .withSlug(
                        "ws-install-" + INSTALLATION_ID + "-" + selection.name().toLowerCase(Locale.ENGLISH));
        // the provider classification used by
        // WorkspaceRepositoryMonitorService.isGitHubAppWorkspace pulls from the
        // Connection registry, so the fixture must persist the GitHub App connection
        // alongside the Workspace.
        Workspace workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaceRepository, connectionRepository, builder, INSTALLATION_ID);
        // Direct fixture inserts skip the server binding that ConnectionLifecycle makes on activation.
        jdbc.update(
                "UPDATE connection SET server_id=? WHERE workspace_id=? AND kind='GITHUB'",
                IdentityProviderFixtures.gitHub(gitProviderRepository).getId(),
                workspace.getId());
        WorkspaceTestFixtures.selectRepositories(workspace, selection);
        return workspace;
    }

    private void assertRenamedInPlace(
            Workspace workspace, ConnectedRepository monitor, Repository mirror, String canonicalName) {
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
                .extracting(ReviewScopeRepository::getItemId)
                .containsExactly(repositoryItem(monitor));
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
        repository.setServerId(Objects.requireNonNull(provider.getId()));
        return repositoryRepository.saveAndFlush(repository);
    }

    private Instant databaseTime() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT clock_timestamp()", (row, number) -> row.getTimestamp(1).toInstant()));
    }

    private ConnectedRepository monitorWithScope(Workspace workspace, String nameWithOwner, long nativeId) {
        ConnectedRepository monitor = buildMonitor(workspace, nameWithOwner);
        monitor.setNativeId(nativeId);
        monitor = repositoryToMonitorRepository.saveAndFlush(monitor);
        reviewScopeRepositoryRepository.saveAndFlush(
                new ReviewScopeRepository(workspace.getId(), repositoryItem(monitor), List.of("main")));
        return monitor;
    }

    private long repositoryItem(ConnectedRepository monitor) {
        Repository mirror = AcrossWorkspaces.all(repositoryRepository).stream()
                .filter(repository -> repository.getNativeId().equals(monitor.getNativeId()))
                .findFirst()
                .orElseThrow();
        return StoredWorkFixtures.selectPlace(monitor.getWorkspaceId(), monitor.getConnectionId(), mirror.getId())
                .itemId();
    }

    private ConnectedRepository buildMonitor(Workspace workspace, String nameWithOwner) {
        return connectedRepository(workspace, nameWithOwner, 99999L);
    }

    private InstallationRepositoryListing.InstallationRepository snapshot(
            long id, String nameWithOwner, String name, boolean isPrivate) {
        return new InstallationRepositoryListing.InstallationRepository(id, nameWithOwner, name, isPrivate);
    }
}
