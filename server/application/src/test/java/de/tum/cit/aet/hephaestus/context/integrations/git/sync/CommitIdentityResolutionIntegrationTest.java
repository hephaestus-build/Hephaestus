package de.tum.cit.aet.hephaestus.context.integrations.git.sync;

import static de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.DataSource.WEBHOOK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.context.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReplyTest;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReplyTest.ReplyCase;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryScopeProvider;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitDetails;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitErasure;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityChangeRetentionJob;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityProvider;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityProvider.Answer;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityProvider.Batch;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityProvider.Question;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityResolutionProperties;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityResolutionService;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityStop.CredentialLost;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityStop.Pause;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitObservation;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CredentialGeneration;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitAccountQuestionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActorAccountRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActors;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit.GitHubCommitActorReader;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit.GitHubCommitIdentityProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.commit.GitLabCommitIdentityProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.ExchangeFunctions;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.node.JsonNodeFactory;

class CommitIdentityResolutionIntegrationTest extends BaseIntegrationTest {

    private static final String EMAIL = "someone@example.com";

    /** The check of a new connection asks this server about the token. A reserved name reaches no real host. */
    private static final String GITLAB = "https://identity.gitlab.example.test";

    @Autowired
    private OrganizationJobs organizations;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private StoredWorkReader stored;

    @Autowired
    private CommitRepository commits;

    @Autowired
    private GitActors contributors;

    @Autowired
    private CommitDetailsPersister capture;

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private GitAccountQuestionRepository resolutions;

    @Autowired
    private ProviderCredentialPauseRepository pauses;

    @Autowired
    private GitActorAccountRepository changes;

    @Autowired
    private CommitIdentityResolutionService service;

    @Autowired
    private CommitErasure erasure;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private IdentityProviderLookup origins;

    private final Map<Long, RepositoryScopeProvider.Scope> connected = new HashMap<>();
    private final Map<Long, List<Long>> monitoredBy = new HashMap<>();
    private List<Long> monitoredByDefault = List.of();
    private final RepositoryScopeProvider scopes = (_, nativeIds) -> nativeIds.stream()
            .collect(Collectors.toMap(
                    Function.identity(),
                    id -> monitoredBy.getOrDefault(id, monitoredByDefault).stream()
                            .map(connected::get)
                            .map(Objects::requireNonNull)
                            .toList()));
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final List<ActiveConnection> askedConnections = new ArrayList<>();

    private IdentityProvider github;
    private Function<Question, @Nullable Answer> provider = question -> null;
    private @Nullable Instant batchDeadline;
    private Pause.Cause batchCause = Pause.Cause.THROTTLE;
    private boolean batchLostItsCredential;
    private boolean asksAboutEveryActor;
    private @Nullable CommitIdentityResolutionJob job;

    /** The workspace that monitors each repository unless a test names another. */
    private long scope;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private StoredCredentials sourceCredentials;

    @Autowired
    private ActiveConnections sourceConnections;

    @Autowired
    private ConnectionStatus connectionStatus;

    @Autowired
    private ConnectionService connections;

    @Autowired
    private ConnectionRepository connectionRows;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ReplaceToken tokenReplacement;

    @Autowired
    private GitHubCalls gitHub;

    @Autowired
    private WebClient.Builder applicationWebClients;

    /** The correction job binds the organization itself. These answer the test, which calls them without the job. */
    private GitAccountQuestionRepository callerResolutions;

    private ProviderCredentialPauseRepository callerPauses;
    private ActiveConnections callerConnections;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        callerResolutions = fixtureSql.asCaller(resolutions);
        callerPauses = fixtureSql.asWorkspaceCaller(fixtureSql.asCaller(pauses));
        callerConnections = fixtureSql.asWorkspaceCaller(fixtureSql.asCaller(sourceConnections));
        providers = fixtureSql.asCaller(providers);
        connections = fixtureSql.asCaller(connections);
        users = fixtureSql.asCaller(users);
        commits = fixtureSql.asCaller(commits);
        contributors = fixtureSql.asCaller(contributors);
        capture = fixtureSql.asCaller(capture);
        workspaces = fixtureSql.asCaller(workspaces);
        connectionRows = fixtureSql.asCaller(connectionRows);
        connectionLifecycle = fixtureSql.asCaller(connectionLifecycle);
        tokenReplacement = fixtureSql.asCaller(tokenReplacement);
        github = provider(IdentityProviderType.GITHUB, "https://github.com");
        scope = workspace();
        monitoredByDefault = List.of(scope);
    }

    private long workspace() {
        var workspace = new Workspace();
        workspace.setWorkspaceSlug("identity-" + UUID.randomUUID());
        workspace.setDisplayName("Commit identity test");
        workspace.setAccountLogin("identity");
        workspace.setAccountType(AccountType.ORG);
        Workspace saved = workspaces.saveAndFlush(workspace);
        provisionPat(saved, "test-token");
        return Objects.requireNonNull(saved.getId());
    }

    private void provisionPat(Workspace workspace, String token) {
        connect(workspace, IntegrationKind.GITHUB, new GitHubPatConfig("https://github.com"), token);
    }

    private void connect(Workspace workspace, IntegrationKind kind, ConnectionConfig config, String token) {
        OrganizationJobs.workspace(workspace.getId()).run(() -> {
            var connection = connectionRows.saveAndFlush(new Connection(workspace.getId(), kind, config));
            ConnectionFixtures.connect(connectionLifecycle, connection);
            ConnectionFixtures.storeToken(tokenReplacement, connectionRows, workspace.getId(), kind, token);
            connected.put(workspace.getId(), new RepositoryScopeProvider.Scope(workspace.getId(), connection.getId()));
        });
    }

    private void storeToken(long workspaceId, IntegrationKind kind, String token) {
        OrganizationJobs.workspace(workspaceId)
                .run(() -> ConnectionFixtures.storeToken(tokenReplacement, connectionRows, workspaceId, kind, token));
    }

    static Stream<Arguments> providerReplies() {
        Instant tableTime = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        return ProviderReplyTest.responsesAt(tableTime).map(reply -> Arguments.of(reply, tableTime));
    }

    @UnboundEntryPoint
    @ParameterizedTest(name = "{0}")
    @MethodSource("providerReplies")
    void shouldApplyProviderRepliesToTheQueue(ReplyCase reply, Instant tableTime) throws Exception {
        Place project;
        if (IntegrationKind.GITLAB.equals(reply.kind())) {
            connectGitLab();
            project = repository(provider(IdentityProviderType.GITLAB, GITLAB));
        } else {
            project = repository();
        }
        long commit = queueAtLastAttempt(project, EMAIL);
        if (reply.signal().errors().stream().anyMatch(ProviderReply.BodyError::underAlias)) {
            queueAtLastAttempt(project, "missing-alias@example.com");
        }

        try (var upstream = new MockWebServer()) {
            upstream.start();
            MockResponse response = wireResponse(reply);
            upstream.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    return response;
                }
            });
            var adapter = providerAt(reply.kind(), upstream.url("/graphql").toString());
            job = new CommitIdentityResolutionJob(
                    resolutions,
                    pauses,
                    service,
                    erasure,
                    origins,
                    new CommitIdentityResolutionProperties(true, 50),
                    List.of(adapter),
                    List.of(scopes),
                    sourceConnections,
                    connectionStatus,
                    stored,
                    organizations,
                    meters);
            Instant before = Instant.now();

            run(50);

            var row = fixtureRows.queryForMap(
                    "SELECT state, attempts, deferred_until FROM git.account_question WHERE commit_id = ?", commit);
            assertThat(upstream.getRequestCount()).isPositive();
            if (reply.expected() instanceof ProviderReply.Throttled throttled) {
                assertThat(row).containsEntry("state", "PENDING").containsEntry("attempts", 4);
                assertThat(row.get("deferred_until")).isInstanceOf(Timestamp.class);
                assertThat(upstream.getRequestCount()).isEqualTo(1);
                assertDeadline(
                        (Timestamp) Objects.requireNonNull(row.get("deferred_until")),
                        reply.signal(),
                        throttled.until(),
                        tableTime,
                        before);
            } else if (reply.signal().status() >= 500 || reply.signal().status() == 408) {
                // An outage or a timeout says nothing about the email, so it cannot use up the last attempt.
                assertThat(row).containsEntry("state", "PENDING").containsEntry("attempts", 4);
                assertThat(row.get("deferred_until")).isInstanceOf(Timestamp.class);
                assertDeadline(
                        (Timestamp) Objects.requireNonNull(row.get("deferred_until")),
                        reply.signal(),
                        tableTime.plus(ProviderReply.UNNAMED_WAIT),
                        tableTime,
                        before);
            } else if (reply.expected() instanceof ProviderReply.AuthLost) {
                // A refused credential says nothing about the email either. The next pass asks again, or a new one
                // does.
                assertThat(row)
                        .containsEntry("state", "PENDING")
                        .containsEntry("attempts", 4)
                        .containsEntry("deferred_until", null);
                assertThat(upstream.getRequestCount()).isEqualTo(1);
            } else {
                String state = reply.expected() instanceof ProviderReply.Ok ? "NO_ACCOUNT" : "UNANSWERED";
                assertThat(row)
                        .containsEntry("state", state)
                        .containsEntry("attempts", 5)
                        .containsEntry("deferred_until", null);
            }
        }
    }

    private long queueAtLastAttempt(Place project, String email) {
        long queued = commit(project, null, null, email);
        fixtureRows.update("""
                INSERT INTO git.account_question(repository_id, commit_id, actor_id, state, attempts)
                SELECT v.repository_id, v.commit_id, ca.actor_id, 'PENDING', v.attempts
                FROM (VALUES (?, ?, 4)) v(repository_id,commit_id,attempts)
                JOIN git.commit_actor ca ON ca.commit_id=v.commit_id AND ca.role='AUTHOR'
                """, project.id(), queued);
        return queued;
    }

    private static MockResponse wireResponse(ReplyCase reply) {
        var signal = reply.signal();
        var body = JsonNodeFactory.instance.objectNode();
        if (signal.status() / 100 == 2) {
            if (reply.expected() instanceof ProviderReply.Ok) {
                body.putObject("data")
                        .putObject("repository")
                        .putObject("commit0")
                        .putObject("author")
                        .put("email", EMAIL)
                        .putNull("user");
            } else {
                body.putNull("data");
            }
            if (!signal.errors().isEmpty()) {
                var errors = body.putArray("errors");
                for (var error : signal.errors()) {
                    var entry = errors.addObject().put("message", error.message());
                    if (error.type() != null) {
                        if (IntegrationKind.GITLAB.equals(reply.kind()))
                            entry.putObject("extensions").put("code", error.type());
                        else entry.put("type", error.type());
                    }
                    if (error.underAlias())
                        entry.putArray("path").add("repository").add("commit1");
                }
            }
        } else if (!signal.errors().isEmpty()) {
            body.put("message", signal.errors().getFirst().message());
        }
        var response = new MockResponse.Builder()
                .code(signal.status())
                .body(body.toString())
                .addHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
        signal.headers().forEach(response::addHeader);
        return response.build();
    }

    private CommitIdentityProvider providerAt(IntegrationKind kind, String endpoint) {
        var removals = mock(Removals.class);
        if (IntegrationKind.GITLAB.equals(kind)) {
            var socket = ExchangeFunctions.create(new ReactorClientHttpConnector());
            return gitLabIdentities(
                    request -> socket.exchange(ClientRequest.from(request)
                            .url(URI.create(endpoint))
                            .build()),
                    removals);
        }
        var clients = mock(GitHubGraphQlClientProvider.class);
        when(clients.forConnection(anyLong(), any(), any(), any()))
                .thenAnswer(call -> answeredAt(
                        endpoint,
                        // A limit that one case meets must not hold the next one.
                        GitHubCallsFixture.ofToken(gitHub, UUID.randomUUID().toString())
                                .graphQlAnswers(
                                        Duration.ofSeconds(30),
                                        call.<Consumer<ProviderReply.Exchange>>getArgument(3))));
        var users = mock(GitHubUserProcessor.class);
        return new GitHubCommitIdentityProvider(new GitHubCommitActorReader(clients), users, removals);
    }

    private GitLabCommitIdentityProvider gitLabIdentities(ExchangeFunction answers, Removals removals) {
        var gitlab = GitLabCallsFixture.over(
                sourceCredentials, () -> applicationWebClients.clone().exchangeFunction(answers));
        var properties = new GitLabSyncProperties(Duration.ofSeconds(10), Duration.ofSeconds(10), Duration.ZERO);
        return new GitLabCommitIdentityProvider(
                new GitLabGraphQlClientProvider(gitlab),
                properties,
                mock(GitLabUserService.class),
                removals,
                sourceConnections,
                connectionStatus,
                pauses);
    }

    private static HttpGraphQlClient answeredAt(String endpoint, HttpGraphQlClient client) {
        var socket = ExchangeFunctions.create(new ReactorClientHttpConnector(), ExchangeStrategies.withDefaults());
        return ScriptedGitHub.answering(
                client,
                request -> socket.exchange(
                        ClientRequest.from(request).url(URI.create(endpoint)).build()));
    }

    private static void assertDeadline(
            Timestamp stored, ProviderReply.Signal signal, Instant expected, Instant tableTime, Instant before) {
        Instant observed = stored.toInstant();
        Duration wait = Duration.between(tableTime, expected);
        Duration minimum = Duration.ofMinutes(5);
        Duration maximum = Duration.ofHours(24);
        if (wait.compareTo(minimum) < 0) wait = minimum;
        else if (wait.compareTo(maximum) > 0) wait = maximum;
        else if (signal.headers().containsValue(Long.toString(expected.getEpochSecond()))
                || signal.headers().getOrDefault("retry-after", "").contains("GMT")) {
            assertThat(observed).isEqualTo(expected);
            return;
        }
        assertThat(observed).isBetween(before.plus(wait), Instant.now().plus(wait));
    }

    @UnboundEntryPoint
    @Test
    void shouldOverwriteAWrongLinkOnEveryRowOfTheEmailAndRecordEachChange() throws Exception {
        ProviderUser wrong = user("wrong");
        ProviderUser right = user("right");
        Place repository = repository();
        long commit = commit(repository, wrong, wrong, EMAIL);
        long contributor = contributor(commit, wrong, EMAIL);
        seed();
        provider = question -> new Answer.Account(id(right), right.getNativeId());

        run(50);

        assertThat(authorOf(commit)).isEqualTo(right.getId());
        assertThat(committerOf(commit)).isEqualTo(right.getId());
        assertThat(contributorUser(contributor)).isEqualTo(right.getId());
        assertThat(states()).containsOnly("RESOLVED");
        assertThat(fixtureRows.queryForList("""
                        SELECT ca.role FROM git.commit_actor ca
                        JOIN git.actor_account old ON old.actor_id=ca.actor_id AND old.until IS NOT NULL
                        JOIN git.actor_account current_link ON current_link.actor_id=ca.actor_id AND current_link.until IS NULL
                        WHERE old.user_id = ? AND current_link.user_id = ?
                        """, String.class, wrong.getId(), right.getId()))
                .containsExactlyInAnyOrder("AUTHOR", "COMMITTER", "CO_AUTHOR");
    }

    @UnboundEntryPoint
    @Test
    void shouldLinkAnUnlinkedRowAndRecordNoChangeForARowThatIsAlreadyRight() throws Exception {
        ProviderUser right = user("right");
        Place repository = repository();
        long linked = commit(repository, right, null, EMAIL);
        long unlinked = commit(repository, null, null, EMAIL);
        seed();
        provider = question -> new Answer.Account(id(right), right.getNativeId());

        run(50);

        assertThat(authorOf(linked)).isEqualTo(right.getId());
        assertThat(authorOf(unlinked)).isEqualTo(right.getId());
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM git.actor_account WHERE until IS NOT NULL", Long.class))
                .isZero();
    }

    @UnboundEntryPoint
    @Test
    void shouldClearTheLinkWhenTheProviderSaysThatNoAccountOwnsTheEmail() throws Exception {
        ProviderUser wrong = user("wrong");
        long commit = commit(repository(), wrong, null, EMAIL);
        seed();
        provider = question -> new Answer.NoAccount();

        run(50);

        assertThat(authorOf(commit)).isNull();
        assertThat(states()).containsOnly("NO_ACCOUNT");
        assertThat(fixtureRows.queryForObject(
                        "SELECT l.user_id FROM git.actor_account l JOIN git.actor_account old ON old.actor_id=l.actor_id WHERE old.user_id=? AND old.until IS NOT NULL AND l.until IS NULL AND l.source='HOST'",
                        Long.class,
                        wrong.getId()))
                .isNull();
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepTheProviderAccountWhenCaptureHasADifferentStoredEmailMatch() throws Exception {
        ProviderUser correct = user("correct");
        ProviderUser stored = user("stored");
        Place repository = repository();
        long commitId = commit(repository, null, null, EMAIL);
        long contributorId = contributor(commitId, null, EMAIL);
        seed();
        provider = question -> new Answer.Account(id(correct), correct.getNativeId());
        run(50);
        String sha = commits.findById(commitId).orElseThrow().getSha();
        var now = Instant.now();
        var details = new CommitDetails(
                sha,
                "Captured",
                null,
                "Author",
                EMAIL,
                now,
                "Committer",
                EMAIL,
                now,
                0,
                0,
                0,
                List.of(),
                List.of(),
                "Captured");
        var origin = new CommitDetailsPersister.Origin(
                1L,
                WEBHOOK,
                IdentityProviderType.GITHUB,
                email -> stored.getId(),
                (commit, captured, author, committer) ->
                        contributors.upsertContributor(commit.getId(), author, "CO_AUTHOR", "A", EMAIL, 1),
                null);

        assertThat(capture.persist(
                        details,
                        new RepositoryRef(repository.id(), repository.path(), "main"),
                        origin,
                        EventSteps.untracked()))
                .isEqualTo(CommitDetailsPersister.Outcome.CAPTURED);

        assertThat(authorOf(commitId)).isEqualTo(correct.getId());
        assertThat(committerOf(commitId)).isEqualTo(correct.getId());
        assertThat(contributorUser(contributorId)).isEqualTo(correct.getId());
        assertThat(fixtureRows.queryForObject("SELECT message FROM git.commit WHERE id = ?", String.class, commitId))
                .isEqualTo("Captured");
    }

    @Test
    void shouldReplaceAStoredEmailLinkWhenTheProviderNamesAnotherAccount() {
        ProviderUser stored = user("stored");
        ProviderUser correct = user("correct");
        Place repository = repository();
        long commit = commit(repository, stored, stored, EMAIL);
        String sha = commits.findById(commit).orElseThrow().getSha();
        var now = Instant.now();

        commits.upsertCommit(
                new CommitObservation(
                        repository.id(),
                        sha,
                        "Provider update",
                        null,
                        now,
                        now,
                        new CommitObservation.Actor(correct.getId(), EMAIL),
                        new CommitObservation.Actor(correct.getId(), EMAIL)),
                null,
                null,
                null,
                now,
                false,
                false);

        assertThat(authorOf(commit)).isEqualTo(correct.getId());
        assertThat(committerOf(commit)).isEqualTo(correct.getId());
    }

    @UnboundEntryPoint
    @Test
    void shouldChangeOnlyTheRowsOfTheAnsweredEmail() throws Exception {
        ProviderUser wrong = user("wrong");
        ProviderUser right = user("right");
        Place repository = repository();
        long asked = commit(repository, wrong, wrong, EMAIL);
        long other = commit(repository, wrong, wrong, "other@example.com");
        long otherContributor = contributor(asked, wrong, "other@example.com");
        seed();
        provider =
                question -> question.email().equals(EMAIL) ? new Answer.Account(id(right), right.getNativeId()) : null;

        run(50);

        assertThat(authorOf(asked)).isEqualTo(right.getId());
        assertThat(authorOf(other)).isEqualTo(wrong.getId());
        assertThat(committerOf(other)).isEqualTo(wrong.getId());
        assertThat(contributorUser(otherContributor)).isEqualTo(wrong.getId());
    }

    @UnboundEntryPoint
    @Test
    void shouldChangeNoOtherRepository() throws Exception {
        ProviderUser wrong = user("wrong");
        ProviderUser right = user("right");
        Place asked = repository();
        Place other = repository();
        long commit = commit(asked, wrong, null, EMAIL);
        long untouched = commit(other, wrong, null, EMAIL);
        seed();
        fixtureRows.update("DELETE FROM git.account_question WHERE repository_id = ?", other.id());
        provider = question -> new Answer.Account(id(right), right.getNativeId());

        run(50);

        assertThat(authorOf(commit)).isEqualTo(right.getId());
        assertThat(authorOf(untouched)).isEqualTo(wrong.getId());
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldClearAContradictedLinkWhenTheProviderNamesAnErasedAccount(boolean providerKnows) throws Exception {
        ProviderUser wrong = user("wrong");
        ProviderUser erased = user("erased");
        long commit = commit(repository(), wrong, null, EMAIL);
        long elsewhere = commit(repository(), null, null, EMAIL);
        fixtureRows.update(
                "INSERT INTO identity_restriction (id, server_id, provider_user_key, provider_team_id, kind)"
                        + " VALUES (?, ?, ?, '', 'ERASED')",
                UUID.randomUUID(),
                github.getId(),
                Long.toString(erased.getNativeId()));
        seed();
        provider =
                question -> providerKnows ? new Answer.Erased() : new Answer.Account(id(erased), erased.getNativeId());

        run(50);
        run(50);

        assertThat(authorOf(commit)).isNull();
        assertThat(fixtureRows.queryForList(
                        "SELECT c.id FROM git.commit c JOIN git.commit_actor ca ON ca.commit_id=c.id AND ca.role='AUTHOR' JOIN git.actor a ON a.id=ca.actor_id WHERE a.erased AND a.email IS NULL AND c.message = ''",
                        Long.class))
                .as("the commit of the question and the one in another repository")
                .containsExactlyInAnyOrder(commit, elsewhere);
        assertThat(states())
                .as("both actors lost their addresses and their questions")
                .isEmpty();
        assertThat(accountLinks()).isZero();
        assertThat(meters.counter("commit.identity.resolutions", "outcome", "erased")
                        .count())
                .as("the one answer also erased the question of the other repository")
                .isEqualTo(1);
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(ints = {3, 36})
    void shouldChangeNothingAndSpendNoAttemptOfTheLastWhenTheRateLimitStopsTheRun(int hours) throws Exception {
        ProviderUser wrong = user("wrong");
        long commit = commit(repository(), wrong, null, EMAIL);
        seed();
        // The email has one attempt left: a throttle must not take it.
        fixtureRows.update(
                "UPDATE git.account_question SET attempts = ?", CommitIdentityResolutionJob.MAX_ATTEMPTS - 1);
        Instant reset = Instant.now().plus(Duration.ofHours(hours)).truncatedTo(ChronoUnit.SECONDS);
        List<String> asked = new ArrayList<>();
        provider = question -> {
            asked.add(question.email());
            return throttle(reset);
        };

        Instant earliestCap = Instant.now().truncatedTo(ChronoUnit.SECONDS).plus(Duration.ofHours(24));
        run(50);
        // Another server, which never saw the throttle, reads the deadline from the row.
        job = null;
        run(50);

        assertThat(authorOf(commit)).isEqualTo(wrong.getId());
        assertThat(states()).containsOnly("PENDING");
        assertThat(attempts()).containsOnly(CommitIdentityResolutionJob.MAX_ATTEMPTS - 1);
        assertThat(asked)
                .as("no server asks again before the provider's deadline")
                .containsExactly(EMAIL);
        assertThat(fixtureRows.queryForList("SELECT deferred_until FROM git.account_question", Timestamp.class))
                .singleElement()
                .satisfies(until -> {
                    Instant actual = until.toInstant();
                    if (hours == 3) assertThat(actual).isEqualTo(reset);
                    else assertThat(actual).isBetween(earliestCap, Instant.now().plus(Duration.ofHours(24)));
                    var credential = callerConnections.findForRequests(scope).orElseThrow();
                    assertThat(callerPauses.pausedUntil(
                                    scope,
                                    credential.connectionId(),
                                    credential.fencingToken().credentialGeneration()))
                            .contains(actual);
                });
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldResumeDeferredWorkWithANewCredentialInTheSameWorkspace(boolean replaceToken) throws Exception {
        ProviderUser right = user("right");
        long waiting = commit(repository(), null, null, EMAIL);
        seed();
        var old = callerConnections.findForRequests(scope).orElseThrow();
        Instant reset = Instant.now().plus(Duration.ofMinutes(40)).truncatedTo(ChronoUnit.SECONDS);
        provider = question -> throttle(reset);
        run(50);
        assertThat(attempts()).containsExactly(0);
        assertThat(callerPauses.pausedUntil(
                        scope, old.connectionId(), old.fencingToken().credentialGeneration()))
                .contains(reset);

        OrganizationJobs.workspace(scope).run(() -> {
            if (replaceToken) {
                storeToken(scope, IntegrationKind.GITHUB, "new-test-token");
            } else {
                var previous =
                        connections.findActive(scope, IntegrationKind.GITHUB).orElseThrow();
                ConnectionFixtures.end(connectionLifecycle, previous);
                var ended = connectionRows.findById(previous.getId()).orElseThrow();
                ConnectionFixtures.connect(connectionLifecycle, ended);
                storeToken(scope, IntegrationKind.GITHUB, "new-test-token");
            }
        });
        var replacement = callerConnections.findForRequests(scope).orElseThrow();
        assertThat(replacement).isNotEqualTo(old);
        provider = question -> new Answer.Account(id(right), right.getNativeId());

        job = null;
        run(50);

        assertThat(authorOf(waiting)).isEqualTo(right.getId());
        assertThat(askedConnections).containsExactly(old, replacement);
        assertThat(attempts()).containsExactly(1);
        assertThat(callerPauses.pausedUntil(
                        scope, old.connectionId(), old.fencingToken().credentialGeneration()))
                .contains(reset);
        assertThat(callerPauses.pausedUntil(
                        scope,
                        replacement.connectionId(),
                        replacement.fencingToken().credentialGeneration()))
                .isEmpty();
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void shouldKeepTheLastAttemptAvailableWhenGitLabRotatesATokenMidBatch(int rotateOnRequest) throws Exception {
        connectGitLab();
        var repository = repository(provider(IdentityProviderType.GITLAB, GITLAB));
        long first = commit(repository, null, null, "first@example.com");
        long second = commit(repository, null, null, EMAIL);
        fixtureRows.update("""
                INSERT INTO git.account_question(repository_id, commit_id, actor_id, state, attempts)
                SELECT v.repository_id, v.commit_id, ca.actor_id, 'PENDING', v.attempts
                FROM (VALUES (?, ?, 0), (?, ?, 4)) v(repository_id,commit_id,attempts)
                JOIN git.commit_actor ca ON ca.commit_id=v.commit_id AND ca.role='AUTHOR'
                """, repository.id(), first, repository.id(), second);

        var calls = new AtomicInteger();
        var revoked = new AtomicInteger();
        String sha = commits.findById(second).orElseThrow().getSha();
        ExchangeFunction gitlab = request -> {
            int call = calls.incrementAndGet();
            if (call == rotateOnRequest) {
                storeToken(scope, IntegrationKind.GITLAB, "new-test-token");
            }
            boolean refused =
                    call > 1 && "Bearer old-test-token".equals(request.headers().getFirst(HttpHeaders.AUTHORIZATION));
            if (refused) revoked.incrementAndGet();
            return Mono.just(ClientResponse.create(refused ? HttpStatus.UNAUTHORIZED : HttpStatus.OK)
                    .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                    .body(refused ? "{}" : """
                            {"data":{"project":{"repository":{"commit":{"sha":"%s","authorEmail":"%s","author":null}}}}}
                            """.formatted(sha, EMAIL))
                    .build());
        };
        job = new CommitIdentityResolutionJob(
                resolutions,
                pauses,
                service,
                erasure,
                origins,
                new CommitIdentityResolutionProperties(true, 50),
                List.of(gitLabIdentities(gitlab, mock(Removals.class))),
                List.of(scopes),
                sourceConnections,
                connectionStatus,
                stored,
                organizations,
                meters);

        run(50);

        assertThat(fixtureRows.queryForMap(
                        "SELECT state, attempts FROM git.account_question WHERE commit_id = ?", second))
                .containsEntry("state", "PENDING")
                .containsEntry("attempts", 4);
        assertThat(calls).hasValue(rotateOnRequest);
        assertThat(revoked).hasValue(rotateOnRequest == 1 ? 0 : 1);

        // Only a new batch can use the new credential.
        run(50);

        assertThat(fixtureRows.queryForMap(
                        "SELECT state, attempts FROM git.account_question WHERE commit_id = ?", second))
                .containsEntry("state", "NO_ACCOUNT")
                .containsEntry("attempts", 5);
        assertThat(revoked).hasValue(rotateOnRequest == 1 ? 0 : 1);
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldCorrectAHealthyRepositoryBehindMoreThanFiftyPausedRepositories(boolean answersThrottledBatch)
            throws Exception {
        ProviderUser wrong = user("wrong");
        ProviderUser right = user("right");
        String throttledEmail = "throttled@example.com";
        Place throttled = repository();
        long waiting = commit(throttled, wrong, null, throttledEmail);
        for (int index = 0; index < 50; index++) {
            commit(repository(), wrong, null, throttledEmail);
        }
        Place healthy = repository();
        monitoredBy.put(throttled.nativeId(), List.of(scope));
        monitoredBy.put(healthy.nativeId(), List.of(workspace()));
        long corrected = commit(healthy, wrong, null, EMAIL);
        seed();
        assertThat(callerResolutions.findPendingRepositories().getFirst().getRepositoryId())
                .as("the throttled repository stands first in the queue")
                .isEqualTo(throttled.id());
        var credential = callerConnections.findForRequests(scope).orElseThrow();
        callerPauses.pause(
                scope,
                credential.connectionId(),
                credential.fencingToken().credentialGeneration(),
                Instant.now().minusSeconds(1));
        List<String> asked = new ArrayList<>();
        provider = question -> {
            asked.add(question.email());
            if (question.email().equals(throttledEmail)) {
                throttle(Instant.now());
                if (!answersThrottledBatch) return null;
            }
            return new Answer.Account(id(right), right.getNativeId());
        };

        run(50);

        assertThat(authorOf(corrected))
                .as("the repository behind the throttled one is corrected")
                .isEqualTo(right.getId());
        assertThat(authorOf(waiting)).isEqualTo(answersThrottledBatch ? right.getId() : wrong.getId());
        assertThat(asked)
                .as("the throttled repository is not asked again before its deadline")
                .containsExactly(throttledEmail, EMAIL);
        assertThat(fixtureRows.queryForObject(
                        "SELECT attempts FROM git.account_question WHERE repository_id = ?",
                        Integer.class,
                        throttled.id()))
                .isEqualTo(answersThrottledBatch ? 1 : 0);
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldReadAnAlreadyDeferredRepositoryThroughAnotherScope(boolean rotateAlternate) throws Exception {
        var project = repository();
        long queued = commit(project, null, null, EMAIL);
        seed();
        long alternate = workspace();
        monitoredBy.put(project.nativeId(), List.of(scope, alternate));
        var first = callerConnections.findForRequests(scope).orElseThrow();
        var second = callerConnections.findForRequests(alternate).orElseThrow();
        Instant reset = Instant.now().plus(Duration.ofHours(1)).truncatedTo(ChronoUnit.SECONDS);
        callerPauses.pause(scope, first.connectionId(), first.fencingToken().credentialGeneration(), reset);
        var ids =
                fixtureRows
                        .queryForList("SELECT id FROM git.account_question WHERE commit_id = ?", Long.class, queued)
                        .stream()
                        .map(Objects::requireNonNull)
                        .toList();
        callerResolutions.defer(
                ids,
                first.connectionId(),
                first.fencingToken().credentialGeneration(),
                reset,
                false,
                CommitIdentityResolutionJob.MAX_ATTEMPTS);
        if (rotateAlternate) {
            callerPauses.pause(
                    alternate,
                    second.connectionId(),
                    second.fencingToken().credentialGeneration(),
                    reset.plusSeconds(60));
            storeToken(alternate, IntegrationKind.GITHUB, "healthy-replacement");
        }
        var right = user("right");
        provider = question -> new Answer.Account(id(right), right.getNativeId());

        run(50);

        assertThat(askedConnections)
                .containsExactly(callerConnections.findForRequests(alternate).orElseThrow());
        assertThat(authorOf(queued)).isEqualTo(right.getId());
        assertThat(callerPauses.pausedUntil(
                        scope, first.connectionId(), first.fencingToken().credentialGeneration()))
                .contains(reset);
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepTheLastAttemptWhenAnAlternateCannotAnswerAnAlreadyDeferredEmail() throws Exception {
        var project = repository();
        var wrong = user("wrong");
        var right = user("right");
        long waiting = commit(project, wrong, null, EMAIL);
        seed();
        int lastAttempt = CommitIdentityResolutionJob.MAX_ATTEMPTS - 1;
        fixtureRows.update("UPDATE git.account_question SET attempts = ? WHERE commit_id = ?", lastAttempt, waiting);
        Instant reset = Instant.now().plus(Duration.ofHours(1)).truncatedTo(ChronoUnit.SECONDS);
        provider = question -> throttle(reset);
        run(50);

        long alternate = workspace();
        monitoredBy.put(project.nativeId(), List.of(scope, alternate));
        var healthy = repository();
        long ready = commit(healthy, null, null, "ready@example.com");
        fixtureRows.update("""
                INSERT INTO git.account_question(repository_id, commit_id, actor_id, state, attempts)
                SELECT v.repository_id, v.commit_id, ca.actor_id, 'PENDING', v.attempts
                FROM (VALUES (?, ?, 4)) v(repository_id,commit_id,attempts)
                JOIN git.commit_actor ca ON ca.commit_id=v.commit_id AND ca.role='AUTHOR'
                """, healthy.id(), ready);
        monitoredBy.put(healthy.nativeId(), List.of(alternate));
        provider =
                question -> question.email().equals(EMAIL) ? null : new Answer.Account(id(right), right.getNativeId());

        run(50);

        assertThat(fixtureRows.queryForMap(
                        "SELECT state, attempts, deferred_until FROM git.account_question WHERE commit_id = ?",
                        waiting))
                .containsEntry("state", "PENDING")
                .containsEntry("attempts", lastAttempt)
                .containsEntry("deferred_until", Timestamp.from(reset));
        assertThat(authorOf(ready)).isEqualTo(right.getId());
        var second = callerConnections.findForRequests(alternate).orElseThrow();
        assertThat(askedConnections).hasSize(3).endsWith(second, second);

        var expired = Timestamp.from(Instant.EPOCH);
        OrganizationJobs.workspace(scope)
                .run(() -> fixtureRows.update(
                        "UPDATE provider_credential_pause SET paused_until = ? WHERE workspace_id = ?",
                        expired,
                        scope));
        fixtureRows.update("UPDATE git.account_question SET deferred_until = ? WHERE commit_id = ?", expired, waiting);
        provider = question -> new Answer.Account(id(right), right.getNativeId());

        run(50);

        assertThat(authorOf(waiting)).isEqualTo(right.getId());
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepPartialAnswersAndTryAnotherScopeWhenAReplacementIsPaused() throws Exception {
        var project = repository();
        String firstEmail = "partial@example.com";
        long first = commit(project, null, null, firstEmail);
        long second = commit(project, null, null, EMAIL);
        seed();
        long alternate = workspace();
        monitoredBy.put(project.nativeId(), List.of(scope, alternate));
        var right = user("right");
        var account = new Answer.Account(id(right), right.getNativeId());
        var adapter = mock(CommitIdentityProvider.class);
        when(adapter.kind()).thenReturn(IntegrationKind.GITHUB);
        when(adapter.answer(any(), anyLong(), eq(scope), any(), any())).thenAnswer(call -> {
            storeToken(scope, IntegrationKind.GITHUB, "paused-replacement");
            var replacement = callerConnections.findForRequests(scope).orElseThrow();
            var generation = CredentialGeneration.of(replacement.fencingToken());
            Instant reset = Instant.now().plus(Duration.ofHours(1));
            callerPauses.pause(scope, generation.connectionId(), generation.generation(), reset);
            Set<Question> questions = call.getArgument(4);
            var answered = questions.stream()
                    .filter(question -> question.email().equals(firstEmail))
                    .findFirst()
                    .orElseThrow();
            return new Batch(Map.of(answered, account), new Pause(reset, generation, Pause.Cause.ALREADY_STORED));
        });
        when(adapter.answer(any(), anyLong(), eq(alternate), any(), any())).thenAnswer(call -> {
            Set<Question> questions = call.getArgument(4);
            assertThat(questions).extracting(Question::email).containsExactly(EMAIL);
            return new Batch(Map.of(questions.iterator().next(), account), null);
        });
        job = new CommitIdentityResolutionJob(
                resolutions,
                pauses,
                service,
                erasure,
                origins,
                new CommitIdentityResolutionProperties(true, 50),
                List.of(adapter),
                List.of(scopes),
                sourceConnections,
                connectionStatus,
                stored,
                organizations,
                meters);

        run(50);

        assertThat(authorOf(first)).isEqualTo(right.getId());
        assertThat(authorOf(second)).isEqualTo(right.getId());
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepAnswersAndAskAnotherScopeWhenTheCredentialIsLost(boolean alternateAnswers) throws Exception {
        var project = repository();
        String firstEmail = "partial@example.com";
        long first = commit(project, null, null, firstEmail);
        long second = commit(project, null, null, EMAIL);
        seed();
        int lastAttempt = CommitIdentityResolutionJob.MAX_ATTEMPTS - 1;
        fixtureRows.update("UPDATE git.account_question SET attempts = ? WHERE commit_id = ?", lastAttempt, second);
        long alternate = workspace();
        monitoredBy.put(project.nativeId(), List.of(scope, alternate));
        var right = user("right");
        var account = new Answer.Account(id(right), right.getNativeId());
        var adapter = mock(CommitIdentityProvider.class);
        when(adapter.kind()).thenReturn(IntegrationKind.GITHUB);
        when(adapter.answer(any(), anyLong(), eq(scope), any(), any())).thenAnswer(call -> {
            Set<Question> questions = call.getArgument(4);
            var answered = questions.stream()
                    .filter(question -> question.email().equals(firstEmail))
                    .findFirst()
                    .orElseThrow();
            return new Batch(Map.of(answered, account), new CredentialLost());
        });
        when(adapter.answer(any(), anyLong(), eq(alternate), any(), any())).thenAnswer(call -> {
            Set<Question> questions = call.getArgument(4);
            assertThat(questions).extracting(Question::email).containsExactly(EMAIL);
            return new Batch(alternateAnswers ? Map.of(questions.iterator().next(), account) : Map.of(), null);
        });
        job = new CommitIdentityResolutionJob(
                resolutions,
                pauses,
                service,
                erasure,
                origins,
                new CommitIdentityResolutionProperties(true, 50),
                List.of(adapter),
                List.of(scopes),
                sourceConnections,
                connectionStatus,
                stored,
                organizations,
                meters);

        run(50);

        assertThat(authorOf(first)).isEqualTo(right.getId());
        assertThat(authorOf(second)).isEqualTo(alternateAnswers ? right.getId() : null);
        assertThat(fixtureRows.queryForMap(
                        "SELECT state, attempts, deferred_until FROM git.account_question WHERE commit_id = ?", second))
                .containsEntry("state", alternateAnswers ? "RESOLVED" : "PENDING")
                .containsEntry("attempts", alternateAnswers ? CommitIdentityResolutionJob.MAX_ATTEMPTS : lastAttempt)
                .containsEntry("deferred_until", null);
    }

    /** The first connection is lost at the provider, and nothing here knows it yet. */
    @UnboundEntryPoint
    @Test
    void shouldGoOnWithTheNextRepositoryWhenOneConnectionIsLostAndTheOtherGivesNoAnswer() throws Exception {
        var unclear = repository();
        long stays = commit(unclear, null, null, EMAIL);
        var next = repository();
        long answered = commit(next, null, null, "next@example.com");
        seed();
        fixtureRows.update("UPDATE git.account_question SET attempts = 1 WHERE commit_id = ?", answered);
        long alternate = workspace();
        monitoredBy.put(unclear.nativeId(), List.of(scope, alternate));
        monitoredBy.put(next.nativeId(), List.of(alternate));
        var right = user("right");
        var adapter = mock(CommitIdentityProvider.class);
        when(adapter.kind()).thenReturn(IntegrationKind.GITHUB);
        when(adapter.answer(any(), anyLong(), eq(scope), any(), any()))
                .thenReturn(new Batch(Map.of(), new CredentialLost()));
        when(adapter.answer(any(), anyLong(), eq(alternate), any(), any())).thenAnswer(call -> {
            Set<Question> questions = call.getArgument(4);
            return new Batch(
                    questions.stream()
                            .filter(question -> question.email().equals("next@example.com"))
                            .collect(Collectors.toMap(
                                    Function.identity(), _ -> new Answer.Account(id(right), right.getNativeId()))),
                    null);
        });
        job = new CommitIdentityResolutionJob(
                resolutions,
                pauses,
                service,
                erasure,
                origins,
                new CommitIdentityResolutionProperties(true, 50),
                List.of(adapter),
                List.of(scopes),
                sourceConnections,
                connectionStatus,
                stored,
                organizations,
                meters);

        run(50);

        assertThat(authorOf(answered)).isEqualTo(right.getId());
        assertThat(fixtureRows.queryForMap(
                        "SELECT state, attempts FROM git.account_question WHERE commit_id = ?", stays))
                .containsEntry("state", "PENDING")
                .containsEntry("attempts", 0);
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepTheLastAttemptWhenTheAnswerCouldNotBeStored() throws Exception {
        long commit = queueAtLastAttempt(repository(), EMAIL);
        var right = user("right");
        provider = question -> new Answer.Account(id(right), right.getNativeId());
        var failing = mock(CommitIdentityResolutionService.class, delegatesTo(service));
        doThrow(new IllegalStateException("deadlock"))
                .when(failing)
                .apply(anyLong(), anyLong(), anyLong(), any(), any());
        job = new CommitIdentityResolutionJob(
                resolutions,
                pauses,
                failing,
                erasure,
                origins,
                new CommitIdentityResolutionProperties(true, 50),
                List.of(new TableProvider()),
                List.of(scopes),
                sourceConnections,
                connectionStatus,
                stored,
                organizations,
                meters);

        run(50);
        assertThat(states()).containsExactly("PENDING");

        job = null;
        run(50);
        assertThat(authorOf(commit)).isEqualTo(right.getId());
    }

    private enum Change {
        NONE,
        ROTATED_CREDENTIAL,
        NEW_MONITOR
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @EnumSource(Change.class)
    void shouldSkipADeferredRepositoryUntilACredentialCanReadIt(Change change) throws Exception {
        var project = repository();
        long waiting = commit(project, null, null, EMAIL);
        seed();
        var watchedPauses = mock(ProviderCredentialPauseRepository.class, delegatesTo(pauses));
        job = new CommitIdentityResolutionJob(
                resolutions,
                watchedPauses,
                service,
                erasure,
                origins,
                new CommitIdentityResolutionProperties(true, 50),
                List.of(new TableProvider()),
                List.of(scopes),
                sourceConnections,
                connectionStatus,
                stored,
                organizations,
                meters);
        Instant reset = Instant.now().plus(Duration.ofHours(1));
        provider = question -> throttle(reset);
        run(50);
        long alternate = workspace();
        if (change == Change.ROTATED_CREDENTIAL) {
            storeToken(scope, IntegrationKind.GITHUB, "new-test-token");
        } else if (change == Change.NEW_MONITOR) {
            monitoredByDefault = List.of(scope, alternate);
        }
        var right = user("right");
        provider = question -> new Answer.Account(id(right), right.getNativeId());
        clearInvocations(watchedPauses);

        run(50);

        if (change == Change.NONE) {
            // Only a turn reads a credential's pause, so no read here means the job skipped the repository.
            verify(watchedPauses, never()).pausedUntil(anyLong(), anyLong(), anyLong());
            assertThat(authorOf(waiting)).isNull();
            assertThat(askedConnections).hasSize(1);
        } else {
            assertThat(authorOf(waiting)).isEqualTo(right.getId());
            assertThat(askedConnections)
                    .hasSize(2)
                    .last()
                    .isEqualTo(callerConnections
                            .findForRequests(change == Change.NEW_MONITOR ? alternate : scope)
                            .orElseThrow());
        }
    }

    @UnboundEntryPoint
    @Test
    void shouldSetAsideTheOtherRepositoriesOfAThrottledScopeWithoutAskingTheProvider() throws Exception {
        ProviderUser wrong = user("wrong");
        String throttledEmail = "throttled@example.com";
        Place first = repository();
        commit(first, wrong, null, throttledEmail);
        seed();
        Instant reset = Instant.now().plus(Duration.ofMinutes(40)).truncatedTo(ChronoUnit.SECONDS);
        List<String> asked = new ArrayList<>();
        provider = question -> {
            asked.add(question.email());
            return throttle(reset);
        };
        run(50);
        // A repository of the same credential comes due later, on another server that never saw the throttle.
        Place sibling = repository();
        commit(sibling, wrong, null, EMAIL);
        seed();
        job = null;

        run(50);

        assertThat(asked)
                .as("one request for the whole credential, across servers")
                .containsExactly(throttledEmail);
        assertThat(fixtureRows.queryForList(
                        "SELECT deferred_until FROM git.account_question WHERE repository_id = ?",
                        Timestamp.class,
                        sibling.id()))
                .singleElement()
                .satisfies(until -> assertThat(until.toInstant()).isEqualTo(reset));
        assertThat(attempts()).containsOnly(0);
    }

    @UnboundEntryPoint
    @Test
    void shouldAnswerTheNextRepositoryWhenTheFirstOneAlwaysFails() throws Exception {
        ProviderUser right = user("right");
        String failing = "failing@example.com";
        long stuck = commit(repository(), null, null, failing);
        long healthy = commit(repository(), null, null, EMAIL);
        seed();
        provider = question ->
                question.email().equals(failing) ? outage() : new Answer.Account(id(right), right.getNativeId());

        run(50);
        assertThat(authorOf(healthy))
                .as("the outage pauses the credential first")
                .isNull();
        endTheWait();
        run(50);

        assertThat(authorOf(healthy)).isEqualTo(right.getId());

        for (int pass = 0; pass <= CommitIdentityResolutionJob.MAX_ATTEMPTS; pass++) {
            endTheWait();
            run(50);
        }
        assertThat(fixtureRows.queryForList(
                        "SELECT state, attempts FROM git.account_question WHERE commit_id = ?", stuck))
                .as("an outage never uses up the last attempt")
                .isNotEmpty()
                .allSatisfy(row -> assertThat(row)
                        .containsEntry("state", "PENDING")
                        .containsEntry("attempts", CommitIdentityResolutionJob.MAX_ATTEMPTS - 1));
    }

    @UnboundEntryPoint
    @Test
    void shouldPauseTheCredentialWhenAThrottledBatchAnsweredEveryEmail() throws Exception {
        ProviderUser right = user("right");
        long answered = commit(repository(), null, null, EMAIL);
        seed();
        Instant reset = Instant.now().plus(Duration.ofHours(3)).truncatedTo(ChronoUnit.SECONDS);
        provider = question -> {
            throttle(reset);
            return new Answer.Account(id(right), right.getNativeId());
        };
        run(50);
        assertThat(authorOf(answered)).isEqualTo(right.getId());

        long waiting = commit(repository(), null, null, "waiting@example.com");
        seed();
        job = null;
        run(50);

        assertThat(askedConnections).hasSize(1);
        assertThat(authorOf(waiting)).isNull();
        assertThat(fixtureRows.queryForList(
                        "SELECT state, attempts, deferred_until FROM git.account_question WHERE commit_id = ?",
                        waiting))
                .isNotEmpty()
                .allSatisfy(row -> assertThat(row)
                        .containsEntry("state", "PENDING")
                        .containsEntry("attempts", 0)
                        .containsEntry("deferred_until", Timestamp.from(reset)));
    }

    @UnboundEntryPoint
    @Test
    void shouldChangeNothingWhenTheProviderGivesNoAnswerAndGiveUpAfterTheLastAttempt() throws Exception {
        ProviderUser wrong = user("wrong");
        long commit = commit(repository(), wrong, null, EMAIL);
        seed();

        for (int attempt = 1; attempt < CommitIdentityResolutionJob.MAX_ATTEMPTS; attempt++) {
            run(50);
            assertThat(states()).containsOnly("PENDING");
        }
        run(50);

        assertThat(states()).containsOnly("UNANSWERED");
        assertThat(authorOf(commit)).isEqualTo(wrong.getId());
        assertThat(accountLinks()).as("only the original account link remains").isEqualTo(1);
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepTheEmailWaitingWhenNoConnectionMonitorsTheRepository() throws Exception {
        ProviderUser wrong = user("wrong");
        long commit = commit(repository(), wrong, null, EMAIL);
        seed();
        monitoredByDefault = List.of();
        provider = question -> new Answer.NoAccount();

        for (int pass = 0; pass <= CommitIdentityResolutionJob.MAX_ATTEMPTS; pass++) run(50);

        assertThat(authorOf(commit)).isEqualTo(wrong.getId());
        assertThat(states()).containsOnly("PENDING");
        assertThat(attempts()).containsOnly(0);
        assertThat(askedConnections).isEmpty();
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldResolveTheSameEmailWithANewTokenAfterTheProviderRefusedTheOldOne(boolean reported) throws Exception {
        ProviderUser right = user("right");
        long commit = commit(repository(), null, null, EMAIL);
        seed();
        if (reported) report(scope, ConnectionProblemType.CREDENTIAL_REFUSED);
        provider = question -> loseCredential();
        int passes = CommitIdentityResolutionJob.MAX_ATTEMPTS + 1;

        for (int pass = 0; pass < passes; pass++) run(50);

        assertThat(states()).containsOnly("PENDING");
        assertThat(attempts()).containsOnly(0);
        assertThat(askedConnections).hasSize(reported ? 0 : passes);
        assertThat(meters.counter("commit.identity.resolutions", "outcome", "deferred")
                        .count())
                .isEqualTo(reported ? 0 : passes);

        storeToken(scope, IntegrationKind.GITHUB, "new-test-token");
        provider = question -> new Answer.Account(id(right), right.getNativeId());
        run(50);

        assertThat(authorOf(commit)).isEqualTo(right.getId());
        assertThat(states()).containsOnly("RESOLVED");
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @EnumSource(
            value = ConnectionProblemType.class,
            names = {"CREDENTIAL_REFUSED", "PROVIDER_SUSPENDED"})
    void shouldAnswerForAnotherConnectionWhileOneCannotBeUsed(ConnectionProblemType problem) throws Exception {
        ProviderUser right = user("right");
        Place broken = repository();
        Place healthy = repository();
        long waiting = commit(broken, null, null, "waiting@example.com");
        commit(broken, null, null, "also-waiting@example.com");
        long ready = commit(healthy, null, null, EMAIL);
        long other = workspace();
        monitoredBy.put(healthy.nativeId(), List.of(other));
        seed();
        assertThat(callerResolutions.findPendingRepositories().getFirst().getRepositoryId())
                .as("the repository of the broken connection stands first in the queue")
                .isEqualTo(broken.id());
        report(scope, problem);
        provider = question -> new Answer.Account(id(right), right.getNativeId());

        var restarted = new SimpleMeterRegistry();
        job(50, restarted).measureAtStartup();
        assertThat(restarted.get("commit.identity.pending").gauge().value()).isEqualTo(1);
        assertThat(restarted
                        .get("commit.identity.waiting.for.connection")
                        .gauge()
                        .value())
                .isEqualTo(2);

        run(50);

        assertThat(authorOf(ready)).isEqualTo(right.getId());
        assertThat(authorOf(waiting)).isNull();
        assertThat(askedConnections)
                .containsExactly(callerConnections.findForRequests(other).orElseThrow());
        assertThat(meters.get("commit.identity.pending").gauge().value()).isZero();
        assertThat(meters.get("commit.identity.waiting.for.connection").gauge().value())
                .isEqualTo(2);
    }

    @UnboundEntryPoint
    @Test
    void shouldAskNothingMoreWithACredentialThatTheProviderJustRefused() throws Exception {
        ProviderUser right = user("right");
        Place healthy = repository();
        commit(repository(), null, null, "first@example.com");
        commit(repository(), null, null, "second@example.com");
        long ready = commit(healthy, null, null, EMAIL);
        long other = workspace();
        monitoredBy.put(healthy.nativeId(), List.of(other));
        seed();
        provider = question ->
                question.email().equals(EMAIL) ? new Answer.Account(id(right), right.getNativeId()) : loseCredential();
        var refused = callerConnections.findForRequests(scope).orElseThrow();
        var working = callerConnections.findForRequests(other).orElseThrow();
        fixtureRows.update("""
                UPDATE git.account_question SET attempts = 1
                WHERE repository_id = ?
                """, healthy.id());

        run(50);

        assertThat(askedConnections).containsExactly(refused, working);
        assertThat(authorOf(ready)).isEqualTo(right.getId());
        assertThat(states()).containsExactlyInAnyOrder("PENDING", "PENDING", "RESOLVED");
        assertThat(attempts()).containsExactlyInAnyOrder(0, 0, 2);
    }

    private void report(long workspaceId, ConnectionProblemType problem) {
        OrganizationJobs.workspace(workspaceId).run(() -> {
            var connection =
                    connections.findActive(workspaceId, IntegrationKind.GITHUB).orElseThrow();
            ConnectionFixtures.report(connection, problem, Instant.now());
            connectionRows.saveAndFlush(connection);
        });
    }

    @UnboundEntryPoint
    @Test
    void shouldAskOnceWhoWroteTheNewCommitsBehindTheEmailsThatWait() throws Exception {
        Place repository = repository();
        long older = commit(repository, null, null, "older@example.com");
        seed();
        ProviderUser author = user("author");
        long first = commit(repository, null, null, EMAIL);
        long second = commit(repository, null, null, EMAIL);
        List<String> asked = new ArrayList<>();
        provider = question -> {
            asked.add(question.email());
            return EMAIL.equals(question.email())
                    ? new Answer.Account(id(author), author.getNativeId())
                    : new Answer.NoAccount();
        };

        run(1);
        run(50);
        run(50);

        assertThat(asked).containsExactly("older@example.com", EMAIL);
        assertThat(authorOf(older)).isNull();
        assertThat(List.of(first, second))
                .allSatisfy(commit -> assertThat(authorOf(commit)).isEqualTo(author.getId()));
    }

    @UnboundEntryPoint
    @Test
    void shouldAskAgainForANewCommitOnlyWhenTheEmailHasAnAccount() throws Exception {
        Place repository = repository();
        ProviderUser author = user("author");
        commit(repository, null, null, EMAIL);
        commit(repository, null, null, "nobody@example.com");
        provider = question -> EMAIL.equals(question.email())
                ? new Answer.Account(id(author), author.getNativeId())
                : new Answer.NoAccount();
        run(50);
        long linkedLater = commit(repository, null, null, EMAIL);
        commit(repository, null, null, "nobody@example.com");
        List<String> askedAgain = new ArrayList<>();
        var answers = provider;
        provider = question -> {
            askedAgain.add(question.email());
            return answers.apply(question);
        };

        run(50);

        assertThat(askedAgain).containsExactly(EMAIL);
        assertThat(authorOf(linkedLater)).isEqualTo(author.getId());
        assertThat(states()).containsExactlyInAnyOrder("RESOLVED", "NO_ACCOUNT");
    }

    /** The statements are those of the "Undo" section of the operator guide for commit links. */
    @UnboundEntryPoint
    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void shouldKeepAnUndoneLinkOnceTheOperatorEndedTheQuestion(boolean everyActor, boolean hadLink) throws Exception {
        asksAboutEveryActor = everyActor;
        Place repository = repository();
        ProviderUser wrong = user("wrong");
        ProviderUser previous = hadLink ? user("previous") : null;
        long undone = commit(repository, previous, null, EMAIL);
        seed();
        List<String> asked = new ArrayList<>();
        provider = question -> {
            asked.add(question.email());
            return new Answer.Account(id(wrong), wrong.getNativeId());
        };
        run(50);
        assertThat(authorOf(undone)).isEqualTo(wrong.getId());

        long currentId = Objects.requireNonNull(fixtureRows.queryForObject("""
                SELECT l.id FROM git.actor_account l JOIN git.commit_actor ca ON ca.actor_id=l.actor_id
                WHERE ca.commit_id=? AND ca.role='AUTHOR' AND l.until IS NULL
                """, Long.class, undone));
        Long previousId = fixtureRows.queryForObject("""
                SELECT p.id FROM git.actor_account l LEFT JOIN git.actor_account p
                    ON p.actor_id=l.actor_id AND p.until=l.since WHERE l.id=?
                """, Long.class, currentId);
        assertThat(previousId != null).isEqualTo(hadLink);
        fixtureSql.write(rows -> {
            assertThat(rows.update("""
                    UPDATE git.account_question q SET state = 'NO_ACCOUNT', finished_at = 'infinity'
                      FROM git.actor asked, git.actor changed, git.actor_account l
                     WHERE l.id = ? AND l.until IS NULL AND changed.id = l.actor_id
                       AND asked.id = q.actor_id AND asked.repository_id = changed.repository_id
                       AND asked.email = changed.email
                    """, currentId)).isOne();
            assertThat(rows.update("""
                    WITH ended AS (
                        UPDATE git.actor_account SET until = greatest(since, statement_timestamp())
                         WHERE id = ? AND until IS NULL RETURNING actor_id, server_id, since, until
                    )
                    INSERT INTO git.actor_account (actor_id, server_id, user_id, source, since)
                    SELECT e.actor_id, e.server_id, p.user_id, coalesce(p.source, 'HOST'), e.until
                      FROM ended e LEFT JOIN git.actor_account p
                        ON p.id = ? AND p.actor_id = e.actor_id AND p.until = e.since
                     WHERE CAST(? AS bigint) IS NULL OR p.id IS NOT NULL
                    """, currentId, previousId, previousId)).isOne();
        });
        long later = commit(repository, null, null, EMAIL);
        run(50);

        assertThat(asked).containsExactly(EMAIL);
        assertThat(authorOf(undone)).isEqualTo(previous == null ? null : previous.getId());
        assertThat(authorOf(later)).isNull();
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldAskAboutACommitterAndACoAuthorOnlyWhenTheProviderNamesEveryActor(boolean everyActor) throws Exception {
        asksAboutEveryActor = everyActor;
        ProviderUser known = user("known");
        ProviderUser found = user("found");
        long commit = commit(repository(), known, null, EMAIL);
        long coAuthor = contributor(commit, null, "coauthor@example.com");
        changeAddress(commit, "AUTHOR", "known@example.com");
        changeAddress(commit, "COMMITTER", "committer@example.com");
        List<String> asked = new ArrayList<>();
        provider = question -> {
            asked.add(question.email());
            return new Answer.Account(id(found), found.getNativeId());
        };

        run(50);
        run(50);

        if (everyActor) {
            assertThat(asked).containsExactlyInAnyOrder("committer@example.com", "coauthor@example.com");
            assertThat(committerOf(commit)).isEqualTo(id(found));
            assertThat(contributorUser(coAuthor)).isEqualTo(id(found));
        } else {
            assertThat(asked).isEmpty();
        }
    }

    /** A person can add the address to their account after the commit. */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldAskAgainADayAfterNoAccountOnlyWhenTheProviderNamesEveryActor(boolean everyActor) throws Exception {
        asksAboutEveryActor = everyActor;
        ProviderUser author = user("author");
        long commit = commit(repository(), null, null, EMAIL);
        var asked = new AtomicInteger();
        provider = question -> {
            asked.incrementAndGet();
            return new Answer.NoAccount();
        };
        run(50);
        run(50);
        assertThat(asked).as("no second question on the same day").hasValue(1);
        fixtureRows.update("UPDATE git.account_question SET finished_at = finished_at - INTERVAL '25 hours'");
        provider = question -> new Answer.Account(id(author), author.getNativeId());

        run(50);

        assertThat(authorOf(commit)).isEqualTo(everyActor ? id(author) : null);
    }

    @UnboundEntryPoint
    @Test
    void shouldAskAgainAfterNoAnswerOnlyWhenANewerCommitHasTheEmail() throws Exception {
        asksAboutEveryActor = true;
        Place repository = repository();
        commit(repository, null, null, EMAIL);
        run(50);
        fixtureRows.update("UPDATE git.account_question SET state = 'UNANSWERED', finished_at = now()");
        List<String> asked = new ArrayList<>();
        provider = question -> {
            asked.add(question.email());
            return new Answer.NoAccount();
        };

        run(50);
        assertThat(asked).isEmpty();
        commit(repository, null, null, EMAIL);
        run(50);

        assertThat(asked).containsExactly(EMAIL);
    }

    @UnboundEntryPoint
    @Test
    void shouldQueueNoNewAuthorOfARepositoryThatNoConnectionReads() throws Exception {
        monitoredByDefault = List.of();
        commit(repository(), null, null, EMAIL);

        run(50);

        assertThat(states()).isEmpty();
    }

    @UnboundEntryPoint
    @Test
    void shouldRemoveAnErasedPersonsEmailFromANewCommitOfAKnownEmail() throws Exception {
        Place repository = repository();
        ProviderUser author = user("author");
        commit(repository, null, null, EMAIL);
        provider = question -> new Answer.Account(id(author), author.getNativeId());
        run(50);
        long later = commit(repository, null, null, EMAIL);
        provider = question -> new Answer.Erased();

        run(50);

        assertThat(fixtureRows.queryForMap(
                        "SELECT a.email AS author_email, c.message, a.erased AS author_erased FROM git.commit c JOIN git.commit_actor ca ON ca.commit_id=c.id AND ca.role='AUTHOR' JOIN git.actor a ON a.id=ca.actor_id WHERE c.id=?",
                        later))
                .containsEntry("author_email", null)
                .containsEntry("message", "")
                .containsEntry("author_erased", true);
    }

    /** GitLab can link only the contributor row, so the author without a link would bring the question back. */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldAskOnceAboutAnEmailThatACommitKeepsForAnotherPerson(boolean committer) throws Exception {
        ProviderUser other = user("other");
        fixtureRows.update("UPDATE provider_user SET email = ? WHERE id = ?", EMAIL, id(other));
        long commit = commit(repository(), null, committer ? other : null, EMAIL);
        if (!committer) contributor(commit, other, EMAIL);
        var asked = new AtomicInteger();
        provider = question -> {
            asked.incrementAndGet();
            return new Answer.Erased();
        };

        run(50);
        run(50);

        assertThat(asked).hasValue(1);
        assertThat(fixtureRows.queryForObject(
                        "SELECT a.email FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id WHERE ca.commit_id=? AND ca.role='AUTHOR'",
                        String.class,
                        commit))
                .isEqualTo(EMAIL);
    }

    /** The transaction of a commit with a lower id can end after the question about a higher one. */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldAskAboutAnotherCommitWhenOneKeepsTheEmailForAnotherPerson(boolean lowerId) throws Exception {
        Place repository = repository();
        ProviderUser other = user("other");
        fixtureRows.update("UPDATE provider_user SET email = ? WHERE id = ?", EMAIL, id(other));
        long lower = commit(repository, other, other, "other@example.com");
        long kept = commit(repository, null, null, EMAIL);
        contributor(kept, other, EMAIL);
        var asked = new AtomicInteger();
        provider = question -> {
            asked.incrementAndGet();
            return new Answer.Erased();
        };
        run(50);
        long later = lowerId ? lower : commit(repository, null, null, EMAIL);
        if (lowerId) {
            fixtureRows.update(
                    "DELETE FROM git.actor_account WHERE actor_id IN (SELECT actor_id FROM git.commit_actor WHERE commit_id=?)",
                    later);
            changeAddress(later, "AUTHOR", EMAIL);
        }
        run(50);
        run(50);
        int settled = asked.get();
        run(50);

        assertThat(fixtureRows.queryForMap(
                        "SELECT a.email AS author_email, c.message, a.erased AS author_erased FROM git.commit c JOIN git.commit_actor ca ON ca.commit_id=c.id AND ca.role='AUTHOR' JOIN git.actor a ON a.id=ca.actor_id WHERE c.id=?",
                        later))
                .containsEntry("author_email", null)
                .containsEntry("message", "")
                .containsEntry("author_erased", true);
        assertThat(fixtureRows.queryForObject(
                        "SELECT a.email FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id WHERE ca.commit_id=? AND ca.role='AUTHOR'",
                        String.class,
                        kept))
                .isEqualTo(EMAIL);
        assertThat(asked).as("no run asks again when nothing is new").hasValue(settled);
    }

    /** An erasure takes all questions of a commit in the order of their ids. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldWaitForAnErasureThatHoldsAnEarlierQuestionOfTheCommit(boolean erased) throws Exception {
        Place repository = repository();
        long commit = commit(repository, null, null, EMAIL);
        long contributor = contributor(commit, user("linked"), EMAIL);
        long earlier = question(repository, commit, contributor);
        long answered = question(repository, commit, null);
        assertAppliedBeside(
                () -> lockQuestion(earlier),
                () -> lockQuestion(answered),
                repository,
                answered,
                erased ? new Answer.Erased() : new Answer.NoAccount());
    }

    /** An erasure also takes the commits in the order of their ids, whatever place holds the email. */
    @Test
    void shouldWaitForAnErasureThatHoldsAnEarlierCommitWithTheEmail() throws Exception {
        Place repository = repository();
        ProviderUser right = user("right");
        long committed = commit(repository, null, null, EMAIL);
        long authored = commit(repository, null, null, EMAIL);
        changeAddress(committed, "AUTHOR", "other@example.com");
        changeAddress(authored, "COMMITTER", "other@example.com");
        long answered = question(repository, authored, null);

        assertAppliedBeside(
                () -> erasure.lockForMarks(List.of(committed)),
                () -> fixtureRows.queryForList("SELECT id FROM git.commit WHERE id = ? FOR NO KEY UPDATE", authored),
                repository,
                answered,
                new Answer.Account(id(right), right.getNativeId()));

        assertThat(committerOf(committed)).isEqualTo(id(right));
        assertThat(authorOf(authored)).isEqualTo(id(right));
    }

    private void assertAppliedBeside(Runnable first, Runnable second, Place repository, long question, Answer answer)
            throws Exception {
        var erasing = HeldTransaction.holdIn(new TransactionTemplate(transactionManager), jdbc, first, second);
        var applied = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(
                () -> service.apply(question, repository.id(), Objects.requireNonNull(github.getId()), EMAIL, answer)));

        erasing.commitAfter(applied);

        assertThat(applied.get(30, TimeUnit.SECONDS).outcome()).isIn("erased", "no_account", "resolved");
    }

    private void lockQuestion(long question) {
        fixtureRows.queryForList("SELECT id FROM git.account_question WHERE id = ? FOR UPDATE", question);
    }

    private long question(Place repository, long commit, @Nullable Long contributor) {
        return Objects.requireNonNull(
                fixtureRows.queryForObject("""
                INSERT INTO git.account_question(repository_id, commit_id, actor_id, state, attempts)
                SELECT ?, ca.commit_id, ca.actor_id, 'PENDING', 0 FROM git.commit_actor ca
                WHERE ca.commit_id=? AND (CASE WHEN CAST(? AS bigint) IS NULL THEN ca.role='AUTHOR' ELSE ca.id=? END)
                RETURNING id
                """, Long.class, repository.id(), commit, contributor, contributor));
    }

    /** The person can close their account at the provider after the erasure. */
    @UnboundEntryPoint
    @Test
    void shouldRemoveAnErasedPersonsEmailFromANewCommitWhenTheProviderNamesNoAccountAnyMore() throws Exception {
        Place repository = repository();
        commit(repository, null, null, EMAIL);
        provider = question -> new Answer.Erased();
        run(50);
        long later = commit(repository, null, null, EMAIL);
        long other = commit(repository, null, null, "other@example.com");
        provider = question -> new Answer.NoAccount();

        run(50);

        assertThat(fixtureRows.queryForMap(
                        "SELECT a.email AS author_email, c.message, a.erased AS author_erased FROM git.commit c JOIN git.commit_actor ca ON ca.commit_id=c.id AND ca.role='AUTHOR' JOIN git.actor a ON a.id=ca.actor_id WHERE c.id=?",
                        later))
                .containsEntry("author_email", null)
                .containsEntry("message", "")
                .containsEntry("author_erased", true);
        assertThat(fixtureRows.queryForObject(
                        "SELECT a.email FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id WHERE ca.commit_id=? AND ca.role='AUTHOR'",
                        String.class,
                        other))
                .isEqualTo("other@example.com");
    }

    @UnboundEntryPoint
    @Test
    void shouldEndTheQuestionWhenErasureRemovedTheEmail() throws Exception {
        long commit = commit(repository(), null, null, EMAIL);
        seed();
        fixtureRows.update(
                "UPDATE git.actor SET erased=true, name=NULL, email=NULL WHERE id IN (SELECT actor_id FROM git.commit_actor WHERE commit_id=?)",
                commit);

        run(50);

        assertThat(states()).containsOnly("RESOLVED");
        assertThat(meters.counter("commit.identity.resolutions", "outcome", "erased")
                        .count())
                .isEqualTo(1);
    }

    @UnboundEntryPoint
    @Test
    void shouldResumeWithTheNextEmailAfterEachRun() throws Exception {
        ProviderUser right = user("right");
        Place repository = repository();
        commit(repository, null, null, "a@example.com");
        commit(repository, null, null, "b@example.com");
        seed();
        provider = question -> new Answer.Account(id(right), right.getNativeId());

        run(1);
        assertThat(states()).containsExactlyInAnyOrder("RESOLVED", "PENDING");
        run(1);

        assertThat(states()).containsOnly("RESOLVED");
        assertThat(meters.get("commit.identity.pending").gauge().value()).isZero();
    }

    @UnboundEntryPoint
    @Test
    void shouldDeleteARecordAfterItsRetentionWithoutTheCorrectionJob() throws Exception {
        ProviderUser right = user("right");
        commit(repository(), null, null, EMAIL);
        seed();
        provider = question -> new Answer.Account(id(right), right.getNativeId());
        run(50);
        assertThat(accountLinks()).isPositive();
        fixtureRows.update(
                "UPDATE git.actor_account SET since='-infinity', until=?",
                Timestamp.from(Instant.now().minus(Duration.ofDays(30)).minus(Duration.ofHours(1))));

        var retention = new CommitIdentityChangeRetentionJob(changes, Clock.systemUTC());
        // The schedule binds each organization before it deletes.
        fixtureSql.first().bind().run(retention::deleteExpired);

        assertThat(accountLinks()).isZero();
    }

    @Test
    void shouldNotBlockTheDeleteOfAQueuedContributorOrRepository() throws Exception {
        Place repository = repository();
        long commit = commit(repository, null, null, EMAIL);
        long contributor = contributor(commit, null, "coauthor@example.com");
        seed();

        fixtureRows.update(
                "WITH gone AS (DELETE FROM git.commit_actor WHERE id=? RETURNING actor_id) DELETE FROM git.actor WHERE id IN (SELECT actor_id FROM gone)",
                contributor);
        assertThat(states()).hasSize(1);
        fixtureRows.update("DELETE FROM git.repository WHERE id = ?", repository.id());

        assertThat(states()).isEmpty();
    }

    @Test
    void shouldSeedOneRowForEachEmailOnGitHubOnly() throws Exception {
        Place repository = repository();
        long older = commit(repository, null, null, EMAIL);
        long newer = commit(repository, null, null, EMAIL);
        contributor(older, null, "coauthor@example.com");
        IdentityProvider gitlab = provider(IdentityProviderType.GITLAB, "https://gitlab.com");
        commit(repository(gitlab), null, null, "gitlab@example.com");

        seed();

        assertThat(fixtureRows.queryForList(
                        "SELECT q.commit_id FROM git.account_question q JOIN git.commit_actor ca ON ca.commit_id=q.commit_id AND ca.actor_id=q.actor_id WHERE ca.role <> 'CO_AUTHOR'",
                        Long.class))
                .containsOnly(newer);
        assertThat(fixtureRows.queryForList(
                        "SELECT q.commit_id FROM git.account_question q JOIN git.commit_actor ca ON ca.commit_id=q.commit_id AND ca.actor_id=q.actor_id WHERE ca.role = 'CO_AUTHOR'",
                        Long.class))
                .containsExactly(older);
    }

    /** The job runs on a scheduler thread, which holds no workspace and no bypass of a caller. */
    private void run(int batchSize) throws Exception {
        if (job == null) job = job(batchSize, meters);
        var running = job;
        Throwable[] failure = new Throwable[1];
        var thread = new Thread(running::run);
        thread.setUncaughtExceptionHandler((ignored, error) -> failure[0] = error);
        thread.start();
        thread.join();
        assertThat(failure[0]).isNull();
    }

    private CommitIdentityResolutionJob job(int batchSize, MeterRegistry registry) {
        return new CommitIdentityResolutionJob(
                resolutions,
                pauses,
                service,
                erasure,
                origins,
                new CommitIdentityResolutionProperties(true, batchSize),
                List.of(new TableProvider()),
                List.of(scopes),
                sourceConnections,
                connectionStatus,
                stored,
                organizations,
                registry);
    }

    private @Nullable Answer loseCredential() {
        batchLostItsCredential = true;
        return null;
    }

    private @Nullable Answer throttle(Instant until) {
        batchDeadline = until;
        return null;
    }

    private @Nullable Answer outage() {
        batchCause = Pause.Cause.OUTAGE;
        return throttle(Instant.now().plus(ProviderReply.UNNAMED_WAIT));
    }

    /** Moves every stored wait into the past, as time would. */
    private void endTheWait() {
        Timestamp expired = Timestamp.from(Instant.now().minusSeconds(1));
        OrganizationJobs.workspace(scope)
                .run(() -> fixtureRows.update(
                        "UPDATE provider_credential_pause SET paused_until = ? WHERE workspace_id = ?",
                        expired,
                        scope));
        fixtureRows.update(
                "UPDATE git.account_question SET deferred_until = ? WHERE deferred_until > ?", expired, expired);
        job = null;
    }

    private final class TableProvider implements CommitIdentityProvider {
        @Override
        public IntegrationKind kind() {
            return IntegrationKind.GITHUB;
        }

        @Override
        public boolean asksAboutEveryActor() {
            return asksAboutEveryActor;
        }

        @Override
        public Batch answer(
                String nameWithOwner,
                long serverId,
                long scopeId,
                ActiveConnection connection,
                Set<Question> questions) {
            askedConnections.add(connection);
            batchDeadline = null;
            batchCause = Pause.Cause.THROTTLE;
            batchLostItsCredential = false;
            Map<Question, Answer> answers = new HashMap<>();
            for (var question : questions) {
                var answer = provider.apply(question);
                if (answer != null) answers.put(question, answer);
            }
            if (batchLostItsCredential) return new Batch(answers, new CredentialLost());
            Instant until = batchDeadline;
            return new Batch(
                    answers,
                    until == null
                            ? null
                            : new Pause(until, CredentialGeneration.of(connection.fencingToken()), batchCause));
        }
    }

    /** Queues one row for each email of each GitHub repository, with its newest commit as the representative. */
    private void seed() {
        fixtureRows.update("""
                INSERT INTO git.account_question (repository_id, commit_id, actor_id, state, attempts)
                SELECT DISTINCT ON (ca.repository_id,a.email) ca.repository_id,ca.commit_id,ca.actor_id,'PENDING',0
                FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id
                JOIN git.repository r ON r.id=ca.repository_id JOIN integration_server p ON p.id=r.server_id
                WHERE p.type='GITHUB' AND a.email<>''
                ORDER BY ca.repository_id,a.email,ca.commit_id DESC,ca.role
                ON CONFLICT (actor_id) DO NOTHING
                """);
    }

    private List<@Nullable String> states() {
        return fixtureRows.queryForList("SELECT state FROM git.account_question", String.class);
    }

    private List<@Nullable Integer> attempts() {
        return fixtureRows.queryForList("SELECT attempts FROM git.account_question", Integer.class);
    }

    private @Nullable Long authorOf(long commit) {
        return fixtureRows.queryForObject(
                "SELECT l.user_id FROM git.commit_actor ca LEFT JOIN git.actor_account l ON l.actor_id=ca.actor_id AND l.until IS NULL WHERE ca.commit_id=? AND ca.role='AUTHOR'",
                Long.class,
                commit);
    }

    private @Nullable Long committerOf(long commit) {
        return fixtureRows.queryForObject(
                "SELECT l.user_id FROM git.commit_actor ca LEFT JOIN git.actor_account l ON l.actor_id=ca.actor_id AND l.until IS NULL WHERE ca.commit_id=? AND ca.role='COMMITTER'",
                Long.class,
                commit);
    }

    private @Nullable Long contributorUser(long contributor) {
        return fixtureRows.queryForObject(
                "SELECT l.user_id FROM git.commit_actor ca LEFT JOIN git.actor_account l ON l.actor_id=ca.actor_id AND l.until IS NULL WHERE ca.id=?",
                Long.class,
                contributor);
    }

    private static long id(ProviderUser user) {
        return Objects.requireNonNull(user.getId());
    }

    private IdentityProvider provider(IdentityProviderType type, String serverUrl) {
        return providers
                .findByTypeAndServerUrl(type, serverUrl)
                .orElseGet(() -> providers.save(new IdentityProvider(type, serverUrl)));
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
    }

    private ProviderUser user(String login) {
        var user = new ProviderUser();
        user.setNativeId(nativeId());
        user.setLogin(login);
        user.setName(login);
        user.setAvatarUrl("https://example.com/" + login + ".png");
        user.setHtmlUrl("https://example.com/" + login);
        user.setType(ProviderUser.Type.USER);
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        user.setServerId(Objects.requireNonNull(github.getId()));
        return users.save(user);
    }

    private Place repository() {
        return repository(github);
    }

    private void connectGitLab() {
        var workspace = workspaces.findById(scope).orElseThrow();
        OrganizationJobs.workspace(scope).run(() -> {
            var original = connections.findActive(scope, IntegrationKind.GITHUB).orElseThrow();
            ConnectionFixtures.end(connectionLifecycle, original);
            connect(workspace, IntegrationKind.GITLAB, new GitLabConfig(GITLAB, 1L, null), "old-test-token");
        });
    }

    private Place repository(IdentityProvider provider) {
        return StoredWorkFixtures.place(jdbc, provider, "identity/" + UUID.randomUUID(), nativeId(), "PRIVATE");
    }

    private long commit(
            Place repository, @Nullable ProviderUser author, @Nullable ProviderUser committer, String email) {
        String sha = UUID.randomUUID().toString().replace("-", "") + "00000000";
        Instant now = Instant.now();
        commits.upsertCommit(
                new CommitObservation(
                        repository.id(),
                        sha,
                        "Work",
                        null,
                        now,
                        now,
                        new CommitObservation.Actor(author == null ? null : author.getId(), email, "Author " + sha),
                        new CommitObservation.Actor(
                                committer == null ? null : committer.getId(), email, "Committer " + sha)),
                0,
                0,
                0,
                now,
                false,
                false);
        return Objects.requireNonNull(commits.findByShaAndRepositoryId(sha, repository.id())
                .orElseThrow()
                .getId());
    }

    private void changeAddress(long commit, String role, String email) {
        fixtureRows.update("""
                UPDATE git.actor SET email=? WHERE id=(SELECT actor_id FROM git.commit_actor WHERE commit_id=? AND role=?)
                """, email, commit, role);
    }

    private long accountLinks() {
        return fixtureSql.read(rows ->
                Objects.requireNonNull(rows.queryForObject("SELECT count(*) FROM git.actor_account", Long.class)));
    }

    private long contributor(long commit, @Nullable ProviderUser user, String email) {
        return fixtureSql.read(rows -> {
            long actor = Objects.requireNonNull(rows.queryForObject("""
                    INSERT INTO git.actor(repository_id, server_id, name, email)
                    SELECT r.id, r.server_id, c.sha, ? FROM git.commit c JOIN git.repository r ON r.id=c.repository_id
                    WHERE c.id=? RETURNING id
                    """, Long.class, email, commit));
            if (user != null) rows.update("""
                    INSERT INTO git.actor_account(actor_id,server_id,user_id,source,since)
                    SELECT id, server_id, ?, 'PROFILE', now() FROM git.actor WHERE id=?
                    """, user.getId(), actor);
            return Objects.requireNonNull(rows.queryForObject("""
                    INSERT INTO git.commit_actor(repository_id,commit_id,actor_id,role,ordinal)
                    SELECT repository_id, id, ?, 'CO_AUTHOR', 1 FROM git.commit WHERE id=? RETURNING id
                    """, Long.class, actor, commit));
        });
    }
}
