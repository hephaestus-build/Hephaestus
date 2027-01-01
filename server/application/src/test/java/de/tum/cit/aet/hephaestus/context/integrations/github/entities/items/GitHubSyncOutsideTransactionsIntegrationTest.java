package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubTestEntities.confirm;
import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.access.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.TokenConnections;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.FragmentMergingDocumentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.exception.StaleRepositoryMetadataException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubTokenAccounts;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubRepositoryPagesFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlFragments;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuetype.GitHubIssueTypeSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuetype.IssueTypeRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.GitHubLabelProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.GitHubLabelSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.LabelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.lifecycle.UnclaimedTeamRetentionJob;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone.GitHubMilestoneProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone.GitHubMilestoneSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.GitHubOrganizationProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.GitHubOrganizationSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.GitHubRepositorySyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator.GitHubCollaboratorSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator.GitHubCollaboratorSyncService.CollaboratorListing;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator.GitHubReaderRemovals;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.GitHubTeamProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.GitHubTeamSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.TeamRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ProofReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.json.JacksonJsonDecoder;
import org.springframework.http.codec.json.JacksonJsonEncoder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/**
 * A repository sync asks GitHub with no transaction open, then writes what it received. A transaction open across the
 * request would hold a pooled connection and its row locks for as long as GitHub and the rate-limit waits take.
 */
@DisplayName("GitHub sync outside transactions")
class GitHubSyncOutsideTransactionsIntegrationTest extends BaseIntegrationTest {

    private static final String RATE_LIMIT =
            "\"rateLimit\":{\"cost\":1,\"limit\":5000,\"remaining\":4999,\"resetAt\":\"2030-01-01T00:00:00Z\"}";

    @Autowired
    private ApplicationContext context;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    // A plain mock, not a @MockitoBean: the services below are built over it, so the shared context stays unchanged.
    private final GitHubGraphQlClientProvider clients = mock(GitHubGraphQlClientProvider.class);
    private final SyncTargetProvider issueTypeScopes = mock(SyncTargetProvider.class);
    private HttpGraphQlClient client;

    /** The transactions of the source writes. */
    private TransactionTemplate transactions;

    /** Each request to GitHub: the thread that sent it, and whether that thread had a transaction open. */
    private final List<Request> requests = new CopyOnWriteArrayList<>();

    private record Request(String thread, boolean inTransaction) {}

    private static final long TEAM_OFFSET = 7_800_000L;

    /** GitHub's answers, in the order the sync asks. */
    private final Queue<String> answers = new ConcurrentLinkedQueue<>();

    /** What happens between the first answer and the second one. */
    private Runnable beforeSecondAnswer = () -> {};

    private long workspaceId;
    private SourceGrant grant;
    private long repositoryId;
    private long repositoryNativeId;

    /** Counts up, because the tests share one database and a random base can repeat an earlier test's IDs. */
    private static final AtomicLong GITHUB_IDS = new AtomicLong(2_000L);

    /**
     * The test's base for GitHub's own IDs. GitHub's {@code databaseId} is a 32-bit Int, and the repository sequence
     * can be far above that range when other tests moved it, so no GitHub ID derives from {@link #repositoryId}.
     */
    private long gitHubId;

    @BeforeEach
    void repositoryAndGitHub() {
        transactions = context.getBean(TransactionTemplate.class);
        String unique = UUID.randomUUID().toString();
        long installation = (unique.hashCode() & 0x7fffffffL) + 1L;
        workspaceId = Objects.requireNonNull(WorkspaceTestFixtures.persistInstallationWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.installationWorkspace(installation, "outside-" + unique),
                        installation)
                .getId());
        grant = SourceWritesFixture.grant(workspaceId, IntegrationKind.GITHUB);
        long serverId = Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() ->
                        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")))
                .getId());
        gitHubId = GITHUB_IDS.incrementAndGet();
        long nativeId = gitHubId * 1_000L;
        repositoryNativeId = nativeId;
        repositoryId =
                Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO github.repository(native_id,server_id,name,name_with_owner,is_private,is_archived,is_disabled,html_url,visibility)
                VALUES (?,?,'repo',?,false,false,false,'https://example.com/repo','PUBLIC') RETURNING id
                """, Long.class, nativeId, serverId, "outside/" + unique));

        JsonMapper mapper = GitHubGraphQlConfig.gitHubGraphQlObjectMapper(context.getBean(JsonMapper.class));
        // A response decodes its body with its own codecs, not with those of the client. Without GitHub's mapper here,
        // a number in the body has another Java type than in the application.
        var codecsOfGitHub = ExchangeStrategies.builder()
                .codecs(codecs -> codecs.customCodecs().register(new JacksonJsonDecoder(mapper)))
                .build();
        // A filter answers from the script, so no request leaves the test. The WebClient has no exchange function of
        // its own: with one, the GraphQL client would decode with default codecs instead of GitHub's mapper.
        WebClient github = WebClient.builder()
                .baseUrl("https://api.github.com/graphql")
                .filter((request, next) -> {
                    requests.add(new Request(
                            Thread.currentThread().getName(),
                            TransactionSynchronizationManager.isActualTransactionActive()));
                    if (requests.size() == 2) beforeSecondAnswer.run();
                    String body = Objects.requireNonNull(answers.poll(), "GitHub was asked more than the test answers");
                    if ("timeout".equals(body)) return Mono.error(new TimeoutException());
                    var status = switch (body) {
                        case "403" -> HttpStatus.FORBIDDEN;
                        case "503" -> HttpStatus.SERVICE_UNAVAILABLE;
                        default -> HttpStatus.OK;
                    };
                    return Mono.just(ClientResponse.create(status, codecsOfGitHub)
                            .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                            .body(body)
                            .build());
                })
                .build();
        client = HttpGraphQlClient.builder(github)
                .codecConfigurer(codecs -> {
                    codecs.customCodecs().register(new JacksonJsonEncoder(mapper));
                    codecs.customCodecs().register(new JacksonJsonDecoder(mapper));
                })
                .documentSource(new FragmentMergingDocumentSource(
                        List.of(
                                new ClassPathResource("graphql/github/operations/"),
                                new ClassPathResource("graphql/github/fragments/")),
                        List.of(".graphql", ".gql"),
                        List.of(
                                new ClassPathResource(GitHubGraphQlFragments.ACTOR_FRAGMENTS_RESOURCE),
                                new ClassPathResource(GitHubGraphQlFragments.COMMIT_ENRICHMENT_FIELDS_RESOURCE))))
                .build();
        when(clients.forScope(eq(workspaceId), any())).thenReturn(client);
        when(clients.forConnection(eq(workspaceId), any(), any())).thenReturn(client);
        lenient().when(clients.getRateLimitRemaining(workspaceId)).thenReturn(5000);
    }

    @Test
    void shouldAskGitHubWithNoTransactionOpenAndStoreTheRepository() {
        long nativeId = 4_000_000L + gitHubId;
        String name = "outside-org-" + repositoryId + "/fresh";
        serve("""
                {"data":{%s,"repository":{"databaseId":%d,"name":"fresh","nameWithOwner":"%s",
                "url":"https://github.com/%s","isPrivate":false,"isArchived":false,"isDisabled":false,
                "owner":{"__typename":"Organization","databaseId":%d,"login":"outside-org-%d"}}}}
                """.formatted(RATE_LIMIT, nativeId, name, name, 5_000_000L + gitHubId, repositoryId));

        long serverId = Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId());
        var metadata = context.getBean(RepositoryObservationStore.class)
                .capture(workspaceId, serverId, WorkspaceTestFixtures.sourceId(workspaceId), null)
                .forRepository(nativeId);
        var synced = repositories().syncRepository(workspaceId, name, serverId, nativeId, metadata);

        assertThat(synced).isPresent();
        assertThat(requests).containsExactly(new Request(Thread.currentThread().getName(), false));
        assertThat(jdbc.queryForObject("""
            SELECT o.login FROM github.repository r JOIN github.organization o ON o.id = r.organization_id
            WHERE r.native_id = ? AND r.name_with_owner = ?
            """, String.class, nativeId, name)).isEqualTo("outside-org-" + repositoryId);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldConfirmARecoveredRepositoryBeforeItsMirrorWrite(boolean privateRepository) {
        var repository = context.getBean(RepositoryRepository.class)
                .findById(repositoryId)
                .orElseThrow();
        var monitors = context.getBean(ConnectedRepositoryRepository.class);
        var monitor = monitors.saveAndFlush(connectedRepository(
                workspaces.findById(workspaceId).orElseThrow(),
                repository.getNameWithOwner(),
                repository.getNativeId()));
        var syncTargets = context.getBean(SyncTargetProvider.class);
        long serverId = Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId());
        syncTargets.recordRepositoryLoss(
                syncTargets.beginReadersProof(workspaceId, monitor.getId(), repository.getNativeId(), serverId));
        var read = syncTargets.beginReadersProof(workspaceId, monitor.getId(), repository.getNativeId(), serverId);
        var visibility = privateRepository ? Repository.Visibility.PRIVATE : Repository.Visibility.PUBLIC;
        serveRepositoryMetadata(repository, visibility);

        var synced = repositories()
                .syncRepository(workspaceId, repository.getNameWithOwner(), serverId, repository.getNativeId(), read);

        assertThat(synced).get().extracting(Repository::getVisibility).isEqualTo(visibility);
        var recovered = monitors.findById(monitor.getId()).orElseThrow();
        assertThat(recovered.getUnavailableSince()).isNull();
        assertThat(recovered.getUnavailableRetryAt()).isNull();
        assertThat(recovered.getRepositoryVisibilityConfirmedAt())
                .isEqualTo(privateRepository ? null : read.requestedAt());
        assertThat(recovered.getReaders().getProofGeneration()).isGreaterThan(read.generation());
        assertThat(recovered.getReaders().getProofReason())
                .isEqualTo(privateRepository ? ProofReason.AWAITING_READERS : ProofReason.PUBLIC_ON_PROVIDER);
        assertThat(requests).containsExactly(new Request(Thread.currentThread().getName(), false));
    }

    @Test
    void shouldKeepTheRepositoryNotPublicAfterADelayedPublicResponse() {
        var mirrors = context.getBean(RepositoryRepository.class);
        var repository = mirrors.findById(repositoryId).orElseThrow();
        var provider = IdentityProviderFixtures.gitHub(providers);
        var workspace = workspaces.findById(workspaceId).orElseThrow();
        WorkspaceTestFixtures.linkOrganization(workspace, organization().getId());
        var monitor = context.getBean(ConnectedRepositoryRepository.class)
                .saveAndFlush(connectedRepository(workspace, repository.getNameWithOwner(), repository.getNativeId()));
        var syncTargets = context.getBean(SyncTargetProvider.class);
        long serverId = Objects.requireNonNull(provider.getId());
        confirm(
                context.getBean(RepositoryObservationStore.class),
                syncTargets.beginReadersProof(workspaceId, monitor.getId(), repository.getNativeId(), serverId),
                true);
        // No account is named, so only a repository that counts as public is confirmed.
        var access = context.getBean(RepositoryReadAccess.class);
        BooleanSupplier countsAsPublic = () -> access.confirmedForAll(workspaceId, List.of(repositoryId), List::of)
                .contains(repositoryId);
        assertThat(countsAsPublic.getAsBoolean()).isTrue();

        var older = syncTargets.beginReadersProof(workspaceId, monitor.getId(), repository.getNativeId(), serverId);
        var newer = syncTargets.beginReadersProof(workspaceId, monitor.getId(), repository.getNativeId(), serverId);
        var sync = repositories();
        serveRepositoryMetadata(repository, Repository.Visibility.PRIVATE);
        assertThat(sync.syncRepository(
                        workspaceId, repository.getNameWithOwner(), serverId, repository.getNativeId(), newer))
                .isPresent();
        assertThat(countsAsPublic.getAsBoolean()).isFalse();

        serveRepositoryMetadata(repository, Repository.Visibility.PUBLIC);
        var rejected = catchThrowable(() -> sync.syncRepository(
                workspaceId, repository.getNameWithOwner(), serverId, repository.getNativeId(), older));

        assertSoftly(softly -> {
            softly.assertThat(mirrors.findById(repositoryId).orElseThrow().getVisibility())
                    .isEqualTo(Repository.Visibility.PRIVATE);
            softly.assertThat(countsAsPublic.getAsBoolean()).isFalse();
            softly.assertThat(rejected).isInstanceOf(StaleRepositoryMetadataException.class);
        });
    }

    /** GitHub shows another repository at the path of a copy, as after a deletion and a new one of the same name. */
    @Test
    void shouldStoreARepositoryAtThePathThatTheCopyOfAnotherOneHolds() {
        long nativeId = 4_500_000L + gitHubId;
        long serverId = Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId());
        String path = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT name_with_owner FROM github.repository WHERE id = ?", String.class, repositoryId));
        jdbc.update(
                "INSERT INTO github.connected_repository(workspace_id, connection_id, server_id,"
                        + " generated_paths, name_with_owner, native_id) VALUES (?, ?, ?, '[]', ?, ?)",
                workspaceId,
                WorkspaceTestFixtures.sourceId(workspaceId),
                serverId,
                path,
                repositoryNativeId);
        serve("""
                {"data":{%s,"repository":{"databaseId":%d,"name":"repo","nameWithOwner":"%s",
                "url":"https://github.com/%s","isPrivate":false,"isArchived":false,"isDisabled":false}}}
                """.formatted(RATE_LIMIT, nativeId, path, path));
        var read = context.getBean(RepositoryObservationStore.class)
                .capture(workspaceId, serverId, WorkspaceTestFixtures.sourceId(workspaceId), null)
                .forRepository(nativeId);

        var synced = repositories().syncRepository(workspaceId, path, serverId, nativeId, read);

        assertThat(synced).get().satisfies(repository -> {
            assertThat(repository.getNativeId()).isEqualTo(nativeId);
            assertThat(repository.getNameWithOwner()).isEqualTo(path);
        });
        assertThat(List.of(
                        Objects.requireNonNull(jdbc.queryForObject(
                                "SELECT name_with_owner FROM github.repository WHERE id = ?",
                                String.class,
                                repositoryId)),
                        Objects.requireNonNull(jdbc.queryForObject(
                                "SELECT name_with_owner FROM github.connected_repository WHERE workspace_id = ? AND"
                                        + " native_id = ?",
                                String.class,
                                workspaceId,
                                repositoryNativeId))))
                .as("the older copy and its monitor leave the path together")
                .containsOnly(path + "~" + repositoryNativeId);
    }

    /** A connection from before the ID was stored gets it while it works, so a reconnect finds it after a rename. */
    @Test
    void shouldRecordTheAccountOfATokenConnectionOnce() {
        var tokenWorkspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("token-" + UUID.randomUUID()));
        long connectionId =
                TokenConnections.connect(context, tokenWorkspace.getId(), new GitHubPatConfig(null), "acme", "token");
        assertThat(connections.findById(connectionId).orElseThrow().getRoot()).isNull();
        var accounts = context.getBean(GitHubTokenAccounts.class);

        accounts.recordAccount(tokenWorkspace.getId(), connectionId, 42L, "acme");
        accounts.recordAccount(tokenWorkspace.getId(), connectionId, 43L, "another");
        var root = connections.findById(connectionId).orElseThrow().getRoot();
        assertThat(root).isNotNull();
        assertThat(root.nativeId()).isEqualTo(42L);
        assertThat(root.path()).isEqualTo("acme");

        assertThat(jdbc.queryForObject(
                        "SELECT config->>'accountId' FROM connection WHERE id = ?", String.class, connectionId))
                .isEqualTo("42");
    }

    private void serveRepositoryMetadata(Repository repository, Repository.Visibility visibility) {
        serve("""
            {"data":{%s,"repository":{"databaseId":%d,"name":"repo","nameWithOwner":"%s",
            "url":"https://github.com/%s","isPrivate":%b,"visibility":"%s",
            "isArchived":false,"isDisabled":false}}}
            """.formatted(
                        RATE_LIMIT,
                        repository.getNativeId(),
                        repository.getNameWithOwner(),
                        repository.getNameWithOwner(),
                        visibility == Repository.Visibility.PRIVATE,
                        visibility));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldAskGitHubOnceWithNoTransactionOpenAndStoreTheTeams(boolean anotherTransactionWinsFirst) {
        if (anotherTransactionWinsFirst) loseTheFirstAttemptOfEachWrite();
        Organization organization = organization();
        long repositoryNativeId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT native_id FROM github.repository WHERE id = ?", Long.class, repositoryId));
        String slug = "outside-team-" + repositoryId;
        String member = "team-member-" + repositoryId;
        serve("""
                {"data":{%s,"organization":{"databaseId":%d,"teams":{"pageInfo":{"hasNextPage":false,"endCursor":null},"totalCount":1,
                "nodes":[{"__typename":"Team","id":"T_%d","databaseId":%d,"slug":"%s","name":"Outside team",
                "description":null,"privacy":"VISIBLE","url":"https://github.com/orgs/%s/teams/%s",
                "createdAt":"2025-01-01T00:00:00Z","updatedAt":"2025-01-02T00:00:00Z",
                "members":{"totalCount":1,"pageInfo":{"hasNextPage":false,"endCursor":null},"edges":[{"role":"MAINTAINER",
                "node":{"id":"U_%d","databaseId":%d,"login":"%s","avatarUrl":"https://avatars.example.com/u",
                "name":"A member","email":null,"createdAt":"2025-01-01T00:00:00Z","updatedAt":"2025-01-02T00:00:00Z"}}]},
                "parentTeam":null,
                "repositories":{"totalCount":1,"pageInfo":{"hasNextPage":false,"endCursor":null},"edges":[{"permission":"WRITE",
                "node":{"__typename":"Repository","id":"R_%d","databaseId":%d,"name":"repo","nameWithOwner":"outside/repo"}}]}}]}}}}
                """.formatted(
                        RATE_LIMIT,
                        organization.getNativeId(),
                        repositoryId,
                        7_000_000L + gitHubId,
                        slug,
                        organization.getLogin(),
                        slug,
                        repositoryId,
                        8_000_000L + gitHubId,
                        member,
                        repositoryId,
                        repositoryNativeId));

        OptionalInt synced = teams().syncTeamsForOrganization(workspaceId, organization.getLogin());

        assertThat(synced).hasValue(1);
        assertThat(requests).containsExactly(new Request(Thread.currentThread().getName(), false));
        long team = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM github.team WHERE organization_id = ? AND slug = ?",
                Long.class,
                organization.getId(),
                slug));
        assertThat(jdbc.queryForObject("""
                        SELECT tm.role FROM github.team_member tm JOIN provider_user u ON u.id = tm.user_id
                        WHERE tm.team_id = ? AND u.login = ?
                        """, String.class, team, member)).isEqualTo("MAINTAINER");
        assertThat(jdbc.queryForObject(
                        "SELECT permission FROM github.team_repository WHERE team_id = ? AND repository_id = ?",
                        String.class,
                        team,
                        repositoryId))
                .isEqualTo("WRITE");
    }

    /**
     * A member or repository list that a failed page cuts short, or whose last page does not say that it is the last,
     * removes nothing it did not reach: the members and permissions stay until a complete list says they are gone.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "failedNextPage",
                "firstPageWithoutPageInfo",
                "firstPageWithoutFlag",
                "nextPageWithoutPageInfo",
                "nextPageWithoutFlag"
            })
    void shouldKeepTheMembersAndPermissionsThatAnIncompleteTeamListDidNotReach(String cut) {
        Organization organization = organization();
        String slug = "partial-team-" + repositoryId;
        long first = Objects.requireNonNull(
                jdbc.queryForObject("SELECT native_id FROM github.repository WHERE id = ?", Long.class, repositoryId));
        long second = first + 1;
        long secondRepositoryId = secondRepository(second);
        String kept = "kept-member-" + repositoryId;
        String unreached = "unreached-member-" + repositoryId;
        var members = Map.of(kept, 8_100_000L + gitHubId, unreached, 8_200_000L + gitHubId);
        serve(teamListing(organization, slug, members, false, List.of(first, second), false));
        teams().syncTeamsForOrganization(workspaceId, organization.getLogin());

        // The next listing carries only the first page of each list.
        boolean more = !cut.startsWith("firstPage");
        String listing = teamListing(organization, slug, Map.of(kept, members.get(kept)), more, List.of(first), more);
        serve(
                switch (cut) {
                    case "firstPageWithoutPageInfo" ->
                        listing.replaceAll("\"pageInfo\":\\{\"hasNextPage\":false,\"endCursor\":\"[mr]1\"},", "");
                    case "firstPageWithoutFlag" ->
                        listing.replaceAll("\"hasNextPage\":false,(?=\"endCursor\":\"[mr]1\")", "");
                    default -> listing;
                });
        if (more) {
            for (String list : List.of("members", "repositories")) {
                serve(
                        "failedNextPage".equals(cut)
                                ? "{\"errors\":[{\"message\":\"Something went wrong\"}],\"data\":null}"
                                : """
                                {"data":{%s,"organization":{"team":{"__typename":"Team","databaseId":%d,
                                "%s":{%s"totalCount":2,"edges":[]}}}}}
                                """.formatted(
                                        RATE_LIMIT,
                                        7_500_000L + gitHubId,
                                        list,
                                        "nextPageWithoutFlag".equals(cut) ? "\"pageInfo\":{\"endCursor\":null}," : ""));
            }
        }
        OptionalInt synced = teams().syncTeamsForOrganization(workspaceId, organization.getLogin());

        // A list without an end can be of another team, so the time of the last sync stays.
        assertThat(synced).isEqualTo("failedNextPage".equals(cut) ? OptionalInt.of(1) : OptionalInt.empty());
        long team = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM github.team WHERE organization_id = ? AND slug = ?",
                Long.class,
                organization.getId(),
                slug));
        assertSoftly(softly -> {
            softly.assertThat(jdbc.queryForList("""
                            SELECT u.login FROM github.team_member tm JOIN provider_user u ON u.id = tm.user_id
                            WHERE tm.team_id = ?
                            """, String.class, team))
                    .as("members")
                    .containsExactlyInAnyOrder(kept, unreached);
            softly.assertThat(jdbc.queryForList(
                            "SELECT repository_id FROM github.team_repository WHERE team_id = ?", Long.class, team))
                    .as("repository permissions")
                    .containsExactlyInAnyOrder(repositoryId, secondRepositoryId);
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRemoveTheMemberAndPermissionThatACompleteTeamListOmits(boolean onTwoPages) {
        Organization organization = organization();
        String slug = "complete-team-" + repositoryId;
        long first = Objects.requireNonNull(
                jdbc.queryForObject("SELECT native_id FROM github.repository WHERE id = ?", Long.class, repositoryId));
        long second = first + 1;
        secondRepository(second);
        String kept = "listed-" + repositoryId;
        long keptId = 8_300_000L + gitHubId;
        Map<String, Long> members = Map.of(kept, keptId, "omitted-" + repositoryId, 8_400_000L + gitHubId);
        serve(teamListing(organization, slug, members, false, List.of(first, second), false));
        teams().syncTeamsForOrganization(workspaceId, organization.getLogin());
        serve(teamListing(organization, slug, Map.of(kept, keptId), onTwoPages, List.of(first), onTwoPages));
        if (onTwoPages) {
            for (String list : List.of("members", "repositories")) {
                serve("""
                        {"data":{%s,"organization":{"team":{"__typename":"Team","databaseId":%d,
                        "%s":{"pageInfo":{"hasNextPage":false,"endCursor":null},"totalCount":1,"edges":[]}}}}}
                        """.formatted(RATE_LIMIT, 7_500_000L + gitHubId, list));
            }
        }

        teams().syncTeamsForOrganization(workspaceId, organization.getLogin());

        assertThat(jdbc.queryForList("""
                        SELECT u.login FROM github.team t JOIN github.team_member tm ON tm.team_id = t.id
                        JOIN provider_user u ON u.id = tm.user_id WHERE t.organization_id = ? AND t.slug = ?
                        """, String.class, organization.getId(), slug))
                .containsExactly(kept);
        assertThat(jdbc.queryForList("""
                        SELECT p.repository_id FROM github.team t JOIN github.team_repository p ON p.team_id = t.id
                        WHERE t.organization_id = ? AND t.slug = ?
                        """, Long.class, organization.getId(), slug))
                .containsExactly(repositoryId);
    }

    @ParameterizedTest
    @ValueSource(strings = {"neither", "members", "repositories"})
    void shouldAcceptAdditionalTeamPagesOnlyForTheListedTeam(String changedPage) {
        Organization organization = organization();
        String slug = "paged-team-" + repositoryId;
        long teamId = 7_500_000L + gitHubId;
        boolean sameTeam = "neither".equals(changedPage);
        long replacementId = 7_550_000L + gitHubId;
        String existing = "existing-" + repositoryId;
        if (!sameTeam) {
            // The mirror has already recorded the new holder of the slug with its own grants.
            serve(teamListing(
                    organization,
                    slug,
                    replacementId,
                    Map.of(existing, 8_200_000L + gitHubId),
                    false,
                    List.of(repositoryNativeId),
                    false));
            assertThat(teams().syncTeamsForOrganization(workspaceId, organization.getLogin()))
                    .hasValue(1);
        }
        long memberPageId = "members".equals(changedPage) ? replacementId : teamId;
        long repositoryPageId = "repositories".equals(changedPage) ? replacementId : teamId;
        serve(teamListing(organization, slug, teamId, Map.of(), true, List.of(), true));
        serve("""
                {"data":{%s,"organization":{"team":{"__typename":"Team","databaseId":%d,
                "members":{"totalCount":1,"pageInfo":{"hasNextPage":false,"endCursor":null},
                "edges":[{"role":"MEMBER","node":{"id":"U_page","databaseId":%d,"login":"page-%d",
                "avatarUrl":"https://avatars.example.com/u","name":"A member","email":null,
                "createdAt":"2025-01-01T00:00:00Z","updatedAt":"2025-01-02T00:00:00Z"}}]}}}}}
                """.formatted(RATE_LIMIT, memberPageId, 8_100_000L + gitHubId, repositoryId));
        serve("""
                {"data":{%s,"organization":{"team":{"__typename":"Team","databaseId":%d,
                "repositories":{"totalCount":1,"pageInfo":{"hasNextPage":false,"endCursor":null},
                "edges":[{"permission":"WRITE","node":{"__typename":"Repository","id":"R_%d","databaseId":%d,
                "name":"repo","nameWithOwner":"outside/repo"}}]}}}}}
                """.formatted(RATE_LIMIT, repositoryPageId, repositoryNativeId, repositoryNativeId));

        int before = requests.size();
        assertThat(teams().syncTeamsForOrganization(workspaceId, organization.getLogin()))
                .isEqualTo(sameTeam ? OptionalInt.of(1) : OptionalInt.empty());
        assertThat(requests.size() - before)
                .as("the read stops at the page of the other team")
                .isEqualTo("members".equals(changedPage) ? 2 : 3);

        long stored = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM github.team WHERE organization_id = ? AND slug = ?",
                Long.class,
                organization.getId(),
                slug));
        assertThat(jdbc.queryForList(
                        "SELECT native_id FROM github.team WHERE organization_id = ?",
                        Long.class,
                        organization.getId()))
                .containsExactly(sameTeam ? teamId : replacementId);
        assertThat(jdbc.queryForList("""
                        SELECT u.login FROM github.team_member tm JOIN provider_user u ON u.id = tm.user_id
                        WHERE tm.team_id = ?
                        """, String.class, stored))
                .containsExactly(sameTeam ? "page-" + repositoryId : existing);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM github.team_repository WHERE team_id = ? AND repository_id = ?",
                        Long.class,
                        stored,
                        repositoryId))
                .isEqualTo(1L);
    }

    @Test
    void shouldStoreNoTeamMemberWhoWasErasedAndRemoveTheirStoredMembershipWhenGitHubListsThem() {
        Organization organization = organization();
        String slug = "erased-team-" + repositoryId;
        String kept = "kept-member-" + repositoryId;
        String erased = "erased-member-" + repositoryId;
        String neverStored = "never-stored-" + repositoryId;
        long erasedNativeId = 8_500_000L + gitHubId;
        long neverStoredNativeId = 8_600_000L + gitHubId;
        var known = Map.of(kept, 8_550_000L + gitHubId, erased, erasedNativeId);
        serve(teamListing(organization, slug, known, false, List.of(repositoryNativeId), false));
        teams().syncTeamsForOrganization(workspaceId, organization.getLogin());
        long team = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM github.team WHERE organization_id = ? AND slug = ?",
                Long.class,
                organization.getId(),
                slug));
        assertThat(teamMembers(team)).containsExactlyInAnyOrder(kept, erased);
        for (long nativeId : List.of(erasedNativeId, neverStoredNativeId)) {
            jdbc.update(
                    "INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind)"
                            + " VALUES (?,?,?,'','ERASED')",
                    UUID.randomUUID(),
                    organization.getServerId(),
                    Long.toString(nativeId));
        }

        var listed = new HashMap<>(known);
        listed.put(neverStored, neverStoredNativeId);
        serve(teamListing(organization, slug, listed, false, List.of(repositoryNativeId), false));
        assertThat(teams().syncTeamsForOrganization(workspaceId, organization.getLogin()))
                .hasValue(1);

        assertThat(teamMembers(team)).containsExactly(kept);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_user WHERE native_number = ? AND server_id = ?",
                        Long.class,
                        neverStoredNativeId,
                        organization.getServerId()))
                .isZero();
    }

    private List<@Nullable String> teamMembers(long teamId) {
        return jdbc.queryForList(
                "SELECT u.login FROM github.team_member tm JOIN provider_user u ON u.id = tm.user_id WHERE tm.team_id = ?",
                String.class,
                teamId);
    }

    /**
     * A stale membership that another transaction deletes first, as the erasure sweep can, does not roll back the team
     * sync: the sync still commits its other writes.
     */
    @Test
    void shouldCommitTheTeamWhenAnotherTransactionDeletesAStaleMembershipFirst() throws Exception {
        Organization organization = organization();
        String slug = "stale-team-" + repositoryId;
        long repositoryNativeId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT native_id FROM github.repository WHERE id = ?", Long.class, repositoryId));
        String kept = "kept-member-" + repositoryId;
        String stale = "stale-member-" + repositoryId;
        // A second stale member that nothing else deletes: the sync's own delete removes it.
        String gone = "gone-member-" + repositoryId;
        var members = Map.of(kept, 8_300_000L + gitHubId, stale, 8_400_000L + gitHubId, gone, 8_450_000L + gitHubId);
        serve(teamListing(organization, slug, members, false, List.of(repositoryNativeId), false));
        teams().syncTeamsForOrganization(workspaceId, organization.getLogin());
        long team = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM github.team WHERE organization_id = ? AND slug = ?",
                Long.class,
                organization.getId(),
                slug));
        jdbc.update("UPDATE github.team SET last_sync_at = now() - interval '1 day' WHERE id = ?", team);
        long staleUserId = Objects.requireNonNull(jdbc.queryForObject("""
                SELECT tm.user_id FROM github.team_member tm JOIN provider_user u ON u.id = tm.user_id
                WHERE tm.team_id = ? AND u.login = ?
                """, Long.class, team, stale));

        serve(teamListing(
                organization, slug, Map.of(kept, members.get(kept)), false, List.of(repositoryNativeId), false));
        var deletion = HeldTransaction.holdIn(
                new TransactionTemplate(transactionManager),
                jdbc,
                () -> jdbc.update(
                        "DELETE FROM github.team_member WHERE team_id = ? AND user_id = ?", team, staleUserId));
        var sync = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(
                () -> teams().syncTeamsForOrganization(workspaceId, organization.getLogin())));
        deletion.commitAfter(
                sync,
                () -> assertThat(sync).as("the sync waits for the deleted row").isNotDone());

        assertThat(sync.get(30, TimeUnit.SECONDS)).hasValue(1);
        assertThat(jdbc.queryForList("""
                        SELECT u.login FROM github.team_member tm JOIN provider_user u ON u.id = tm.user_id
                        WHERE tm.team_id = ?
                        """, String.class, team)).containsExactly(kept);
        assertThat(jdbc.queryForObject(
                        "SELECT last_sync_at > now() - interval '1 hour' FROM github.team WHERE id = ?",
                        Boolean.class,
                        team))
                .as("the sync committed")
                .isTrue();
    }

    /**
     * A team that GitHub no longer lists is deleted with its memberships. One that another transaction deletes first,
     * as the erasure sweep can, does not roll back the sync: the team goes, and the listed team is stored.
     */
    @Test
    void shouldRemoveAStaleTeamWhenAnotherTransactionDeletesItsMembershipFirst() throws Exception {
        Organization organization = organization();
        long repositoryNativeId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT native_id FROM github.repository WHERE id = ?", Long.class, repositoryId));
        String goneSlug = "gone-team-" + repositoryId;
        String goneMember = "gone-team-member-" + repositoryId;
        serve(teamListing(
                organization,
                goneSlug,
                7_600_000L + gitHubId,
                Map.of(goneMember, 8_500_000L + gitHubId),
                false,
                List.of(repositoryNativeId),
                false));
        teams().syncTeamsForOrganization(workspaceId, organization.getLogin());
        long goneTeam = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM github.team WHERE organization_id = ? AND slug = ?",
                Long.class,
                organization.getId(),
                goneSlug));
        long goneMemberId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT user_id FROM github.team_member WHERE team_id = ?", Long.class, goneTeam));

        String keptSlug = "listed-team-" + repositoryId;
        String keptMember = "listed-team-member-" + repositoryId;
        serve(teamListing(
                organization,
                keptSlug,
                7_700_000L + gitHubId,
                Map.of(keptMember, 8_600_000L + gitHubId),
                false,
                List.of(repositoryNativeId),
                false));
        var deletion = HeldTransaction.holdIn(
                new TransactionTemplate(transactionManager),
                jdbc,
                () -> jdbc.update(
                        "DELETE FROM github.team_member WHERE team_id = ? AND user_id = ?", goneTeam, goneMemberId));
        var sync = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(
                () -> teams().syncTeamsForOrganization(workspaceId, organization.getLogin())));
        deletion.commitAfter(
                sync,
                () -> assertThat(sync).as("the sync waits for the deleted row").isNotDone());

        assertThat(sync.get(30, TimeUnit.SECONDS)).hasValue(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM github.team WHERE id = ?", Long.class, goneTeam))
                .as("the stale team is deleted")
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT native_id FROM github.team WHERE organization_id = ? AND slug = ?",
                        Long.class,
                        organization.getId(),
                        keptSlug))
                .as("the listed team is a row of its own")
                .isEqualTo(7_700_000L + gitHubId);
        assertThat(jdbc.queryForList("""
                        SELECT u.login FROM github.team_member tm JOIN github.team t ON t.id = tm.team_id
                        JOIN provider_user u ON u.id = tm.user_id WHERE t.organization_id = ? AND t.slug = ?
                        """, String.class, organization.getId(), keptSlug))
                .containsExactly(keptMember);
    }

    /**
     * One team listing page with the given members (login to GitHub id) and repositories, and whether each list has a
     * next page.
     */
    private String teamListing(
            Organization organization,
            String slug,
            Map<String, Long> members,
            boolean moreMembers,
            List<Long> repositoryNativeIds,
            boolean moreRepositories) {
        return teamListing(
                organization, slug, 7_500_000L + gitHubId, members, moreMembers, repositoryNativeIds, moreRepositories);
    }

    /** One team listing page as above, for the team with GitHub id {@code teamDatabaseId}. */
    private String teamListing(
            Organization organization,
            String slug,
            long teamDatabaseId,
            Map<String, Long> members,
            boolean moreMembers,
            List<Long> repositoryNativeIds,
            boolean moreRepositories) {
        String memberEdges = members.entrySet().stream()
                .map(member -> """
                    {"role":"MEMBER","node":{"id":"U_%s","databaseId":%d,"login":"%s",
                    "avatarUrl":"https://avatars.example.com/u","name":"A member","email":null,
                    "createdAt":"2025-01-01T00:00:00Z","updatedAt":"2025-01-02T00:00:00Z"}}\
                    """.formatted(member.getKey(), member.getValue(), member.getKey()))
                .collect(Collectors.joining(","));
        String repositoryEdges = repositoryNativeIds.stream()
                .map(nativeId -> """
                    {"permission":"WRITE","node":{"__typename":"Repository","id":"R_%d","databaseId":%d,
                    "name":"repo","nameWithOwner":"outside/repo"}}\
                    """.formatted(nativeId, nativeId))
                .collect(Collectors.joining(","));
        return """
                {"data":{%s,"organization":{"databaseId":%d,"teams":{"pageInfo":{"hasNextPage":false,"endCursor":null},"totalCount":1,
                "nodes":[{"__typename":"Team","id":"T_%s","databaseId":%d,"slug":"%s","name":"%s",
                "description":null,"privacy":"VISIBLE","url":"https://github.com/orgs/%s/teams/%s",
                "createdAt":"2025-01-01T00:00:00Z","updatedAt":"2025-01-02T00:00:00Z",
                "members":{"totalCount":%d,"pageInfo":{"hasNextPage":%s,"endCursor":"m1"},"edges":[%s]},
                "parentTeam":null,
                "repositories":{"totalCount":%d,"pageInfo":{"hasNextPage":%s,"endCursor":"r1"},"edges":[%s]}}]}}}}
                """.formatted(
                        RATE_LIMIT,
                        organization.getNativeId(),
                        slug,
                        teamDatabaseId,
                        slug,
                        slug,
                        organization.getLogin(),
                        slug,
                        members.size() + (moreMembers ? 1 : 0),
                        moreMembers,
                        memberEdges,
                        repositoryNativeIds.size() + (moreRepositories ? 1 : 0),
                        moreRepositories,
                        repositoryEdges);
    }

    /** The next list ends before it reaches the parent, or another team that GitHub now names as the parent. */
    @ParameterizedTest
    @CsvSource({"parent,parent", "other,other", "unknown,parent", "none,none"})
    void shouldChangeAParentThatAnIncompleteTeamListDidNotReachOnlyWhenItIsKnown(String named, String expected) {
        Organization organization = organization();
        Map<String, Long> nativeIds = Map.of(
                "parent", 7_600_000L + gitHubId, "other", 7_700_000L + gitHubId, "unknown", 7_800_000L + gitHubId);
        serve(teamPage(organization, "parent", nativeIds.get("parent"), null, true));
        serve(teamPage(organization, "other", nativeIds.get("other"), null, true));
        serve(teamPage(organization, "child", 7_500_000L + gitHubId, nativeIds.get("parent"), false));
        assertThat(teams().syncTeamsForOrganization(workspaceId, organization.getLogin()))
                .hasValue(3);
        assertThat(parentOf(organization, "child")).isEqualTo("parent");

        serve(teamPage(organization, "child", 7_500_000L + gitHubId, nativeIds.get(named), true));
        serve("{\"errors\":[{\"message\":\"Something went wrong\"}],\"data\":null}");

        assertThat(teams().syncTeamsForOrganization(workspaceId, organization.getLogin()))
                .isEmpty();
        assertThat(parentOf(organization, "child")).isEqualTo(expected);
    }

    /** One page with one team, of a list of three. */
    private String teamPage(
            Organization organization, String slug, @Nullable Long nativeId, @Nullable Long parent, boolean more) {
        String page = teamListing(
                        organization, slug, Objects.requireNonNull(nativeId), Map.of(), false, List.of(), false)
                .replace("\"totalCount\":1,", "\"totalCount\":3,");
        if (more)
            page = page.replace(
                    "\"teams\":{\"pageInfo\":{\"hasNextPage\":false,\"endCursor\":null}",
                    "\"teams\":{\"pageInfo\":{\"hasNextPage\":true,\"endCursor\":\"" + slug + "\"}");
        return parent == null
                ? page
                : page.replace(
                        "\"parentTeam\":null",
                        "\"parentTeam\":{\"__typename\":\"Team\",\"databaseId\":" + parent + "}");
    }

    private String parentOf(Organization organization, String slug) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT coalesce(p.slug, 'none') FROM github.team t LEFT JOIN github.team p ON p.id = t.parent_id
                WHERE t.organization_id = ? AND t.slug = ?
                """, String.class, organization.getId(), slug));
    }

    /** GitHub gives a free name to another organization, and both can have a team with the same slug. */
    @Test
    void shouldKeepATeamWithItsSettingsWhenAnotherOrganizationTakesTheNameOfItsOwn() {
        Organization renamed = organization();
        String slug = "shared-slug-" + repositoryId;
        String member = "renamed-member-" + repositoryId;
        long team = syncedTeam(renamed, slug, member);
        hide(team);
        Organization successor = renameAndPassOnTheName(renamed);
        serve(teamListing(successor, slug, 7_900_000L + gitHubId, Map.of(), false, List.of(), false));

        assertThat(teams().syncTeamsForOrganization(workspaceId, successor.getLogin()))
                .hasValue(1);

        assertTeamIsWhole(team, renamed, slug, member);
        assertThat(jdbc.queryForObject(
                        "SELECT slug FROM github.team WHERE organization_id = ?", String.class, successor.getId()))
                .isEqualTo(slug);
    }

    @Test
    void shouldRemoveADeletedTeamOfARenamedOrganizationAndKeepTheTeamThatHasItsFormerName() {
        Organization renamed = organization();
        String slug = "shared-slug-" + repositoryId;
        long deleted = syncedTeam(renamed, slug, "renamed-member-" + repositoryId);
        Organization successor = renameAndPassOnTheName(renamed);
        serve(teamListing(successor, slug, 7_900_000L + gitHubId, Map.of(), false, List.of(), false));
        teams().syncTeamsForOrganization(workspaceId, successor.getLogin());
        serve(teamListing(renamed, "other-" + repositoryId, 7_910_000L + gitHubId, Map.of(), false, List.of(), false));

        teams().syncTeamsForOrganization(workspaceId, renamed.getLogin());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM github.team WHERE id = ?", Long.class, deleted))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM github.team WHERE organization_id = ? AND slug = ?",
                        Long.class,
                        successor.getId(),
                        slug))
                .isEqualTo(1);
    }

    /** A team keeps no organization while no ID proves one. Its own organization's sync finds it by its GitHub ID. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldGiveATeamWithoutAnOrganizationToTheOneThatListsItWithItsSettings(boolean anotherSyncsFirst) {
        Organization own = organization();
        String slug = "unclaimed-" + repositoryId;
        String member = "unclaimed-member-" + repositoryId;
        long team = syncedTeam(own, slug, member);
        hide(team);
        jdbc.update(
                "UPDATE github.team SET organization_id = NULL, organization_missing_since = now() WHERE id = ?", team);
        if (anotherSyncsFirst) {
            Organization other = renameAndPassOnTheName(own);
            jdbc.update("UPDATE github.repository SET organization_id = ? WHERE id = ?", other.getId(), repositoryId);
            serve(teamListing(other, slug, 7_900_000L + gitHubId, Map.of(), false, List.of(), false));
            teams().syncTeamsForOrganization(workspaceId, other.getLogin());
            assertThat(jdbc.queryForObject("SELECT organization_id FROM github.team WHERE id = ?", Long.class, team))
                    .isNull();
            assertThat(hidden(team)).isTrue();
        }
        serve(teamListing(
                own,
                slug,
                TEAM_OFFSET + gitHubId,
                Map.of(member, 8_700_000L + gitHubId),
                false,
                List.of(repositoryNativeId),
                false));

        teams().syncTeamsForOrganization(workspaceId, own.getLogin());

        assertTeamIsWhole(team, own, slug, member);
    }

    /** The upgrade starts the 30 days. The last sync before it, however old, must not cost a team its settings. */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldDeleteATeamWithoutAnOrganizationOnlyWhenNoSyncClaimsItForThirtyDays(boolean listedOnDayFive) {
        Organization own = organization();
        String slug = "unclaimed-" + repositoryId;
        String member = "unclaimed-member-" + repositoryId;
        long team = teamThatTheUpgradeLeftWithoutAnOrganization(own, slug, member);
        hide(team);

        deleteUnclaimedTeamsOnDay(1);
        assertThat(hidden(team)).isTrue();

        if (listedOnDayFive) assertThat(syncedTeam(own, slug, member)).isEqualTo(team);
        finishTeamSyncOnDay(5);
        deleteUnclaimedTeamsOnDay(31);

        if (listedOnDayFive) {
            assertTeamIsWhole(team, own, slug, member);
        } else {
            assertThat(teamExists(team)).isFalse();
            assertThat(hidden(team)).isFalse();
        }
    }

    @UnboundEntryPoint
    @Test
    void shouldDeleteATeamWithoutSettingsAfterThirtyDaysWithoutASync() {
        String unique = "unclaimed-" + repositoryId;
        long team = teamThatTheUpgradeLeftWithoutAnOrganization(organization(), unique, unique + "-member");

        deleteUnclaimedTeamsOnDay(29);
        assertThat(teamExists(team)).isTrue();
        deleteUnclaimedTeamsOnDay(31);

        assertThat(teamExists(team)).isFalse();
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepTheSettingsOfAWorkspaceThatIsSuspendedForLongerThanTheRetention() {
        Organization own = organization();
        String slug = "unclaimed-" + repositoryId;
        String member = "unclaimed-member-" + repositoryId;
        long team = teamThatTheUpgradeLeftWithoutAnOrganization(own, slug, member);
        hide(team);
        finishTeamSyncOnDay(-60);
        var lifecycle = fixtureSql.asCaller(context.getBean(WorkspaceLifecycleService.class));
        lifecycle.suspendWorkspace(workspaceSlug());

        deleteUnclaimedTeamsOnDay(40);
        assertThat(hidden(team)).isTrue();

        lifecycle.resumeWorkspace(workspaceSlug());
        assertThat(syncedTeam(own, slug, member)).isEqualTo(team);
        finishTeamSyncOnDay(41);
        deleteUnclaimedTeamsOnDay(42);

        assertTeamIsWhole(team, own, slug, member);
    }

    @UnboundEntryPoint
    @Test
    void shouldDeleteATeamWithTheNextRunWhenItsSuspendedWorkspaceIsPurged() {
        String unique = "unclaimed-" + repositoryId;
        long team = teamThatTheUpgradeLeftWithoutAnOrganization(organization(), unique, unique + "-member");
        hide(team);
        var lifecycle = fixtureSql.asCaller(context.getBean(WorkspaceLifecycleService.class));
        lifecycle.suspendWorkspace(workspaceSlug());
        deleteUnclaimedTeamsOnDay(40);
        assertThat(teamExists(team)).isTrue();

        purgeIdle(lifecycle, workspaceSlug());
        deleteUnclaimedTeamsOnDay(41);

        assertThat(teamExists(team)).isFalse();
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepAHiddenTeamAndEveryPersonAndUsedMembershipWhenTheDailyDeletionTakesAnUnclaimedTeam() {
        Organization own = organization();
        String slug = "unclaimed-" + repositoryId;
        String member = "unclaimed-member-" + repositoryId;
        long gone = teamThatTheUpgradeLeftWithoutAnOrganization(own, slug, member);
        long hiddenTeam = teamWithTheMembersOf(gone, 7_920_000L + gitHubId, null);
        hide(hiddenTeam);
        long used = teamWithTheMembersOf(gone, 7_930_000L + gitHubId, own.getId());

        deleteUnclaimedTeamsOnDay(31);

        assertThat(teamExists(gone)).isFalse();
        assertThat(hidden(hiddenTeam)).isTrue();
        assertThat(membersOf(hiddenTeam)).containsExactly(member);
        assertThat(membersOf(used)).containsExactly(member);
    }

    /** Another team with the same members: of the organization, or without one as the upgrade leaves it. */
    private long teamWithTheMembersOf(long team, long nativeId, @Nullable Long organizationId) {
        long created = Objects.requireNonNull(
                jdbc.queryForObject("""
                INSERT INTO github.team (name, slug, organization_id, organization_missing_since, privacy, native_id, server_id,
                    created_at, updated_at)
                SELECT name, slug || '-' || ?::text, ?::bigint, CASE WHEN ?::bigint IS NULL THEN now() END, privacy, ?,
                    server_id, now(), now()
                FROM github.team WHERE id = ? RETURNING id
                """, Long.class, nativeId, organizationId, organizationId, nativeId, team));
        jdbc.update(
                "INSERT INTO github.team_member (team_id, user_id, role) SELECT ?, user_id, role FROM github.team_member"
                        + " WHERE team_id = ?",
                created,
                team);
        return created;
    }

    private List<@Nullable String> membersOf(long team) {
        return jdbc.queryForList(
                "SELECT u.login FROM github.team_member tm JOIN provider_user u ON u.id = tm.user_id WHERE tm.team_id = ?",
                String.class,
                team);
    }

    private long teamThatTheUpgradeLeftWithoutAnOrganization(Organization organization, String slug, String member) {
        return fixtureSql.first().bind().call(() -> {
            WorkspaceTestFixtures.linkOrganization(
                    workspaces.findById(workspaceId).orElseThrow(), organization.getId());
            long team = syncedTeam(organization, slug, member);
            jdbc.update("""
                UPDATE github.team SET organization_id = NULL, organization_missing_since = now(),
                    last_sync_at = now() - interval '60 days' WHERE id = ?
                """, team);
            return team;
        });
    }

    private void finishTeamSyncOnDay(int day) {
        fixtureSql.first().bind().run(() -> {
            var targets = context.getBean(SyncTargetProvider.class);
            targets.updateScopeSyncTimestamp(
                    workspaceId,
                    targets.beginListing(workspaceId, IntegrationKind.GITHUB),
                    WorkspaceSyncStates.Part.TEAMS,
                    Instant.now().plus(Duration.ofDays(day)));
        });
    }

    /** As {@code OrganizationJobAspect} runs it: once in each organization, before its transaction. */
    private void deleteUnclaimedTeamsOnDay(int day) {
        fixtureSql.first().bind().run(() -> {
            var job = new UnclaimedTeamRetentionJob(
                    context.getBean(TeamRepository.class),
                    context.getBean(WorkspaceSyncStates.class),
                    Clock.offset(Clock.systemUTC(), Duration.ofDays(day)));
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> job.deleteUnclaimed());
        });
    }

    private boolean teamExists(long team) {
        return fixtureSql.asCaller(context.getBean(TeamRepository.class)).existsById(team);
    }

    private String workspaceSlug() {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT slug FROM workspace WHERE id = ?", String.class, workspaceId));
    }

    /** A team that the sync stored, with one member and one repository. */
    private long syncedTeam(Organization organization, String slug, String member) {
        return fixtureSql.first().bind().call(() -> {
            serve(teamListing(
                    organization,
                    slug,
                    TEAM_OFFSET + gitHubId,
                    Map.of(member, 8_700_000L + gitHubId),
                    false,
                    List.of(repositoryNativeId),
                    false));
            teams().syncTeamsForOrganization(workspaceId, organization.getLogin());
            return Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT id FROM github.team WHERE organization_id = ? AND slug = ?",
                    Long.class,
                    organization.getId(),
                    slug));
        });
    }

    private Organization renameAndPassOnTheName(Organization organization) {
        String name = organization.getLogin();
        var organizations = context.getBean(OrganizationRepository.class);
        organization.setLogin(name + "-renamed");
        organizations.saveAndFlush(organization);
        Organization successor = new Organization();
        successor.setNativeId(3_900_000L + gitHubId);
        successor.setLogin(name);
        successor.setHtmlUrl("https://github.com/" + name);
        successor.setServerId(organization.getServerId());
        return organizations.saveAndFlush(successor);
    }

    /** What a person set for the team in the workspace: that it is hidden. */
    private void hide(long team) {
        jdbc.update(
                "INSERT INTO github.workspace_team (workspace_id, team_id, hidden) VALUES (?, ?, true)",
                workspaceId,
                team);
    }

    private boolean hidden(long team) {
        return !jdbc.queryForList("SELECT 1 FROM github.workspace_team WHERE team_id = ? AND hidden", team)
                .isEmpty();
    }

    private void assertTeamIsWhole(long team, Organization organization, String slug, String member) {
        assertThat(jdbc.queryForMap("SELECT organization_id, slug FROM github.team WHERE id = ?", team))
                .containsEntry("organization_id", organization.getId())
                .containsEntry("slug", slug);
        assertThat(membersOf(team)).containsExactly(member);
        assertThat(jdbc.queryForList(
                        "SELECT repository_id FROM github.team_repository WHERE team_id = ?", Long.class, team))
                .containsExactly(repositoryId);
        assertThat(hidden(team)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldAskGitHubOnceWithNoTransactionOpenAndStoreTheMilestones(boolean anotherTransactionWinsFirst) {
        if (anotherTransactionWinsFirst) loseTheFirstAttemptOfEachWrite();
        serve(milestonePage());

        var synced = milestones().syncMilestonesForRepository(workspaceId, repositoryId);

        assertThat(synced).isEqualTo(SyncResult.completed(1));
        assertThat(requests).containsExactly(new Request(Thread.currentThread().getName(), false));
        assertThat(jdbc.queryForObject(
                        "SELECT title FROM github.milestone WHERE repository_id = ? AND number = 7",
                        String.class,
                        repositoryId))
                .isEqualTo("Release 1.0");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldAskGitHubOnceWithNoTransactionOpenAndStoreTheLabels(boolean anotherTransactionWinsFirst) {
        if (anotherTransactionWinsFirst) loseTheFirstAttemptOfEachWrite();
        serve(labelPage());

        var synced = labels().syncLabelsForRepository(workspaceId, repositoryId);

        assertThat(synced).isEqualTo(SyncResult.completed(1));
        assertThat(requests).containsExactly(new Request(Thread.currentThread().getName(), false));
        assertThat(jdbc.queryForObject(
                        "SELECT color FROM github.label WHERE repository_id = ? AND name = 'bug'",
                        String.class,
                        repositoryId))
                .isEqualTo("d73a4a");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldAskGitHubOnceWithNoTransactionOpenAndStoreTheCollaborators(boolean anotherTransactionWinsFirst) {
        if (anotherTransactionWinsFirst) loseTheFirstAttemptOfEachWrite();
        String login = "collaborator-" + repositoryId;
        serve(collaboratorsPage(
                repositoryNativeId,
                "\"pageInfo\":{\"hasNextPage\":false,\"endCursor\":null},\"totalCount\":1",
                collaborator(login, 1)));

        CollaboratorListing listing = collaborators().listCollaborators(workspaceId, repositoryId, repositoryNativeId);
        int synced = collaborators().storeCollaborators(repositoryId, listing);

        assertThat(listing.outcome()).isEqualTo(CollaboratorListing.Outcome.COMPLETE);
        assertThat(listing.collaborators())
                .extracting(collaborator -> collaborator.user().databaseId())
                .containsExactly(readerId(1));
        assertThat(synced).isEqualTo(1);
        assertThat(requests).containsExactly(new Request(Thread.currentThread().getName(), false));
        assertThat(jdbc.queryForObject("""
                        SELECT rc.permission FROM github.repository_collaborator rc JOIN provider_user u ON u.id = rc.user_id
                        WHERE rc.repository_id = ? AND u.login = ?
                        """, String.class, repositoryId, login)).isEqualTo("WRITE");
    }

    /** A user listed twice hides a user not listed at all: the edge count alone would match GitHub's count. */
    @Test
    void shouldNotProveTheReadersWhenAListingNamesOneUserTwice() {
        String login = "twice-" + repositoryId;
        serve(collaboratorsPage(
                repositoryNativeId,
                "\"pageInfo\":{\"hasNextPage\":false,\"endCursor\":null},\"totalCount\":2",
                collaborator(login, 1) + "," + collaborator(login, 1)));

        CollaboratorListing listing = collaborators().listCollaborators(workspaceId, repositoryId, repositoryNativeId);

        assertThat(listing.outcome()).isEqualTo(CollaboratorListing.Outcome.INCOMPLETE);
    }

    /** The generated model reads a missing count as zero and a missing page flag as false. */
    @Test
    void shouldNotProveTheReadersWhenAPageOmitsItsCountAndPageFlag() {
        serve(collaboratorsPage(repositoryNativeId, "\"pageInfo\":{}", ""));

        CollaboratorListing listing = collaborators().listCollaborators(workspaceId, repositoryId, repositoryNativeId);

        assertThat(listing.outcome()).isEqualTo(CollaboratorListing.Outcome.INCOMPLETE);
    }

    @Test
    void shouldNotProveTheReadersWhenACursorDoesNotMoveOn() {
        String login = "stalled-" + repositoryId;
        serve(collaboratorsPage(
                repositoryNativeId,
                "\"pageInfo\":{\"hasNextPage\":true,\"endCursor\":null},\"totalCount\":2",
                collaborator(login, 1)));

        CollaboratorListing listing = collaborators().listCollaborators(workspaceId, repositoryId, repositoryNativeId);

        assertThat(listing.outcome()).isEqualTo(CollaboratorListing.Outcome.INCOMPLETE);
    }

    /** The returned id must match both the monitor and the shared repository, even if they disagree. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldDiscardAListingWhenAPageIsAboutAnotherRepository(boolean matchesMonitor) {
        String login = "elsewhere-" + repositoryId;
        String former = storedReader("former-" + repositoryId);
        long monitorId = repositoryNativeId + 1;
        serve(collaboratorsPage(
                matchesMonitor ? monitorId : repositoryNativeId,
                "\"pageInfo\":{\"hasNextPage\":false,\"endCursor\":null},\"totalCount\":1",
                collaborator(login, 1)));

        var sync = collaborators();
        var listing = sync.listCollaborators(workspaceId, repositoryId, monitorId);

        assertThat(listing.outcome()).isEqualTo(CollaboratorListing.Outcome.INCOMPLETE);
        assertThat(listing.collaborators()).isEmpty();
        assertThat(sync.storeCollaborators(repositoryId, listing)).isZero();
        assertThat(storedLogins()).containsExactly(former);
        assertThat(readersListed()).isFalse();
    }

    /** Enterprise members outside the organization read an internal repository, and its collaborators omit them. */
    @Test
    void shouldReportThatAnInternalRepositorysReadersCannotBeListed() {
        String login = "internal-" + repositoryId;
        serve(collaboratorsPage(
                repositoryNativeId,
                "INTERNAL",
                "\"pageInfo\":{\"hasNextPage\":true,\"endCursor\":\"next\"},\"totalCount\":2",
                collaborator(login, 1)));
        serve(collaboratorsPage(
                repositoryNativeId,
                "INTERNAL",
                "\"pageInfo\":{\"hasNextPage\":false,\"endCursor\":null},\"totalCount\":2",
                collaborator(login + "-second", 2)));

        var sync = collaborators();
        var listing = sync.listCollaborators(workspaceId, repositoryId, repositoryNativeId);
        assertThat(listing.outcome()).isEqualTo(CollaboratorListing.Outcome.NOT_LISTABLE);
        assertThat(sync.storeCollaborators(repositoryId, listing)).isEqualTo(2);
        assertThat(readersListed()).isTrue();

        // A stopped second page cannot prune the second collaborator from the mirror.
        serve(collaboratorsPage(
                repositoryNativeId,
                "INTERNAL",
                "\"pageInfo\":{\"hasNextPage\":true,\"endCursor\":\"next\"},\"totalCount\":2",
                collaborator(login, 1)));
        serve("""
                {"data":{%s,"repository":null},"errors":[{"type":"RESOURCE_LIMITS_EXCEEDED",
                "message":"Query resource limit exceeded"}]}
                """.formatted(RATE_LIMIT));
        var interrupted = sync.listCollaborators(workspaceId, repositoryId, repositoryNativeId);
        assertThat(interrupted.outcome()).isEqualTo(CollaboratorListing.Outcome.INCOMPLETE);
        assertThat(sync.storeCollaborators(repositoryId, interrupted)).isZero();
        assertThat(readersListed()).isFalse();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM github.repository_collaborator WHERE repository_id = ?",
                        Integer.class,
                        repositoryId))
                .isEqualTo(2);

        serve(collaboratorsPage(
                repositoryNativeId,
                "INTERNAL",
                "\"pageInfo\":{\"hasNextPage\":false,\"endCursor\":null},\"totalCount\":1",
                collaborator(login, 1)));
        var refreshed = sync.listCollaborators(workspaceId, repositoryId, repositoryNativeId);
        assertThat(refreshed.outcome()).isEqualTo(CollaboratorListing.Outcome.NOT_LISTABLE);
        assertThat(sync.storeCollaborators(repositoryId, refreshed)).isOne();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM github.repository_collaborator WHERE repository_id = ?",
                        Integer.class,
                        repositoryId))
                .isOne();
    }

    @Test
    void shouldKeepTheRepositoryWhenGitHubCannotCompleteTheQuery() {
        serve("""
                {"data":{%s,"repository":null},"errors":[{"type":"RESOURCE_LIMITS_EXCEEDED",
                "message":"Query resource limit exceeded"}]}
                """.formatted(RATE_LIMIT));

        var listing = collaborators().listCollaborators(workspaceId, repositoryId, repositoryNativeId);

        assertThat(listing.outcome()).isEqualTo(CollaboratorListing.Outcome.INCOMPLETE);
    }

    @Test
    void shouldReportARepositoryThatGitHubNoLongerShows() {
        serve("""
                {"data":{%s,"repository":null},"errors":[{"type":"NOT_FOUND","path":["repository"],
                "message":"Could not resolve to a Repository with the name 'outside/repo'."}]}
                """.formatted(RATE_LIMIT));

        CollaboratorListing listing = collaborators().listCollaborators(workspaceId, repositoryId, repositoryNativeId);

        assertThat(listing.outcome()).isEqualTo(CollaboratorListing.Outcome.REPOSITORY_MISSING);
        String former = storedReader("former-" + repositoryId);
        assertThat(collaborators().storeCollaborators(repositoryId, listing)).isZero();
        assertThat(storedLogins()).containsExactly(former);
        assertThat(readersListed()).isFalse();
    }

    private String collaboratorsPage(long repositoryDatabaseId, String pageFields, String edges) {
        return collaboratorsPage(repositoryDatabaseId, "PRIVATE", pageFields, edges);
    }

    private String collaboratorsPage(long repositoryDatabaseId, String visibility, String pageFields, String edges) {
        return """
                {"data":{%s,"repository":{"databaseId":%d,"visibility":"%s","collaborators":{%s,"edges":[%s]}}}}
                """.formatted(RATE_LIMIT, repositoryDatabaseId, visibility, pageFields, edges);
    }

    /** GitHub user ids are GraphQL {@code Int}s, so the fixtures stay in that range. */
    private long readerId(int reader) {
        return 9_000_000L + gitHubId * 10 + reader;
    }

    private String collaborator(String login, int reader) {
        return """
                {"permission":"WRITE","node":{"id":"U_%d","databaseId":%d,"login":"%s",
                "avatarUrl":"https://avatars.example.com/u","name":"A Collaborator","email":null,
                "createdAt":"2025-01-01T00:00:00Z","updatedAt":"2025-01-02T00:00:00Z"}}
                """.formatted(readerId(reader), readerId(reader), login);
    }

    /**
     * A listing replaces the stored collaborators and proves who may read the repository only when it completes: on a
     * page that says it is the last, without field errors, for the repository stored under this id. Anything less
     * stores nothing and clears the proof that an earlier listing left, so its grants prove nothing.
     */
    @ParameterizedTest(name = "{index}: {0}")
    @ValueSource(
            strings = {"lastPage", "withoutPageInfo", "withFieldErrors", "anotherRepository", "withoutRepositoryId"})
    void shouldStoreTheCollaboratorsAndTheirProofOnlyWhenTheListingCompletes(String shape) {
        String former = storedReader("former-" + repositoryId);
        String edge = """
                {"permission":"READ","node":{"id":"U_%d","databaseId":%d,"login":"reader-%d",
                "avatarUrl":"https://avatars.example.com/u","name":"A Reader","email":null,
                "createdAt":"2025-01-01T00:00:00Z","updatedAt":"2025-01-02T00:00:00Z"}}
                """.formatted(repositoryId, 9_100_000L + gitHubId, repositoryId);
        String pageInfo =
                shape.equals("withoutPageInfo") ? "" : "\"pageInfo\":{\"hasNextPage\":false,\"endCursor\":null},";
        String errors = shape.equals("withFieldErrors")
                ? ",\"errors\":[{\"message\":\"Something went wrong\",\"path\":[\"repository\",\"collaborators\"]}]"
                : "";
        String databaseId = switch (shape) {
            case "anotherRepository" -> "\"databaseId\":" + (repositoryNativeId + 1) + ",";
            case "withoutRepositoryId" -> "";
            default -> "\"databaseId\":" + repositoryNativeId + ",";
        };
        serve("""
                {"data":{%s,"repository":{%s"visibility":"PRIVATE","collaborators":{%s"totalCount":1,"edges":[%s]}}}%s}
                """.formatted(RATE_LIMIT, databaseId, pageInfo, edge, errors));

        var sync = collaborators();
        sync.storeCollaborators(repositoryId, sync.listCollaborators(workspaceId, repositoryId, repositoryNativeId));

        boolean completes = shape.equals("lastPage");
        assertThat(storedLogins()).as(shape).containsExactly(completes ? "reader-" + repositoryId : former);
        assertThat(readersListed()).as(shape).isEqualTo(completes);
    }

    /**
     * The collaborators of a first page stay unstored when the second page fails. Collaborator rows and their proof
     * belong to the repository, so the proof is gone for every workspace that monitors it.
     */
    @Test
    void shouldStoreNoCollaboratorOfAListingThatFailsOnItsSecondPage() {
        String former = storedReader("former-" + repositoryId);
        serve("""
                {"data":{%s,"repository":{"databaseId":%d,"visibility":"PRIVATE","collaborators":{
                "pageInfo":{"hasNextPage":true,"endCursor":"Y3Vyc29yOjE="},"totalCount":2,
                "edges":[{"permission":"READ","node":{"id":"U_%d","databaseId":%d,"login":"first-page-%d",
                "avatarUrl":"https://avatars.example.com/u","name":"A Reader","email":null,
                "createdAt":"2025-01-01T00:00:00Z","updatedAt":"2025-01-02T00:00:00Z"}}]}}}}
                """.formatted(RATE_LIMIT, repositoryNativeId, repositoryId, 9_200_000L + gitHubId, repositoryId));
        serve("""
                {"data":{%s,"repository":{"databaseId":%d,"visibility":"PRIVATE","collaborators":{
                "pageInfo":{"hasNextPage":false,"endCursor":null},"totalCount":2,"edges":[]}}},
                "errors":[{"message":"Something went wrong","path":["repository","collaborators"]}]}
                """.formatted(RATE_LIMIT, repositoryNativeId));

        var sync = collaborators();
        sync.storeCollaborators(repositoryId, sync.listCollaborators(workspaceId, repositoryId, repositoryNativeId));

        assertThat(storedLogins()).containsExactly(former);
        assertThat(readersListed()).isFalse();
    }

    @Test
    void shouldStopCountingTheSharedListingWhenATeamLosesAccess() {
        storedReader("former-" + repositoryId);
        assertThat(readersListed()).isTrue();

        context.getBean(GitHubReaderRemovals.class).teamAccessRemoved(repositoryNativeId);

        assertThat(readersListed()).isFalse();
    }

    @Test
    void shouldStopCountingTeamReadersBeforeTheOrganizationIsLinked() {
        long serverId = Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId());
        String owner = "group-" + gitHubId;
        jdbc.update("UPDATE github.repository SET name_with_owner = ? WHERE id = ?", owner + "/repo", repositoryId);
        storedReader("former-" + repositoryId);
        var removals = context.getBean(GitHubReaderRemovals.class);

        removals.removedFromOrganization(serverId, readerId(1), owner + "-other");
        assertThat(readersListed()).isTrue();
        removals.removedFromOrganization(serverId, readerId(1), owner);
        assertThat(readersListed()).isFalse();
    }

    @Test
    void shouldDiscardAListingWhenAccessEndsBetweenPages() {
        var removals = context.getBean(GitHubReaderRemovals.class);
        long serverId = Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId());
        var sync = collaborators();
        serve(collaboratorsPage(
                repositoryNativeId,
                "\"pageInfo\":{\"hasNextPage\":true,\"endCursor\":\"next\"},\"totalCount\":2",
                collaborator("removed-" + repositoryId, 1)));
        serve(collaboratorsPage(
                repositoryNativeId,
                "\"pageInfo\":{\"hasNextPage\":false,\"endCursor\":null},\"totalCount\":2",
                collaborator("remaining-" + repositoryId, 2)));
        // A removal can arrive before the first listing has stored any collaborator row.
        beforeSecondAnswer = () -> removals.removedFromRepository(serverId, readerId(1), repositoryNativeId);

        var listing = sync.listCollaborators(workspaceId, repositoryId, repositoryNativeId);
        assertThat(requests).hasSize(2);
        assertThat(listing.outcome()).isEqualTo(CollaboratorListing.Outcome.COMPLETE);
        sync.storeCollaborators(repositoryId, listing);

        assertThat(storedLogins()).isEmpty();
        assertThat(readersListed()).isFalse();

        serve(collaboratorsPage(
                repositoryNativeId,
                "\"pageInfo\":{\"hasNextPage\":false,\"endCursor\":null},\"totalCount\":1",
                collaborator("remaining-" + repositoryId, 2)));
        sync.storeCollaborators(repositoryId, sync.listCollaborators(workspaceId, repositoryId, repositoryNativeId));
        assertThat(storedLogins()).containsExactly("remaining-" + repositoryId);
        assertThat(readersListed()).isTrue();
    }

    /** A collaborator that an earlier complete listing stored, with that listing's proof. */
    private String storedReader(String login) {
        jdbc.update(
                "INSERT INTO provider_user(provider_user_key,server_id,login,type) SELECT ?,server_id,?,'USER' FROM github.repository"
                        + " WHERE id = ?",
                9_300_000L + gitHubId,
                login,
                repositoryId);
        jdbc.update(
                "INSERT INTO github.repository_collaborator(repository_id,user_id,permission) SELECT ?,u.id,'READ' FROM"
                        + " provider_user u JOIN github.repository r ON r.server_id = u.server_id WHERE r.id = ? AND u.login = ?",
                repositoryId,
                repositoryId,
                login);
        jdbc.update(
                "UPDATE github.repository SET readers_listed_at = statement_timestamp() WHERE id = ?", repositoryId);
        return login;
    }

    private List<@Nullable String> storedLogins() {
        return jdbc.queryForList(
                "SELECT u.login FROM github.repository_collaborator rc JOIN provider_user u ON u.id = rc.user_id"
                        + " WHERE rc.repository_id = ? ORDER BY u.login",
                String.class,
                repositoryId);
    }

    private boolean readersListed() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT readers_listed_at IS NOT NULL FROM github.repository WHERE id = ?",
                Boolean.class,
                repositoryId));
    }

    @Test
    void shouldLeaveAnErasedCollaboratorsRowUnchangedAndStoreNoRelationWhenGitHubListsThem() {
        long serverId = Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseThrow()
                .getId());
        long erasedNativeId = readerId(2);
        long erasedUserId = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO provider_user(provider_user_key,server_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                Long.class,
                erasedNativeId,
                serverId,
                "late-edge-" + repositoryId));
        // A relation that a sync racing the erasure stored: the erasure's frozen selection did not hold it.
        jdbc.update(
                "INSERT INTO github.repository_collaborator(repository_id,user_id,permission) VALUES (?,?,'WRITE')",
                repositoryId,
                erasedUserId);
        jdbc.update(
                "UPDATE provider_user SET login='erased:'||id, name=NULL, email=NULL, avatar_url='', html_url='' WHERE id=?",
                erasedUserId);
        jdbc.update(
                "INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES (?,?,?,'','ERASED')",
                UUID.randomUUID(),
                serverId,
                Long.toString(erasedNativeId));
        String login = "collaborator-" + repositoryId;
        String erased = """
                {"permission":"ADMIN","node":{"id":"U_e%d","databaseId":%d,"login":"back-%d",
                "avatarUrl":"https://avatars.example.com/e","name":"Erased Person","email":"erased@example.com",
                "createdAt":"2025-01-01T00:00:00Z","updatedAt":"2025-01-02T00:00:00Z"}}
                """.formatted(repositoryId, erasedNativeId, repositoryId);
        serve(collaboratorsPage(
                repositoryNativeId,
                "\"pageInfo\":{\"hasNextPage\":false,\"endCursor\":null},\"totalCount\":2",
                erased + "," + collaborator(login, 1)));

        var sync = collaborators();
        var listing = sync.listCollaborators(workspaceId, repositoryId, repositoryNativeId);
        assertThat(listing.outcome()).isEqualTo(CollaboratorListing.Outcome.COMPLETE);
        assertThat(listing.collaborators())
                .extracting(collaborator -> collaborator.user().databaseId())
                .containsExactlyInAnyOrder(erasedNativeId, readerId(1));
        int synced = sync.storeCollaborators(repositoryId, listing);

        assertThat(synced).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                        SELECT login='erased:'||id::text AND name IS NULL AND email IS NULL AND avatar_url='' AND html_url=''
                        FROM provider_user WHERE id=?
                        """, Boolean.class, erasedUserId)).isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM github.repository_collaborator WHERE repository_id=? AND user_id=?",
                        Long.class,
                        repositoryId,
                        erasedUserId))
                .isZero();
        assertThat(jdbc.queryForObject("""
                        SELECT rc.permission FROM github.repository_collaborator rc JOIN provider_user u ON u.id = rc.user_id
                        WHERE rc.repository_id = ? AND u.login = ?
                        """, String.class, repositoryId, login)).isEqualTo("WRITE");
    }

    /**
     * A stale collaborator that another transaction deletes first, as the erasure sweep can, does not roll back the
     * collaborator sync: the sync still stores the collaborators that GitHub lists.
     */
    @Test
    void shouldStoreTheListedCollaboratorsWhenAnotherTransactionDeletesAStaleOneFirst() throws Exception {
        long serverId = Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseThrow()
                .getId());
        // Both stale users' GitHub ids lie above readerId's range, so neither is ever the listed collaborator.
        long staleUserId = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO provider_user(provider_user_key,server_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                Long.class,
                30_000_000L + gitHubId,
                serverId,
                "stale-collaborator-" + repositoryId));
        // A second stale collaborator that nothing else deletes: the sync's own delete removes it.
        long goneUserId = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO provider_user(provider_user_key,server_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                Long.class,
                32_000_000L + gitHubId,
                serverId,
                "gone-collaborator-" + repositoryId));
        for (long userId : List.of(staleUserId, goneUserId)) {
            jdbc.update(
                    "INSERT INTO github.repository_collaborator(repository_id,user_id,permission) VALUES (?,?,'READ')",
                    repositoryId,
                    userId);
        }
        String login = "collaborator-" + repositoryId;
        serve(collaboratorsPage(
                repositoryNativeId,
                "\"pageInfo\":{\"hasNextPage\":false,\"endCursor\":null},\"totalCount\":1",
                collaborator(login, 1)));
        CollaboratorListing listing = collaborators().listCollaborators(workspaceId, repositoryId, repositoryNativeId);

        var deletion = HeldTransaction.holdIn(
                new TransactionTemplate(transactionManager),
                jdbc,
                () -> jdbc.update(
                        "DELETE FROM github.repository_collaborator WHERE repository_id = ? AND user_id = ?",
                        repositoryId,
                        staleUserId));
        var sync = CompletableFuture.supplyAsync(
                OrganizationJobs.captureSupplier(() -> collaborators().storeCollaborators(repositoryId, listing)));
        deletion.commitAfter(
                sync,
                () -> assertThat(sync).as("the sync waits for the deleted row").isNotDone());

        assertThat(sync.get(30, TimeUnit.SECONDS)).isEqualTo(1);
        assertThat(jdbc.queryForList("""
                        SELECT u.login || ':' || rc.permission FROM github.repository_collaborator rc
                        JOIN provider_user u ON u.id = rc.user_id WHERE rc.repository_id = ?
                        """, String.class, repositoryId)).containsExactly(login + ":WRITE");
    }

    @Test
    void shouldNeitherCountNorKeepAnOrganizationMembershipTheDatabaseRefusedForAnErasure() {
        long serverId = Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseThrow()
                .getId());
        String organizationLogin = "erased-org-" + repositoryId;
        long erasedNativeId = 9_600_000L + repositoryId;
        long memberNativeId = 9_700_000L + repositoryId;
        // A sync whose erasure check ran before the erasure committed reaches the database's refusal.
        var organizations = organizationSync(mock(ErasedScmPeople.class));
        serve(organizationListing(organizationLogin, erasedNativeId, memberNativeId));
        Organization organization = Objects.requireNonNull(
                        organizations.syncOrganization(workspaceId, organizationLogin))
                .organization();
        long organizationId = Objects.requireNonNull(organization.getId());
        long erasedUserId = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM provider_user WHERE native_number=? AND server_id=?",
                Long.class,
                erasedNativeId,
                serverId));
        assertThat(memberships(organizationId)).contains(erasedUserId);
        jdbc.update(
                "INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES (?,?,?,'','ERASED')",
                UUID.randomUUID(),
                serverId,
                Long.toString(erasedNativeId));
        assertThat(jdbc.update(
                        "INSERT INTO github.organization_member(organization_id,user_id,role) VALUES (?,?,'ADMIN')"
                                + " ON CONFLICT (organization_id,user_id) DO UPDATE SET role=EXCLUDED.role",
                        organizationId,
                        erasedUserId))
                .as("the trigger skips the row")
                .isZero();

        serve(organizationListing(organizationLogin, erasedNativeId, memberNativeId));
        organizations.syncOrganization(workspaceId, organizationLogin);

        long memberUserId = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM provider_user WHERE native_number=? AND server_id=?",
                Long.class,
                memberNativeId,
                serverId));
        assertThat(memberships(organizationId))
                .as("the refused row is not kept, so stale removal deletes the stored one")
                .containsExactly(memberUserId);
    }

    private static String organizationListing(String login, long... memberNativeIds) {
        return organizationListing(login, false, memberNativeIds);
    }

    private static String organizationListing(String login, boolean more, long... memberNativeIds) {
        StringBuilder edges = new StringBuilder();
        for (long nativeId : memberNativeIds) {
            if (!edges.isEmpty()) edges.append(',');
            edges.append("""
                    {"role":"MEMBER","node":{"id":"U_%d","databaseId":%d,"login":"member-%d",
                    "avatarUrl":"https://avatars.example.com/m","name":"A Member","email":null,
                    "createdAt":"2025-01-01T00:00:00Z","updatedAt":"2025-01-02T00:00:00Z"}}
                    """.formatted(nativeId, nativeId, nativeId));
        }
        long organizationNativeId = (login.hashCode() & 0x7fffffffL) + 1L;
        return """
                {"data":{%s,"organization":{"__typename":"Organization","id":"O_%d","databaseId":%d,"login":"%s",
                "name":"Erased Org","description":null,"avatarUrl":"https://avatars.example.com/o",
                "url":"https://github.com/%s","email":null,"websiteUrl":null,
                "createdAt":"2025-01-01T00:00:00Z","updatedAt":"2025-01-02T00:00:00Z",
                "membersWithRole":{"totalCount":%d,"pageInfo":{"hasNextPage":%s,"endCursor":"o1"},"edges":[%s]}}}}
                """.formatted(
                        RATE_LIMIT,
                        organizationNativeId,
                        organizationNativeId,
                        login,
                        login,
                        memberNativeIds.length,
                        more,
                        edges);
    }

    private List<Long> memberships(long organizationId) {
        return jdbc.query(
                "SELECT user_id FROM github.organization_member WHERE organization_id=?",
                (rs, row) -> rs.getLong(1),
                organizationId);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldAskGitHubOnceWithNoTransactionOpenAndStoreTheIssueTypes(boolean anotherTransactionWinsFirst) {
        if (anotherTransactionWinsFirst) loseTheFirstAttemptOfEachWrite();
        Organization organization = organization();
        serve(issueTypePage(organization, false, "IT_bug-" + organization.getId(), "Bug"));

        int synced = issueTypes(organization).syncIssueTypesForScope(workspaceId);
        verify(issueTypeScopes)
                .updateScopeSyncTimestamp(
                        eq(workspaceId), eq(grant.connection()), eq(WorkspaceSyncStates.Part.ISSUE_TYPES), any());

        assertThat(synced).isEqualTo(1);
        assertThat(requests).containsExactly(new Request(Thread.currentThread().getName(), false));
        assertThat(jdbc.queryForObject(
                        "SELECT name FROM github.issue_type WHERE native_id = ?",
                        String.class,
                        "IT_bug-" + organization.getId()))
                .isEqualTo("Bug");
    }

    @ParameterizedTest
    @ValueSource(strings = {"failedNextPage", "noPageInfo", "noNextPageFlag"})
    void shouldKeepTheIssueTypesThatAnIncompleteListingDidNotReach(String cut) {
        Organization organization = organization();
        String unreached = "IT_task-" + organization.getId();
        jdbc.update(
                "INSERT INTO github.issue_type(native_id,name,color,is_enabled,organization_id,last_sync_at) VALUES"
                        + " (?,?,?,true,?,now())",
                unreached,
                "Task",
                "BLUE",
                organization.getId());
        String page =
                issueTypePage(organization, "failedNextPage".equals(cut), "IT_bug-" + organization.getId(), "Bug");
        switch (cut) {
            case "noPageInfo" -> serve(page.replace("\"pageInfo\":{\"hasNextPage\":false,\"endCursor\":\"c1\"},", ""));
            case "noNextPageFlag" -> serve(page.replace("\"hasNextPage\":false,", ""));
            default -> {
                serve(page);
                serve("{\"errors\":[{\"message\":\"Something went wrong\"}],\"data\":null}");
            }
        }

        issueTypes(organization).syncIssueTypesForScope(workspaceId);
        verify(issueTypeScopes, times(0)).updateScopeSyncTimestamp(any(), any(), any(), any());

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM github.issue_type WHERE native_id = ?", Integer.class, unreached))
                .isEqualTo(1);
    }

    private static String issueTypePage(Organization organization, boolean more, String id, String name) {
        return """
                {"data":{%s,"organization":{"databaseId":%d,"issueTypes":{"pageInfo":{"hasNextPage":%s,"endCursor":"c1"},"totalCount":%d,
                "nodes":[{"id":"%s","name":"%s","description":null,"color":"RED","isEnabled":true}]}}}}
                """.formatted(RATE_LIMIT, organization.getNativeId(), more, more ? 2 : 1, id, name);
    }

    /** Another owner of the name, or a page without an end, says nothing about what the stored repository still has. */
    @ParameterizedTest
    @ValueSource(strings = {"anotherOwner", "noOwner", "noPageInfo", "noNextPageFlag", "invalidItem"})
    void shouldKeepTheMilestonesOfARepositoryThatTheListingDoesNotSettle(String page) {
        serve(milestonePage());
        milestones().syncMilestonesForRepository(workspaceId, repositoryId);
        var empty = emptyPage(page, "repository", repositoryNativeId, "milestones");
        serve(
                page.equals("invalidItem")
                        ? empty.replace("\"totalCount\":0,\"nodes\":[]", "\"totalCount\":1,\"nodes\":[{\"number\":0}]")
                        : empty);

        milestones().syncMilestonesForRepository(workspaceId, repositoryId);

        assertThat(jdbc.queryForList(
                        "SELECT title FROM github.milestone WHERE repository_id = ?", String.class, repositoryId))
                .containsExactly("Release 1.0");
    }

    @ParameterizedTest
    @ValueSource(strings = {"anotherOwner", "noOwner", "noPageInfo", "noNextPageFlag", "invalidItem"})
    void shouldKeepTheLabelsOfARepositoryThatTheListingDoesNotSettle(String page) {
        serve(labelPage());
        labels().syncLabelsForRepository(workspaceId, repositoryId);
        var empty = emptyPage(page, "repository", repositoryNativeId, "labels");
        serve(
                page.equals("invalidItem")
                        ? empty.replace("\"totalCount\":0,\"nodes\":[]", "\"totalCount\":1,\"nodes\":[{}]")
                        : empty);

        labels().syncLabelsForRepository(workspaceId, repositoryId);

        assertThat(jdbc.queryForList(
                        "SELECT name FROM github.label WHERE repository_id = ?", String.class, repositoryId))
                .containsExactly("bug");
    }

    @ParameterizedTest
    @ValueSource(strings = {"anotherOwner", "noOwner", "noPageInfo", "noNextPageFlag", "missingTeam"})
    void shouldKeepTheTeamsOfAnOrganizationThatTheListingDoesNotSettle(String page) {
        Organization organization = organization();
        String slug = "kept-team-" + repositoryId;
        String member = "kept-member-" + repositoryId;
        serve(teamListing(
                organization, slug, Map.of(member, 8_100_000L + gitHubId), false, List.of(repositoryNativeId), false));
        teams().syncTeamsForOrganization(workspaceId, organization.getLogin());
        serve(emptyPage(page, "organization", organization.getNativeId(), "teams"));

        assertThat(teams().syncTeamsForOrganization(workspaceId, organization.getLogin()))
                .isEmpty();

        assertThat(jdbc.queryForList("""
                        SELECT u.login FROM github.team t JOIN github.team_member tm ON tm.team_id = t.id
                        JOIN provider_user u ON u.id = tm.user_id WHERE t.organization_id = ? AND t.slug = ?
                        """, String.class, organization.getId(), slug))
                .containsExactly(member);
    }

    /** The listing of issue types removes nothing when it is empty, so this page lists another organization's type. */
    @Test
    void shouldNeitherStoreNorRemoveIssueTypesWhenAnotherOrganizationAnswers() {
        Organization organization = organization();
        String kept = "IT_kept-" + organization.getId();
        serve(issueTypePage(organization, false, kept, "Kept"));
        issueTypes(organization).syncIssueTypesForScope(workspaceId);
        var other = new Organization();
        other.setNativeId(organization.getNativeId() + 1);
        serve(issueTypePage(other, false, "IT_other-" + organization.getId(), "Other"));

        issueTypes(organization).syncIssueTypesForScope(workspaceId);

        assertThat(jdbc.queryForList(
                        "SELECT native_id FROM github.issue_type WHERE organization_id = ?",
                        String.class,
                        organization.getId()))
                .containsExactly(kept);
    }

    @ParameterizedTest
    @ValueSource(strings = {"anotherOwner", "noOwner", "noPageInfo", "noNextPageFlag"})
    void shouldKeepTheMembersOfAnOrganizationThatTheListingDoesNotSettle(String page) {
        String login = "paged-org-" + repositoryId;
        long listed = 9_600_000L + gitHubId;
        long unreached = 9_700_000L + gitHubId;
        var organizations = organizationSync(context.getBean(ErasedScmPeople.class));
        serve(organizationListing(login, listed, unreached));
        Organization organization = Objects.requireNonNull(organizations.syncOrganization(workspaceId, login))
                .organization();
        long organizationId = Objects.requireNonNull(organization.getId());
        assertThat(memberships(organizationId)).hasSize(2);
        serve(organizationListing(login, true, listed));
        serve(emptyPage(page, "organization", organization.getNativeId(), "membersWithRole")
                .replace("\"nodes\"", "\"edges\""));

        organizations.syncOrganization(workspaceId, login);

        assertThat(memberships(organizationId)).hasSize(2);
    }

    @Test
    void shouldKeepTheMembersOfAnOrganizationWhenItsFirstPageComesWithAnErrorOnTheList() {
        String login = "error-org-" + repositoryId;
        long listed = 9_600_000L + gitHubId;
        var organizations = organizationSync(context.getBean(ErasedScmPeople.class));
        serve(organizationListing(login, listed, 9_700_000L + gitHubId));
        Organization organization = Objects.requireNonNull(organizations.syncOrganization(workspaceId, login))
                .organization();
        long organizationId = Objects.requireNonNull(organization.getId());
        String page = organizationListing(login, listed).strip();
        serve(
                page.substring(0, page.length() - 1)
                        + ",\"errors\":[{\"message\":\"Something went wrong\",\"path\":[\"organization\",\"membersWithRole\"]}]}");

        var synced = Objects.requireNonNull(organizations.syncOrganization(workspaceId, login));

        assertThat(synced.rosterComplete()).isFalse();
        assertThat(memberships(organizationId)).hasSize(2);
    }

    /** GitHub shows only the public members, with no role, to a token whose owner is not in the organization. */
    @Test
    void shouldKeepTheMembersOfAnOrganizationWhenGitHubShowsOnlyThePublicOnes() {
        String login = "public-org-" + repositoryId;
        long shown = 9_600_000L + gitHubId;
        var organizations = organizationSync(context.getBean(ErasedScmPeople.class));
        serve(organizationListing(login, shown, 9_700_000L + gitHubId));
        var complete = Objects.requireNonNull(organizations.syncOrganization(workspaceId, login));
        assertThat(complete.rosterComplete()).isTrue();
        long organizationId = Objects.requireNonNull(complete.organization().getId());
        jdbc.update("UPDATE github.organization_member SET role='ADMIN' WHERE organization_id=?", organizationId);
        long firstShown = 9_750_000L + gitHubId;
        serve(organizationListing(login, shown, firstShown).replace("\"role\":\"MEMBER\"", "\"role\":null"));

        var partial = Objects.requireNonNull(organizations.syncOrganization(workspaceId, login));

        assertThat(partial.rosterComplete()).isFalse();
        assertThat(jdbc.queryForList("SELECT native_number FROM provider_user WHERE id = ANY(?)", Long.class, (Object)
                        partial.listedUserIds().toArray(Long[]::new)))
                .as("the stored member whom GitHub omits is not among the listed ones")
                .containsExactlyInAnyOrder(shown, firstShown);
        assertThat(jdbc.queryForList(
                        "SELECT role FROM github.organization_member WHERE organization_id=?",
                        String.class,
                        organizationId))
                .as("the stored roles stay, and nobody says a role that GitHub did not name")
                .containsExactlyInAnyOrder("ADMIN", "ADMIN", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"pageInfo\":{\"hasNextPage\":false,\"endCursor\":\"o1\"},", "\"hasNextPage\":false,"})
    void shouldKeepTheMembersOfAnOrganizationWhenItsFirstPageDoesNotSayThatItIsTheLast(String missing) {
        String login = "endless-org-" + repositoryId;
        long listed = 9_800_000L + gitHubId;
        var organizations = organizationSync(context.getBean(ErasedScmPeople.class));
        serve(organizationListing(login, listed, 9_900_000L + gitHubId));
        Organization organization = Objects.requireNonNull(organizations.syncOrganization(workspaceId, login))
                .organization();
        long organizationId = Objects.requireNonNull(organization.getId());
        String page = organizationListing(login, listed);
        assertThat(page).contains(missing);
        serve(page.replace(missing, ""));

        organizations.syncOrganization(workspaceId, login);

        assertThat(memberships(organizationId)).hasSize(2);
    }

    @ParameterizedTest
    @CsvSource({
        "true,403",
        "true,503",
        "true,timeout",
        "true,graphql",
        "true,decode",
        "false,403",
        "false,503",
        "false,timeout",
        "false,graphql",
        "false,decode"
    })
    void shouldDiscardTheFirstPageOnAFailedSecondRequest(boolean label, String failure) {
        String first = label ? labelPage() : milestonePage();
        serve(first.replace("\"hasNextPage\":false,\"endCursor\":null", "\"hasNextPage\":true,\"endCursor\":\"next\""));
        serve(
                switch (failure) {
                    case "graphql" -> "{\"errors\":[{\"message\":\"denied\",\"type\":\"FORBIDDEN\"}],\"data\":null}";
                    case "decode" ->
                        emptyPage("complete", "repository", repositoryNativeId, label ? "labels" : "milestones")
                                .replace("\"nodes\":[]", "\"nodes\":[null]");
                    default -> failure;
                });
        SyncResult stored = label
                ? labels().syncLabelsForRepository(workspaceId, repositoryId)
                : milestones().syncMilestonesForRepository(workspaceId, repositoryId);
        assertThat(stored).isEqualTo(SyncResult.abortedError(0));
        assertThat(requests).hasSize(2);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM github.label WHERE repository_id = ?", Long.class, repositoryId))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM github.milestone WHERE repository_id = ?", Long.class, repositoryId))
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 3})
    void shouldRemoveTheMilestonesAndLabelsThatACompleteEmptyListOmits(int reported) {
        serve(milestonePage());
        milestones().syncMilestonesForRepository(workspaceId, repositoryId);
        serve(labelPage());
        labels().syncLabelsForRepository(workspaceId, repositoryId);
        serve(emptyPage("complete", "repository", repositoryNativeId, "milestones")
                .replace("\"totalCount\":0", "\"totalCount\":" + reported));
        serve(emptyPage("complete", "repository", repositoryNativeId, "labels")
                .replace("\"totalCount\":0", "\"totalCount\":" + reported));

        milestones().syncMilestonesForRepository(workspaceId, repositoryId);
        labels().syncLabelsForRepository(workspaceId, repositoryId);

        assertThat(requests).hasSize(4);
        assertThat(jdbc.queryForObject(
                        "SELECT (SELECT count(*) FROM github.milestone WHERE repository_id = ?)"
                                + " + (SELECT count(*) FROM github.label WHERE repository_id = ?)",
                        Long.class,
                        repositoryId,
                        repositoryId))
                .isZero();
    }

    private String milestonePage() {
        return """
                {"data":{%s,"repository":{"databaseId":%d,"milestones":{"pageInfo":{"hasNextPage":false,"endCursor":null},"totalCount":1,
                "nodes":[{"id":"MI_7","number":7,"title":"Release 1.0","description":null,"state":"OPEN","dueOn":null,
                "closedAt":null,"createdAt":"2025-01-01T00:00:00Z","updatedAt":"2025-01-02T00:00:00Z",
                "url":"https://github.com/outside/repo/milestone/7","progressPercentage":0,"openIssueCount":0,
                "closedIssueCount":0,"creator":null}]}}}}
                """.formatted(RATE_LIMIT, repositoryNativeId);
    }

    private String labelPage() {
        return """
                {"data":{%s,"repository":{"databaseId":%d,"labels":{"pageInfo":{"hasNextPage":false,"endCursor":null},"totalCount":1,
                "nodes":[{"id":"LA_1","name":"bug","description":"Something is wrong","color":"d73a4a",
                "createdAt":"2025-01-01T00:00:00Z","updatedAt":"2025-01-02T00:00:00Z"}]}}}}
                """.formatted(RATE_LIMIT, repositoryNativeId);
    }

    /** An empty page. It settles what its owner still has only as {@code complete}. */
    private static String emptyPage(String page, String owner, long nativeId, String connection) {
        String id = switch (page) {
            case "anotherOwner" -> "\"databaseId\":%d,".formatted(nativeId + 1);
            case "noOwner" -> "";
            default -> "\"databaseId\":%d,".formatted(nativeId);
        };
        String end = switch (page) {
            case "noPageInfo" -> "";
            case "noNextPageFlag" -> "\"pageInfo\":{\"endCursor\":null},";
            default -> "\"pageInfo\":{\"hasNextPage\":false,\"endCursor\":null},";
        };
        return """
                {"data":{%s,"%s":{%s"%s":{%s"totalCount":%d,"nodes":[]}}}}
                """.formatted(RATE_LIMIT, owner, id, connection, end, "missingTeam".equals(page) ? 1 : 0);
    }

    private long secondRepository(long nativeId) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO github.repository(native_id,server_id,name,name_with_owner,is_private,is_archived,is_disabled,html_url,visibility)
                SELECT ?,server_id,'repo2',name_with_owner || '-2',false,false,false,'https://example.com/repo2','PUBLIC'
                FROM github.repository WHERE id = ? RETURNING id
                """, Long.class, nativeId, repositoryId));
    }

    private Organization organization() {
        return fixtureSql.first().bind().call(() -> {
            Organization organization = new Organization();
            organization.setNativeId(3_000_000L + gitHubId);
            organization.setLogin("outside-org-" + repositoryId);
            organization.setHtmlUrl("https://github.com/outside-org-" + repositoryId);
            organization.setServerId(Objects.requireNonNull(
                    IdentityProviderFixtures.gitHub(providers).getId()));
            return context.getBean(OrganizationRepository.class).save(organization);
        });
    }

    private void serve(String body) {
        answers.add(body);
    }

    private GitHubRepositorySyncService repositories() {
        return transactional(
                GitHubRepositorySyncService.class,
                new GitHubRepositorySyncService(
                        clients,
                        context.getBean(RepositoryObservationStore.class),
                        context.getBean(OrganizationRepository.class),
                        context.getBean(GitHubSyncProperties.class),
                        context.getBean(GitHubExceptionClassifier.class),
                        context.getBean(GitHubGraphQlSyncCoordinator.class),
                        context.getBean(GitHubCalls.class),
                        SourceWritesFixture.over(transactions),
                        List.of(),
                        List.of(context.getBean(SyncTargetProvider.class))));
    }

    private GitHubTeamSyncService teams() {
        return transactional(
                GitHubTeamSyncService.class,
                new GitHubTeamSyncService(
                        context.getBean(TeamRepository.class),
                        context.getBean(TeamMembershipRepository.class),
                        context.getBean(RepositoryRepository.class),
                        context.getBean(OrganizationRepository.class),
                        context.getBean(GitHubTeamProcessor.class),
                        context.getBean(GitHubUserProcessor.class),
                        context.getBean(ErasedScmPeople.class),
                        SourceWritesFixture.over(transactions),
                        GitHubRepositoryPagesFixture.over(context, client)));
    }

    private GitHubMilestoneSyncService milestones() {
        return transactional(
                GitHubMilestoneSyncService.class,
                new GitHubMilestoneSyncService(
                        context.getBean(RepositoryRepository.class),
                        GitHubRepositoryPagesFixture.over(context, client),
                        context.getBean(GitHubMilestoneProcessor.class),
                        SourceWritesFixture.over(transactions),
                        context.getBean(MilestoneRepository.class)));
    }

    private GitHubLabelSyncService labels() {
        return transactional(
                GitHubLabelSyncService.class,
                new GitHubLabelSyncService(
                        context.getBean(RepositoryRepository.class),
                        GitHubRepositoryPagesFixture.over(context, client),
                        context.getBean(GitHubLabelProcessor.class),
                        SourceWritesFixture.over(transactions),
                        context.getBean(LabelRepository.class),
                        context.getBean(GitHubExceptionClassifier.class)));
    }

    private GitHubCollaboratorSyncService collaborators() {
        return transactional(
                GitHubCollaboratorSyncService.class,
                new GitHubCollaboratorSyncService(
                        context.getBean(RepositoryRepository.class),
                        context.getBean(RepositoryCollaboratorRepository.class),
                        context.getBean(RepositoryObservationStore.class),
                        context.getBean(GitHubUserProcessor.class),
                        context.getBean(ErasedScmPeople.class),
                        SourceWritesFixture.over(transactions),
                        GitHubRepositoryPagesFixture.over(context, client)));
    }

    private GitHubOrganizationSyncService organizationSync(ErasedScmPeople erasure) {
        return transactional(
                GitHubOrganizationSyncService.class,
                new GitHubOrganizationSyncService(
                        context.getBean(GitHubOrganizationProcessor.class),
                        context.getBean(GitHubUserProcessor.class),
                        erasure,
                        context.getBean(OrganizationMembershipRepository.class),
                        context.getBean(IdentityProviderLookup.class),
                        SourceWritesFixture.over(transactions),
                        GitHubRepositoryPagesFixture.over(context, client)));
    }

    private GitHubIssueTypeSyncService issueTypes(Organization organization) {
        when(issueTypeScopes.getSyncMetadata(eq(workspaceId), any()))
                .thenReturn(Optional.of(new SyncTargetProvider.SyncMetadata(
                        workspaceId, "outside", organization.getLogin(), null, null, null)));
        var links = mock(WorkspaceRoots.Organizations.class);
        when(links.organizationOf(eq(workspaceId), any()))
                .thenReturn(Optional.of(Objects.requireNonNull(organization.getId())));
        return transactional(
                GitHubIssueTypeSyncService.class,
                new GitHubIssueTypeSyncService(
                        context.getBean(IssueTypeRepository.class),
                        context.getBean(OrganizationRepository.class),
                        links,
                        issueTypeScopes,
                        context.getBean(SyncSchedulerProperties.class),
                        SourceWritesFixture.over(transactions),
                        GitHubRepositoryPagesFixture.over(context, client)));
    }

    /** Another transaction wins against the first attempt of each write, after the write has done its work. */
    private void loseTheFirstAttemptOfEachWrite() {
        var attempts = new AtomicInteger();
        transactions = new TransactionTemplate(transactionManager) {
            @Override
            public <T extends @Nullable Object> T execute(TransactionCallback<T> action) {
                boolean loses = attempts.getAndIncrement() % 2 == 0;
                return super.execute(status -> {
                    T written = action.doInTransaction(status);
                    if (loses) throw new CannotAcquireLockException("Concurrent write");
                    return written;
                });
            }
        };
    }

    /** The service as Spring proxies it, so its own transaction annotations apply. */
    private <T> T transactional(Class<T> type, T service) {
        TransactionManager manager = transactionManager;
        var factory = new ProxyFactory(service);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return type.cast(factory.getProxy());
    }
}
