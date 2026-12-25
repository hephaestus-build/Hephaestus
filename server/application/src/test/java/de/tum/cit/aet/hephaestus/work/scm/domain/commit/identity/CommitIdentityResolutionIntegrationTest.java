package de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity;

import static de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource.WEBHOOK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReplyTest;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReplyTest.ReplyCase;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitContributorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetails;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetailsPersister;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitErasure;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CommitIdentityProvider.Answer;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CommitIdentityProvider.Batch;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CommitIdentityProvider.Question;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CommitIdentityStop.CredentialLost;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CommitIdentityStop.Pause;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.commit.CommitAuthorEnrichmentService;
import de.tum.cit.aet.hephaestus.work.scm.github.commit.GitHubCommitIdentityProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.commit.GitLabCommitIdentityProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryScopeProvider;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.jdbc.core.JdbcTemplate;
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

    /**
     * The check of a new connection asks this server about the token, and one server gives a token to one connection. A
     * reserved name reaches no real host.
     */
    private final String gitLabServer = "https://" + Unique.name("identity") + ".gitlab.example.test";

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private CommitRepository commits;

    @Autowired
    private CommitContributorRepository contributors;

    @Autowired
    private CommitDetailsPersister capture;

    @Autowired
    private UserRepository users;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CommitIdentityResolutionRepository queue;

    /** The queue as a job of this test sees it: only its own repositories wait. */
    private CommitIdentityResolutionRepository resolutions;

    private final Set<Long> ownRepositories = new HashSet<>();

    @Autowired
    private ProviderCredentialPauseRepository pauses;

    @Autowired
    private CommitIdentityChangeRepository changes;

    @Autowired
    private CommitIdentityResolutionService service;

    @Autowired
    private CommitErasure erasure;

    @Autowired
    private IdentityProviderLookup origins;

    private final Map<Long, List<Long>> monitoredBy = new HashMap<>();
    private List<Long> monitoredByDefault = List.of();
    private final RepositoryScopeProvider scopes = (_, nativeIds) -> nativeIds.stream()
            .collect(Collectors.toMap(Function.identity(), id -> monitoredBy.getOrDefault(id, monitoredByDefault)));
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final List<SourceConnection> askedConnections = new ArrayList<>();

    private IdentityProvider github;
    private Function<Question, @Nullable Answer> provider = question -> null;
    private @Nullable Instant batchDeadline;
    private Pause.Cause batchCause = Pause.Cause.THROTTLE;
    private boolean batchLostItsCredential;
    private boolean asksAboutNewAuthors;
    private @Nullable CommitIdentityResolutionJob job;

    /** The workspace that monitors each repository unless a test names another. */
    private long scope;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private StoredCredentials sourceCredentials;

    @Autowired
    private SourceConnections sourceConnections;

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

    @BeforeEach
    void setUp() {
        resolutions = mock(CommitIdentityResolutionRepository.class, delegatesTo(queue));
        doAnswer(_ -> queue.findPendingRepositories().stream()
                        .filter(waiting -> ownRepositories.contains(waiting.getRepositoryId()))
                        .toList())
                .when(resolutions)
                .findPendingRepositories();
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
        var connection = connectionRows.saveAndFlush(new Connection(workspace.getId(), kind, config));
        ConnectionFixtures.connect(connectionLifecycle, connection);
        ConnectionFixtures.storeToken(tokenReplacement, connectionRows, workspace.getId(), kind, token);
    }

    /**
     * The replies that need the wire and the stored deadline together: a named reset, a wait below the shortest one, a
     * wait above the longest one, and an answer beside an error. The tests of the two providers prove which stop each
     * other reply gives, and the cases below prove what the queue does with each stop.
     */
    private static final Set<String> QUEUED_REPLIES = Set.of(
            "GitHub 200, data null, quota spent, reset in 40 minutes",
            "GitLab 429 with Retry-After only",
            "GitLab 429 with a delay beyond the timestamp range",
            "a NOT_FOUND of one alias leaves the other fields an answer");

    static Stream<Arguments> providerReplies() {
        Instant tableTime = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        var replies = ProviderReplyTest.responsesAt(tableTime)
                .filter(reply -> QUEUED_REPLIES.contains(reply.name()))
                .toList();
        assertThat(replies).extracting(ReplyCase::name).containsExactlyInAnyOrderElementsOf(QUEUED_REPLIES);
        return replies.stream().map(reply -> Arguments.of(reply, tableTime));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("providerReplies")
    void shouldApplyProviderRepliesToTheQueue(ReplyCase reply, Instant tableTime) throws Exception {
        Repository project;
        if (reply.kind() == IntegrationKind.GITLAB) {
            connectGitLab();
            project = repository(provider(IdentityProviderType.GITLAB, gitLabServer));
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
                    scopes,
                    sourceConnections,
                    meters);
            Instant before = Instant.now();

            run(50);

            var row = jdbc.queryForMap(
                    "SELECT state, attempts, deferred_until FROM commit_identity_resolution WHERE commit_id = ?",
                    commit);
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
            } else {
                assertThat(row)
                        .containsEntry("state", "NO_ACCOUNT")
                        .containsEntry("attempts", 5)
                        .containsEntry("deferred_until", null);
            }
        }
    }

    private long queueAtLastAttempt(Repository project, String email) {
        long queued = commit(project, null, null, email);
        jdbc.update("""
                INSERT INTO commit_identity_resolution(repository_id, commit_id, source, state, attempts)
                VALUES (?, ?, 'AUTHOR', 'PENDING', 4)
                """, project.getId(), queued);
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
                    if (error.type() != null) entry.put("type", error.type());
                    if (error.underAlias())
                        entry.putArray("path").add("repository").add("commit1");
                }
            }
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
        if (kind == IntegrationKind.GITLAB) {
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
        var reader = new CommitAuthorEnrichmentService(
                commits,
                mock(CommitContributorRepository.class),
                resolutions,
                mock(CommitAuthorResolver.class),
                erasure,
                clients,
                mock(GitHubGraphQlSyncCoordinator.class),
                mock(GitHubExceptionClassifier.class),
                users,
                SourceWritesFixture.over(new PassThroughTransactionTemplate()),
                mock(ApplicationEventPublisher.class),
                Clock.systemUTC());
        return new GitHubCommitIdentityProvider(reader, users, removals);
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

    @Test
    void shouldCorrectEveryRowOfTheAnsweredEmailInItsRepositoryAndRecordEachChange() throws Exception {
        User wrong = user("wrong");
        User right = user("right");
        Repository repository = repository();
        long commit = commit(repository, wrong, wrong, EMAIL);
        long contributor = contributor(commit, wrong, EMAIL);
        long linked = commit(repository, right, null, EMAIL);
        long unlinked = commit(repository, null, null, EMAIL);
        long otherEmail = commit(repository, wrong, wrong, "other@example.com");
        long otherContributor = contributor(commit, wrong, "other@example.com");
        Repository otherRepository = repository();
        long elsewhere = commit(otherRepository, wrong, null, EMAIL);
        seed();
        jdbc.update("DELETE FROM commit_identity_resolution WHERE repository_id = ?", otherRepository.getId());
        provider =
                question -> question.email().equals(EMAIL) ? new Answer.Account(id(right), right.getNativeId()) : null;

        run(50);

        assertThat(authorOf(commit)).isEqualTo(right.getId());
        assertThat(committerOf(commit)).isEqualTo(right.getId());
        assertThat(contributorUser(contributor)).isEqualTo(right.getId());
        assertThat(authorOf(linked)).isEqualTo(right.getId());
        assertThat(authorOf(unlinked)).isEqualTo(right.getId());
        assertThat(states()).containsExactlyInAnyOrder("RESOLVED", "PENDING");
        assertThat(jdbc.queryForList(
                        "SELECT target FROM commit_identity_change WHERE old_user_id = ? AND new_user_id = ?"
                                + " AND outcome = 'resolved'",
                        String.class,
                        wrong.getId(),
                        right.getId()))
                .containsExactlyInAnyOrder(
                        "git_commit.author_id", "git_commit.committer_id", "commit_contributor.user_id");
        assertThat(jdbc.queryForList(
                        "SELECT row_id FROM commit_identity_change WHERE target = 'git_commit.author_id'"
                                + " AND row_id IN (?, ?)",
                        Long.class,
                        linked,
                        unlinked))
                .as("a row that is already right records no change")
                .containsExactly(unlinked);

        assertThat(authorOf(otherEmail)).isEqualTo(wrong.getId());
        assertThat(committerOf(otherEmail)).isEqualTo(wrong.getId());
        assertThat(contributorUser(otherContributor)).isEqualTo(wrong.getId());
        assertThat(authorOf(elsewhere)).as("another repository").isEqualTo(wrong.getId());
    }

    @Test
    void shouldClearTheLinkWhenTheProviderSaysThatNoAccountOwnsTheEmail() throws Exception {
        User wrong = user("wrong");
        long commit = commit(repository(), wrong, null, EMAIL);
        seed();
        provider = question -> new Answer.NoAccount();

        run(50);

        assertThat(authorOf(commit)).isNull();
        assertThat(states()).containsOnly("NO_ACCOUNT");
        assertThat(jdbc.queryForObject(
                        "SELECT new_user_id FROM commit_identity_change WHERE old_user_id = ? AND outcome = 'no_account'",
                        Long.class,
                        wrong.getId()))
                .isNull();
    }

    @Test
    void shouldKeepTheProviderAccountWhenCaptureHasADifferentStoredEmailMatch() throws Exception {
        User correct = user("correct");
        User stored = user("stored");
        Repository repository = repository();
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
                value -> "https://example.com/commit/" + value,
                email -> stored.getId(),
                (commit, captured, author, committer) ->
                        contributors.upsertContributor(commit.getId(), author, "CO_AUTHOR", "A", EMAIL, 1),
                null);

        assertThat(capture.persist(details, repository, origin, EventAttempt.none()))
                .isEqualTo(CommitDetailsPersister.Outcome.CAPTURED);

        assertThat(authorOf(commitId)).isEqualTo(correct.getId());
        assertThat(committerOf(commitId)).isEqualTo(correct.getId());
        assertThat(contributorUser(contributorId)).isEqualTo(correct.getId());
        assertThat(jdbc.queryForObject("SELECT message FROM git_commit WHERE id = ?", String.class, commitId))
                .isEqualTo("Captured");
    }

    @Test
    void shouldReplaceAStoredEmailLinkWhenTheProviderNamesAnotherAccount() {
        User stored = user("stored");
        User correct = user("correct");
        Repository repository = repository();
        long commit = commit(repository, stored, stored, EMAIL);
        String sha = commits.findById(commit).orElseThrow().getSha();
        var now = Instant.now();

        commits.upsertCommit(
                sha,
                "Provider update",
                null,
                null,
                now,
                now,
                null,
                null,
                null,
                now,
                repository.getId(),
                correct.getId(),
                correct.getId(),
                EMAIL,
                EMAIL,
                null,
                false);

        assertThat(authorOf(commit)).isEqualTo(correct.getId());
        assertThat(committerOf(commit)).isEqualTo(correct.getId());
    }

    @Test
    void shouldReadNoAccountEmailsAndAnErasedEmailWithoutLosingTheNull() throws Exception {
        Repository repository = repository();
        long erased = commit(repository, null, null, "erased@example.com");
        commit(repository, null, null, EMAIL);
        seed();
        jdbc.update("UPDATE commit_identity_resolution SET state = 'NO_ACCOUNT'" + ofThisTest());
        jdbc.update("UPDATE git_commit SET author_email = NULL, committer_email = NULL WHERE id = ?", erased);

        assertThat(resolutions.findNoAccountEmails(Objects.requireNonNull(repository.getId())))
                .containsExactlyInAnyOrder(EMAIL, null);
    }

    @Test
    void shouldKeepAClearWhenStoredEmailEnrichmentHasAnOlderExclusionList() throws Exception {
        User stored = user("stored");
        Repository repository = repository();
        long commit = commit(repository, stored, stored, EMAIL);
        seed();
        assertThat(resolutions.findNoAccountEmails(Objects.requireNonNull(repository.getId())))
                .isEmpty();
        provider = question -> new Answer.NoAccount();
        run(50);

        assertThat(commits.bulkUpdateAuthorIdFromStoredEmail(EMAIL, repository.getId(), stored.getId()))
                .isZero();
        assertThat(commits.bulkUpdateCommitterIdFromStoredEmail(EMAIL, repository.getId(), stored.getId()))
                .isZero();
        assertThat(authorOf(commit)).isNull();
        assertThat(committerOf(commit)).isNull();
    }

    @Test
    void shouldChangeOnlyTheRowsOfTheAnsweredEmail() throws Exception {
        User wrong = user("wrong");
        User right = user("right");
        Repository repository = repository();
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

    @Test
    void shouldChangeNoOtherRepository() throws Exception {
        User wrong = user("wrong");
        User right = user("right");
        Repository asked = repository();
        Repository other = repository();
        long commit = commit(asked, wrong, null, EMAIL);
        long untouched = commit(other, wrong, null, EMAIL);
        seed();
        jdbc.update("DELETE FROM commit_identity_resolution WHERE repository_id = ?", other.getId());
        provider = question -> new Answer.Account(id(right), right.getNativeId());

        run(50);

        assertThat(authorOf(commit)).isEqualTo(right.getId());
        assertThat(authorOf(untouched)).isEqualTo(wrong.getId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldClearAContradictedLinkWhenTheProviderNamesAnErasedAccount(boolean providerKnows) throws Exception {
        User wrong = user("wrong");
        User erased = user("erased");
        long commit = commit(repository(), wrong, null, EMAIL);
        long elsewhere = commit(repository(), null, null, EMAIL);
        jdbc.update(
                "INSERT INTO identity_restriction (id, provider_id, provider_user_key, provider_team_id, kind)"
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
        assertThat(jdbc.queryForList(
                        "SELECT id FROM git_commit" + ofThisTest()
                                + " AND author_erased AND author_email IS NULL AND message = ''",
                        Long.class))
                .as("the commit of the question and the one in another repository")
                .containsExactlyInAnyOrder(commit, elsewhere);
        assertThat(states()).containsOnly("RESOLVED");
        assertThat(changedLinks()).isEqualTo(1);
        assertThat(meters.counter("commit.identity.resolutions", "outcome", "erased")
                        .count())
                .as("the answer, and the question of the other repository that it settled")
                .isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(ints = {3, 36})
    void shouldChangeNothingAndSpendNoAttemptOfTheLastWhenTheRateLimitStopsTheRun(int hours) throws Exception {
        User wrong = user("wrong");
        long commit = commit(repository(), wrong, null, EMAIL);
        seed();
        // The email has one attempt left: a throttle must not take it.
        jdbc.update(
                "UPDATE commit_identity_resolution SET attempts = ?" + ofThisTest(),
                CommitIdentityResolutionJob.MAX_ATTEMPTS - 1);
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
        assertThat(jdbc.queryForList(
                        "SELECT deferred_until FROM commit_identity_resolution" + ofThisTest(), Timestamp.class))
                .singleElement()
                .satisfies(until -> {
                    Instant actual = until.toInstant();
                    if (hours == 3) assertThat(actual).isEqualTo(reset);
                    else assertThat(actual).isBetween(earliestCap, Instant.now().plus(Duration.ofHours(24)));
                    var credential = sourceConnections.findForRequests(scope).orElseThrow();
                    assertThat(pauses.pausedUntil(
                                    scope,
                                    credential.connectionId(),
                                    credential.fencingToken().credentialGeneration()))
                            .contains(actual);
                });
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldResumeDeferredWorkWithANewCredentialInTheSameWorkspace(boolean replaceToken) throws Exception {
        User right = user("right");
        long waiting = commit(repository(), null, null, EMAIL);
        seed();
        var old = sourceConnections.findForRequests(scope).orElseThrow();
        Instant reset = Instant.now().plus(Duration.ofMinutes(40)).truncatedTo(ChronoUnit.SECONDS);
        provider = question -> throttle(reset);
        run(50);
        assertThat(attempts()).containsExactly(0);
        assertThat(pauses.pausedUntil(
                        scope, old.connectionId(), old.fencingToken().credentialGeneration()))
                .contains(reset);

        if (replaceToken) {
            ConnectionFixtures.storeToken(
                    tokenReplacement, connectionRows, scope, IntegrationKind.GITHUB, "new-test-token");
        } else {
            var previous = connections.findActive(scope, IntegrationKind.GITHUB).orElseThrow();
            ConnectionFixtures.end(connectionLifecycle, previous);
            var ended = connectionRows.findById(previous.getId()).orElseThrow();
            ConnectionFixtures.connect(connectionLifecycle, ended);
            ConnectionFixtures.storeToken(
                    tokenReplacement, connectionRows, scope, IntegrationKind.GITHUB, "new-test-token");
        }
        var replacement = sourceConnections.findForRequests(scope).orElseThrow();
        assertThat(replacement).isNotEqualTo(old);
        provider = question -> new Answer.Account(id(right), right.getNativeId());

        job = null;
        run(50);

        assertThat(authorOf(waiting)).isEqualTo(right.getId());
        assertThat(askedConnections).containsExactly(old, replacement);
        assertThat(attempts()).containsExactly(1);
        assertThat(pauses.pausedUntil(
                        scope, old.connectionId(), old.fencingToken().credentialGeneration()))
                .contains(reset);
        assertThat(pauses.pausedUntil(
                        scope,
                        replacement.connectionId(),
                        replacement.fencingToken().credentialGeneration()))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void shouldKeepTheLastAttemptAvailableWhenGitLabRotatesATokenMidBatch(int rotateOnRequest) throws Exception {
        connectGitLab();
        var repository = repository(provider(IdentityProviderType.GITLAB, gitLabServer));
        long first = commit(repository, null, null, "first@example.com");
        long second = commit(repository, null, null, EMAIL);
        jdbc.update("""
                INSERT INTO commit_identity_resolution(repository_id, commit_id, source, state, attempts)
                VALUES (?, ?, 'AUTHOR', 'PENDING', 0), (?, ?, 'AUTHOR', 'PENDING', 4)
                """, repository.getId(), first, repository.getId(), second);

        var calls = new AtomicInteger();
        var revoked = new AtomicInteger();
        String sha = commits.findById(second).orElseThrow().getSha();
        ExchangeFunction gitlab = request -> {
            int call = calls.incrementAndGet();
            if (call == rotateOnRequest) {
                ConnectionFixtures.storeToken(
                        tokenReplacement, connectionRows, scope, IntegrationKind.GITLAB, "new-test-token");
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
                scopes,
                sourceConnections,
                meters);

        run(50);

        assertThat(jdbc.queryForMap(
                        "SELECT state, attempts FROM commit_identity_resolution WHERE commit_id = ?", second))
                .containsEntry("state", rotateOnRequest == 1 ? "NO_ACCOUNT" : "PENDING")
                .containsEntry("attempts", rotateOnRequest == 1 ? 5 : 4);
        assertThat(revoked).hasValue(rotateOnRequest == 1 ? 0 : 1);
    }

    @ParameterizedTest
    // The run has a limit of fifty reads, and a paused repository takes none of them.
    @CsvSource({"false, 50", "true, 1"})
    void shouldCorrectAHealthyRepositoryBehindPausedRepositories(boolean answersThrottledBatch, int alsoPaused)
            throws Exception {
        User wrong = user("wrong");
        User right = user("right");
        String throttledEmail = "throttled@example.com";
        Repository throttled = repository();
        long waiting = commit(throttled, wrong, null, throttledEmail);
        for (int index = 0; index < alsoPaused; index++) {
            commit(repository(), wrong, null, throttledEmail);
        }
        Repository healthy = repository();
        monitoredBy.put(throttled.getNativeId(), List.of(scope));
        monitoredBy.put(healthy.getNativeId(), List.of(workspace()));
        long corrected = commit(healthy, wrong, null, EMAIL);
        seed();
        assertThat(resolutions.findPendingRepositories().getFirst().getRepositoryId())
                .as("the throttled repository stands first in the queue")
                .isEqualTo(throttled.getId());
        var credential = sourceConnections.findForRequests(scope).orElseThrow();
        pauses.pause(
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
        assertThat(jdbc.queryForObject(
                        "SELECT attempts FROM commit_identity_resolution WHERE repository_id = ?",
                        Integer.class,
                        throttled.getId()))
                .isEqualTo(answersThrottledBatch ? 1 : 0);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldReadAnAlreadyDeferredRepositoryThroughAnotherScope(boolean rotateAlternate) throws Exception {
        var project = repository();
        long queued = commit(project, null, null, EMAIL);
        seed();
        long alternate = workspace();
        monitoredBy.put(project.getNativeId(), List.of(scope, alternate));
        var first = sourceConnections.findForRequests(scope).orElseThrow();
        var second = sourceConnections.findForRequests(alternate).orElseThrow();
        Instant reset = Instant.now().plus(Duration.ofHours(1)).truncatedTo(ChronoUnit.SECONDS);
        pauses.pause(scope, first.connectionId(), first.fencingToken().credentialGeneration(), reset);
        var ids = jdbc
                .queryForList("SELECT id FROM commit_identity_resolution WHERE commit_id = ?", Long.class, queued)
                .stream()
                .map(Objects::requireNonNull)
                .toList();
        resolutions.defer(
                ids,
                first.connectionId(),
                first.fencingToken().credentialGeneration(),
                reset,
                false,
                CommitIdentityResolutionJob.MAX_ATTEMPTS);
        if (rotateAlternate) {
            pauses.pause(
                    alternate,
                    second.connectionId(),
                    second.fencingToken().credentialGeneration(),
                    reset.plusSeconds(60));
            ConnectionFixtures.storeToken(
                    tokenReplacement, connectionRows, alternate, IntegrationKind.GITHUB, "healthy-replacement");
        }
        var right = user("right");
        provider = question -> new Answer.Account(id(right), right.getNativeId());

        run(50);

        assertThat(askedConnections)
                .containsExactly(sourceConnections.findForRequests(alternate).orElseThrow());
        assertThat(authorOf(queued)).isEqualTo(right.getId());
        assertThat(pauses.pausedUntil(
                        scope, first.connectionId(), first.fencingToken().credentialGeneration()))
                .contains(reset);
    }

    @Test
    void shouldKeepTheLastAttemptWhenAnAlternateCannotAnswerAnAlreadyDeferredEmail() throws Exception {
        var project = repository();
        var wrong = user("wrong");
        var right = user("right");
        long waiting = commit(project, wrong, null, EMAIL);
        seed();
        int lastAttempt = CommitIdentityResolutionJob.MAX_ATTEMPTS - 1;
        jdbc.update("UPDATE commit_identity_resolution SET attempts = ? WHERE commit_id = ?", lastAttempt, waiting);
        Instant reset = Instant.now().plus(Duration.ofHours(1)).truncatedTo(ChronoUnit.SECONDS);
        provider = question -> throttle(reset);
        run(50);

        long alternate = workspace();
        monitoredBy.put(project.getNativeId(), List.of(scope, alternate));
        var healthy = repository();
        long ready = commit(healthy, null, null, "ready@example.com");
        jdbc.update("""
                INSERT INTO commit_identity_resolution(repository_id, commit_id, source, state, attempts)
                VALUES (?, ?, 'AUTHOR', 'PENDING', 4)
                """, healthy.getId(), ready);
        monitoredBy.put(healthy.getNativeId(), List.of(alternate));
        provider =
                question -> question.email().equals(EMAIL) ? null : new Answer.Account(id(right), right.getNativeId());

        run(50);

        assertThat(jdbc.queryForMap(
                        "SELECT state, attempts, deferred_until FROM commit_identity_resolution WHERE commit_id = ?",
                        waiting))
                .containsEntry("state", "PENDING")
                .containsEntry("attempts", lastAttempt)
                .containsEntry("deferred_until", Timestamp.from(reset));
        assertThat(authorOf(ready)).isEqualTo(right.getId());
        var second = sourceConnections.findForRequests(alternate).orElseThrow();
        assertThat(askedConnections).hasSize(3).endsWith(second, second);

        var expired = Timestamp.from(Instant.EPOCH);
        jdbc.update("UPDATE provider_credential_pause SET paused_until = ? WHERE workspace_id = ?", expired, scope);
        jdbc.update("UPDATE commit_identity_resolution SET deferred_until = ? WHERE commit_id = ?", expired, waiting);
        provider = question -> new Answer.Account(id(right), right.getNativeId());

        run(50);

        assertThat(authorOf(waiting)).isEqualTo(right.getId());
    }

    @Test
    void shouldKeepPartialAnswersAndTryAnotherScopeWhenAReplacementIsPaused() throws Exception {
        var project = repository();
        String firstEmail = "partial@example.com";
        long first = commit(project, null, null, firstEmail);
        long second = commit(project, null, null, EMAIL);
        seed();
        long alternate = workspace();
        monitoredBy.put(project.getNativeId(), List.of(scope, alternate));
        var right = user("right");
        var account = new Answer.Account(id(right), right.getNativeId());
        var adapter = mock(CommitIdentityProvider.class);
        when(adapter.kind()).thenReturn(IntegrationKind.GITHUB);
        when(adapter.answer(any(), anyLong(), eq(scope), any(), any())).thenAnswer(call -> {
            ConnectionFixtures.storeToken(
                    tokenReplacement, connectionRows, scope, IntegrationKind.GITHUB, "paused-replacement");
            var replacement = sourceConnections.findForRequests(scope).orElseThrow();
            var generation = CredentialGeneration.of(replacement.fencingToken());
            Instant reset = Instant.now().plus(Duration.ofHours(1));
            pauses.pause(scope, generation.connectionId(), generation.generation(), reset);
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
                scopes,
                sourceConnections,
                meters);

        run(50);

        assertThat(authorOf(first)).isEqualTo(right.getId());
        assertThat(authorOf(second)).isEqualTo(right.getId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepAnswersAndAskAnotherScopeWhenTheCredentialIsLost(boolean alternateAnswers) throws Exception {
        var project = repository();
        String firstEmail = "partial@example.com";
        long first = commit(project, null, null, firstEmail);
        long second = commit(project, null, null, EMAIL);
        seed();
        int lastAttempt = CommitIdentityResolutionJob.MAX_ATTEMPTS - 1;
        jdbc.update("UPDATE commit_identity_resolution SET attempts = ? WHERE commit_id = ?", lastAttempt, second);
        long alternate = workspace();
        monitoredBy.put(project.getNativeId(), List.of(scope, alternate));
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
                scopes,
                sourceConnections,
                meters);

        run(50);

        assertThat(authorOf(first)).isEqualTo(right.getId());
        assertThat(authorOf(second)).isEqualTo(alternateAnswers ? right.getId() : null);
        assertThat(jdbc.queryForMap(
                        "SELECT state, attempts, deferred_until FROM commit_identity_resolution WHERE commit_id = ?",
                        second))
                .containsEntry("state", alternateAnswers ? "RESOLVED" : "PENDING")
                .containsEntry("attempts", alternateAnswers ? CommitIdentityResolutionJob.MAX_ATTEMPTS : lastAttempt)
                .containsEntry("deferred_until", null);
    }

    /** The first connection is lost at the provider, and nothing here knows it yet. */
    @Test
    void shouldGoOnWithTheNextRepositoryWhenOneConnectionIsLostAndTheOtherGivesNoAnswer() throws Exception {
        var unclear = repository();
        long stays = commit(unclear, null, null, EMAIL);
        var next = repository();
        long answered = commit(next, null, null, "next@example.com");
        seed();
        jdbc.update("UPDATE commit_identity_resolution SET attempts = 1 WHERE commit_id = ?", answered);
        long alternate = workspace();
        monitoredBy.put(unclear.getNativeId(), List.of(scope, alternate));
        monitoredBy.put(next.getNativeId(), List.of(alternate));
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
                scopes,
                sourceConnections,
                meters);

        run(50);

        assertThat(authorOf(answered)).isEqualTo(right.getId());
        assertThat(jdbc.queryForMap(
                        "SELECT state, attempts FROM commit_identity_resolution WHERE commit_id = ?", stays))
                .containsEntry("state", "PENDING")
                .containsEntry("attempts", 0);
    }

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
                scopes,
                sourceConnections,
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
                scopes,
                sourceConnections,
                meters);
        Instant reset = Instant.now().plus(Duration.ofHours(1));
        provider = question -> throttle(reset);
        run(50);
        long alternate = workspace();
        if (change == Change.ROTATED_CREDENTIAL) {
            ConnectionFixtures.storeToken(
                    tokenReplacement, connectionRows, scope, IntegrationKind.GITHUB, "new-test-token");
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
                    .isEqualTo(sourceConnections
                            .findForRequests(change == Change.NEW_MONITOR ? alternate : scope)
                            .orElseThrow());
        }
    }

    @Test
    void shouldSetAsideTheOtherRepositoriesOfAThrottledScopeWithoutAskingTheProvider() throws Exception {
        User wrong = user("wrong");
        String throttledEmail = "throttled@example.com";
        Repository first = repository();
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
        Repository sibling = repository();
        commit(sibling, wrong, null, EMAIL);
        seed();
        job = null;

        run(50);

        assertThat(asked)
                .as("one request for the whole credential, across servers")
                .containsExactly(throttledEmail);
        assertThat(jdbc.queryForList(
                        "SELECT deferred_until FROM commit_identity_resolution WHERE repository_id = ?",
                        Timestamp.class,
                        sibling.getId()))
                .singleElement()
                .satisfies(until -> assertThat(until.toInstant()).isEqualTo(reset));
        assertThat(attempts()).containsOnly(0);
    }

    @Test
    void shouldAnswerTheNextRepositoryWhenTheFirstOneAlwaysFails() throws Exception {
        User right = user("right");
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
        assertThat(jdbc.queryForList(
                        "SELECT state, attempts FROM commit_identity_resolution WHERE commit_id = ?", stuck))
                .as("an outage never uses up the last attempt")
                .isNotEmpty()
                .allSatisfy(row -> assertThat(row)
                        .containsEntry("state", "PENDING")
                        .containsEntry("attempts", CommitIdentityResolutionJob.MAX_ATTEMPTS - 1));
    }

    @Test
    void shouldPauseTheCredentialWhenAThrottledBatchAnsweredEveryEmail() throws Exception {
        User right = user("right");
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
        assertThat(jdbc.queryForList(
                        "SELECT state, attempts, deferred_until FROM commit_identity_resolution WHERE commit_id = ?",
                        waiting))
                .isNotEmpty()
                .allSatisfy(row -> assertThat(row)
                        .containsEntry("state", "PENDING")
                        .containsEntry("attempts", 0)
                        .containsEntry("deferred_until", Timestamp.from(reset)));
    }

    @Test
    void shouldChangeNothingWhenTheProviderGivesNoAnswerAndGiveUpAfterTheLastAttempt() throws Exception {
        User wrong = user("wrong");
        long commit = commit(repository(), wrong, null, EMAIL);
        seed();

        for (int attempt = 1; attempt < CommitIdentityResolutionJob.MAX_ATTEMPTS; attempt++) {
            run(50);
            assertThat(states()).containsOnly("PENDING");
        }
        run(50);

        assertThat(states()).containsOnly("UNANSWERED");
        assertThat(authorOf(commit)).isEqualTo(wrong.getId());
        assertThat(changedLinks()).isZero();
    }

    @Test
    void shouldKeepTheEmailWaitingWhenNoConnectionMonitorsTheRepository() throws Exception {
        User wrong = user("wrong");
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

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldResolveTheSameEmailWithANewTokenAfterTheProviderRefusedTheOldOne(boolean reported) throws Exception {
        User right = user("right");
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

        ConnectionFixtures.storeToken(
                tokenReplacement, connectionRows, scope, IntegrationKind.GITHUB, "new-test-token");
        provider = question -> new Answer.Account(id(right), right.getNativeId());
        run(50);

        assertThat(authorOf(commit)).isEqualTo(right.getId());
        assertThat(states()).containsOnly("RESOLVED");
    }

    @ParameterizedTest
    @EnumSource(
            value = ConnectionProblemType.class,
            names = {"CREDENTIAL_REFUSED", "PROVIDER_SUSPENDED"})
    void shouldAnswerForAnotherConnectionWhileOneCannotBeUsed(ConnectionProblemType problem) throws Exception {
        User right = user("right");
        Repository broken = repository();
        Repository healthy = repository();
        long waiting = commit(broken, null, null, "waiting@example.com");
        commit(broken, null, null, "also-waiting@example.com");
        long ready = commit(healthy, null, null, EMAIL);
        long other = workspace();
        monitoredBy.put(healthy.getNativeId(), List.of(other));
        seed();
        assertThat(resolutions.findPendingRepositories().getFirst().getRepositoryId())
                .as("the repository of the broken connection stands first in the queue")
                .isEqualTo(broken.getId());
        report(scope, problem);
        provider = question -> new Answer.Account(id(right), right.getNativeId());

        var restarted = new SimpleMeterRegistry();
        job(50, restarted);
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
                .containsExactly(sourceConnections.findForRequests(other).orElseThrow());
        assertThat(meters.get("commit.identity.pending").gauge().value()).isZero();
        assertThat(meters.get("commit.identity.waiting.for.connection").gauge().value())
                .isEqualTo(2);
    }

    @Test
    void shouldAskNothingMoreWithACredentialThatTheProviderJustRefused() throws Exception {
        User right = user("right");
        Repository healthy = repository();
        commit(repository(), null, null, "first@example.com");
        commit(repository(), null, null, "second@example.com");
        long ready = commit(healthy, null, null, EMAIL);
        long other = workspace();
        monitoredBy.put(healthy.getNativeId(), List.of(other));
        seed();
        provider = question ->
                question.email().equals(EMAIL) ? new Answer.Account(id(right), right.getNativeId()) : loseCredential();
        var refused = sourceConnections.findForRequests(scope).orElseThrow();
        var working = sourceConnections.findForRequests(other).orElseThrow();
        jdbc.update("""
                UPDATE commit_identity_resolution SET attempts = 1
                WHERE repository_id = ?
                """, healthy.getId());

        run(50);

        assertThat(askedConnections).containsExactly(refused, working);
        assertThat(authorOf(ready)).isEqualTo(right.getId());
        assertThat(states()).containsExactlyInAnyOrder("PENDING", "PENDING", "RESOLVED");
        assertThat(attempts()).containsExactlyInAnyOrder(0, 0, 2);
    }

    private void report(long workspaceId, ConnectionProblemType problem) {
        var connection =
                connections.findActive(workspaceId, IntegrationKind.GITHUB).orElseThrow();
        ConnectionFixtures.report(connection, problem, Instant.now());
        connectionRows.saveAndFlush(connection);
    }

    @Test
    void shouldAskOnceWhoWroteTheNewCommitsBehindTheEmailsThatWait() throws Exception {
        asksAboutNewAuthors = true;
        Repository repository = repository();
        long older = commit(repository, null, null, "older@example.com");
        seed();
        User author = user("author");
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

    @Test
    void shouldAskAgainForANewCommitOnlyWhenTheEmailHasAnAccount() throws Exception {
        asksAboutNewAuthors = true;
        Repository repository = repository();
        User author = user("author");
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
    @Test
    void shouldKeepAnUndoneLinkOnceTheOperatorEndedTheQuestion() throws Exception {
        asksAboutNewAuthors = true;
        Repository repository = repository();
        User wrong = user("wrong");
        long undone = commit(repository, null, null, EMAIL);
        List<String> asked = new ArrayList<>();
        provider = question -> {
            asked.add(question.email());
            return new Answer.Account(id(wrong), wrong.getNativeId());
        };
        run(50);
        assertThat(authorOf(undone)).isEqualTo(wrong.getId());

        assertThat(jdbc.update("""
                UPDATE commit_identity_resolution q SET state = 'NO_ACCOUNT', finished_at = now()
                  FROM git_commit asked, git_commit undone
                 WHERE undone.id = ? AND asked.id = q.commit_id
                   AND q.repository_id = undone.repository_id
                   AND q.source = 'AUTHOR' AND asked.author_email = undone.author_email
                """, undone)).isOne();
        jdbc.update("UPDATE git_commit SET author_id = NULL WHERE id = ? AND author_id = ?", undone, wrong.getId());
        long later = commit(repository, null, null, EMAIL);
        run(50);

        assertThat(asked).containsExactly(EMAIL);
        assertThat(authorOf(undone)).isNull();
        assertThat(authorOf(later)).isNull();
    }

    @Test
    void shouldQueueNoNewAuthorOfARepositoryThatNoConnectionReads() throws Exception {
        asksAboutNewAuthors = true;
        monitoredByDefault = List.of();
        commit(repository(), null, null, EMAIL);

        run(50);

        assertThat(states()).isEmpty();
    }

    /** GitHub's own enrichment asks about the emails of new commits. */
    @Test
    void shouldQueueNoNewAuthorOfAProviderWhoseSyncAsksItself() throws Exception {
        commit(repository(), null, null, EMAIL);

        run(50);

        assertThat(states()).isEmpty();
    }

    @Test
    void shouldRemoveAnErasedPersonsEmailFromANewCommitOfAKnownEmail() throws Exception {
        asksAboutNewAuthors = true;
        Repository repository = repository();
        User author = user("author");
        commit(repository, null, null, EMAIL);
        provider = question -> new Answer.Account(id(author), author.getNativeId());
        run(50);
        long later = commit(repository, null, null, EMAIL);
        provider = question -> new Answer.Erased();

        run(50);

        assertThat(jdbc.queryForMap("SELECT author_email, message, author_erased FROM git_commit WHERE id = ?", later))
                .containsEntry("author_email", null)
                .containsEntry("message", "")
                .containsEntry("author_erased", true);
    }

    /** The person can close their account at the provider after the erasure. */
    @Test
    void shouldRemoveAnErasedPersonsEmailFromANewCommitWhenTheProviderNamesNoAccountAnyMore() throws Exception {
        asksAboutNewAuthors = true;
        Repository repository = repository();
        commit(repository, null, null, EMAIL);
        provider = question -> new Answer.Erased();
        run(50);
        long later = commit(repository, null, null, EMAIL);
        long other = commit(repository, null, null, "other@example.com");
        provider = question -> new Answer.NoAccount();

        run(50);

        assertThat(jdbc.queryForMap("SELECT author_email, message, author_erased FROM git_commit WHERE id = ?", later))
                .containsEntry("author_email", null)
                .containsEntry("message", "")
                .containsEntry("author_erased", true);
        assertThat(jdbc.queryForObject("SELECT author_email FROM git_commit WHERE id = ?", String.class, other))
                .isEqualTo("other@example.com");
    }

    @Test
    void shouldEndTheQuestionWhenErasureRemovedTheEmail() throws Exception {
        long commit = commit(repository(), null, null, EMAIL);
        seed();
        jdbc.update("UPDATE git_commit SET author_email = NULL, committer_email = NULL WHERE id = ?", commit);

        run(50);

        assertThat(states()).containsOnly("RESOLVED");
        assertThat(meters.counter("commit.identity.resolutions", "outcome", "erased")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void shouldResumeWithTheNextEmailAfterEachRun() throws Exception {
        User right = user("right");
        Repository repository = repository();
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

    @Test
    void shouldDeleteARecordAfterItsRetentionWithoutTheCorrectionJob() throws Exception {
        User right = user("right");
        commit(repository(), null, null, EMAIL);
        seed();
        provider = question -> new Answer.Account(id(right), right.getNativeId());
        run(50);
        assertThat(changedLinks()).isPositive();
        jdbc.update(
                "UPDATE commit_identity_change SET changed_at = ?" + ofThisTestsLinks(),
                Timestamp.from(Instant.now()
                        .minus(CommitIdentityChangeRetentionJob.RETENTION)
                        .minus(Duration.ofHours(1))));

        new CommitIdentityChangeRetentionJob(changes, Clock.systemUTC()).deleteExpired();

        assertThat(changedLinks()).isZero();
    }

    @Test
    void shouldNotBlockTheDeleteOfAQueuedContributorOrRepository() throws Exception {
        Repository repository = repository();
        long commit = commit(repository, null, null, EMAIL);
        long contributor = contributor(commit, null, "coauthor@example.com");
        seed();

        jdbc.update("DELETE FROM commit_contributor WHERE id = ?", contributor);
        assertThat(states()).hasSize(1);
        jdbc.update("DELETE FROM repository WHERE id = ?", repository.getId());

        assertThat(states()).isEmpty();
    }

    @Test
    void shouldSeedOneRowForEachEmailOnGitHubOnly() throws Exception {
        Repository repository = repository();
        long older = commit(repository, null, null, EMAIL);
        long newer = commit(repository, null, null, EMAIL);
        contributor(older, null, "coauthor@example.com");
        IdentityProvider gitlab = provider(IdentityProviderType.GITLAB, "https://gitlab.com");
        commit(repository(gitlab), null, null, "gitlab@example.com");

        seed();

        assertThat(jdbc.queryForList(
                        "SELECT commit_id FROM commit_identity_resolution" + ofThisTest()
                                + " AND source <> 'CONTRIBUTOR'",
                        Long.class))
                .containsOnly(newer);
        assertThat(jdbc.queryForList(
                        "SELECT commit_id FROM commit_identity_resolution" + ofThisTest()
                                + " AND source = 'CONTRIBUTOR'",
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
                scopes,
                sourceConnections,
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
        jdbc.update("UPDATE provider_credential_pause SET paused_until = ? WHERE workspace_id = ?", expired, scope);
        jdbc.update(
                "UPDATE commit_identity_resolution SET deferred_until = ?" + ofThisTest() + " AND deferred_until > ?",
                expired,
                expired);
        job = null;
    }

    private final class TableProvider implements CommitIdentityProvider {
        @Override
        public IntegrationKind kind() {
            return IntegrationKind.GITHUB;
        }

        @Override
        public boolean asksAboutNewAuthors() {
            return asksAboutNewAuthors;
        }

        @Override
        public Batch answer(
                String nameWithOwner,
                long providerId,
                long scopeId,
                SourceConnection connection,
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

    /** Queues one row for each email of each GitHub repository of this test, with its newest commit as the representative. */
    private void seed() {
        jdbc.update("""
                INSERT INTO commit_identity_resolution (repository_id, commit_id, contributor_id, source, state, attempts)
                SELECT DISTINCT ON (e.repository_id, e.email)
                       e.repository_id, e.commit_id, e.contributor_id, e.source, 'PENDING', 0
                FROM (
                  SELECT gc.repository_id, gc.author_email AS email, gc.id AS commit_id,
                         CAST(NULL AS bigint) AS contributor_id, 'AUTHOR' AS source
                  FROM git_commit gc
                  UNION ALL
                  SELECT gc.repository_id, gc.committer_email, gc.id, NULL, 'COMMITTER'
                  FROM git_commit gc
                  UNION ALL
                  SELECT gc.repository_id, cc.email, gc.id, cc.id, 'CONTRIBUTOR'
                  FROM commit_contributor cc JOIN git_commit gc ON gc.id = cc.commit_id
                ) e
                JOIN repository r ON r.id = e.repository_id
                JOIN identity_provider p ON p.id = r.provider_id
                WHERE p.type = 'GITHUB' AND e.email <> '' AND r.id IN %s
                ORDER BY e.repository_id, e.email, e.commit_id DESC
                """.formatted(ownRepositoryIds()));
    }

    private String ownRepositoryIds() {
        return ownRepositories.stream().map(String::valueOf).collect(Collectors.joining(", ", "(", ")"));
    }

    /** The rows of the queue that belong to this test. */
    private String ofThisTest() {
        return " WHERE repository_id IN " + ownRepositoryIds();
    }

    /** The recorded changes of the links in the repositories of this test. */
    private String ofThisTestsLinks() {
        return """
                 WHERE (target <> 'commit_contributor.user_id'
                    AND row_id IN (SELECT id FROM git_commit WHERE repository_id IN %1$s))
                    OR (target = 'commit_contributor.user_id'
                    AND row_id IN (SELECT person.id FROM commit_contributor person
                                   JOIN git_commit work ON work.id = person.commit_id WHERE work.repository_id IN %1$s))
                """.formatted(ownRepositoryIds());
    }

    private long changedLinks() {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM commit_identity_change" + ofThisTestsLinks(), Long.class));
    }

    private List<@Nullable String> states() {
        return jdbc.queryForList("SELECT state FROM commit_identity_resolution" + ofThisTest(), String.class);
    }

    private List<@Nullable Integer> attempts() {
        return jdbc.queryForList("SELECT attempts FROM commit_identity_resolution" + ofThisTest(), Integer.class);
    }

    private @Nullable Long authorOf(long commit) {
        return jdbc.queryForObject("SELECT author_id FROM git_commit WHERE id = ?", Long.class, commit);
    }

    private @Nullable Long committerOf(long commit) {
        return jdbc.queryForObject("SELECT committer_id FROM git_commit WHERE id = ?", Long.class, commit);
    }

    private @Nullable Long contributorUser(long contributor) {
        return jdbc.queryForObject("SELECT user_id FROM commit_contributor WHERE id = ?", Long.class, contributor);
    }

    private static long id(User user) {
        return Objects.requireNonNull(user.getId());
    }

    private IdentityProvider provider(IdentityProviderType type, String serverUrl) {
        return IdentityProviderFixtures.provider(providers, type, serverUrl);
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
    }

    private User user(String role) {
        String login = Unique.name(role);
        var user = new User();
        user.setNativeId(nativeId());
        user.setLogin(login);
        user.setName(login);
        user.setAvatarUrl("https://example.com/" + login + ".png");
        user.setHtmlUrl("https://example.com/" + login);
        user.setType(User.Type.USER);
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        user.setProviderId(Objects.requireNonNull(github.getId()));
        return users.save(user);
    }

    private Repository repository() {
        return repository(github);
    }

    private void connectGitLab() {
        var workspace = workspaces.findById(scope).orElseThrow();
        var original = connections.findActive(scope, IntegrationKind.GITHUB).orElseThrow();
        ConnectionFixtures.end(connectionLifecycle, original);
        connect(workspace, IntegrationKind.GITLAB, new GitLabConfig(gitLabServer, Unique.id(), null), "old-test-token");
    }

    private Repository repository(IdentityProvider provider) {
        String name = "identity-" + UUID.randomUUID();
        var created = new Repository();
        created.setNativeId(nativeId());
        created.setName(name);
        created.setNameWithOwner("identity/" + name);
        created.setHtmlUrl("https://example.com/identity/" + name);
        created.setVisibility(Repository.Visibility.PRIVATE);
        created.setProviderId(Objects.requireNonNull(provider.getId()));
        var saved = repositories.save(created);
        ownRepositories.add(Objects.requireNonNull(saved.getId()));
        return saved;
    }

    private long commit(Repository repository, @Nullable User author, @Nullable User committer, String email) {
        String sha = UUID.randomUUID().toString().replace("-", "") + "00000000";
        Instant now = Instant.now();
        commits.upsertCommit(
                sha,
                "Work",
                null,
                repository.getHtmlUrl() + "/commit/" + sha,
                now,
                now,
                0,
                0,
                0,
                now,
                repository.getId(),
                author == null ? null : author.getId(),
                committer == null ? null : committer.getId(),
                email,
                email,
                null,
                false);
        return Objects.requireNonNull(commits.findByShaAndRepositoryId(sha, repository.getId())
                .orElseThrow()
                .getId());
    }

    private long contributor(long commit, @Nullable User user, String email) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO commit_contributor (commit_id, user_id, role, name, email, ordinal)"
                        + " VALUES (?, ?, 'CO_AUTHOR', 'A', ?, 1) RETURNING id",
                Long.class,
                commit,
                user == null ? null : user.getId(),
                email));
    }
}
