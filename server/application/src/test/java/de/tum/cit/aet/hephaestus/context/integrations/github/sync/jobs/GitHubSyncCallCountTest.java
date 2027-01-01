package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubTimelineRecorder;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlTestMapper;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssuePages;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssueSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.InetAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import mockwebserver3.SocketEffect;
import okio.ByteString;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * How many calls a sync of 60 issues costs, against a stand-in GitHub that keeps a budget and remembers each wait that
 * it asked for. The numbers are the ceiling for each change of the client: not more calls, none before the deadline,
 * and one refusal for each limit.
 */
class GitHubSyncCallCountTest extends BaseUnitTest {

    private static final int ISSUES = 60;

    private static final int PAGE = 25;

    /** One count of the changed issues, then the pages. */
    private static final int CALLS = 4;

    /** For the test that lets a read run out of time. */
    private static final Duration SHORT_TIMEOUT = Duration.ofSeconds(2);

    private final GitHub github = new GitHub();
    private final MeterRegistry metrics = new SimpleMeterRegistry();
    private final MockWebServer server = new MockWebServer();
    private final List<Integer> stored = new ArrayList<>();
    private ConnectionFencingToken connection = new ConnectionFencingToken(1L, IntegrationKind.GITHUB, 0L, 0L);
    private ConnectionFencingToken nextConnection = connection;
    private int changeAfterCall;
    private Instant syncStartedAt = Instant.MAX;
    // Long, because the first call of a test run also loads the client. No answer may run out of this time.
    private Duration timeout = Duration.ofSeconds(30);

    @BeforeEach
    void start() throws Exception {
        server.setDispatcher(github);
        server.start(InetAddress.getLoopbackAddress(), 0);
    }

    @AfterEach
    void stop() {
        server.close();
    }

    @Test
    void shouldAskOnceForEachPageWhenTheBudgetIsEnough() {
        assertThat(sync()).isEqualTo(SyncResult.Status.COMPLETED);

        assertEveryIssueStoredOnce();
        assertThat(github.askedAt).hasSize(CALLS);
        assertThat(github.refusals).isZero();
    }

    @Test
    void shouldStoreAnIssueWithAnUnreadableAssigneeAndReadTheNextPage() {
        github.partialAtCall = 2;

        assertThat(sync()).isEqualTo(SyncResult.Status.COMPLETED);

        assertEveryIssueStoredOnce();
        assertThat(github.askedAt).hasSize(CALLS);
        assertThat(metrics.counter("github.sync.errors.total", "category", "forbidden")
                        .count())
                .isZero();
    }

    @Test
    void shouldWaitForTheNewBudgetBeforeItIsSpent() {
        github.remaining = 101;
        Instant reset = github.resetIn(Duration.ofSeconds(2));

        assertThat(sync()).isEqualTo(SyncResult.Status.COMPLETED);

        assertEveryIssueStoredOnce();
        assertThat(github.askedAt).hasSize(CALLS);
        assertThat(github.refusals).isZero();
        // The first page leaves 99 points.
        assertThat(github.askedAt.get(2)).isAfterOrEqualTo(reset);
    }

    @ParameterizedTest
    @EnumSource
    void shouldRepeatOnlyTheRefusedPageAfterTheDeadline(Limit limit) {
        github.limitAtCall = 3;
        github.limit = limit;

        assertThat(sync()).isEqualTo(SyncResult.Status.COMPLETED);

        assertEveryIssueStoredOnce();
        assertThat(github.askedAt).hasSize(CALLS + 1);
        assertThat(github.refusals).isEqualTo(1);
        assertThat(github.callsBeforeTheDeadline).isZero();
        // The page waits and then succeeds, so no caller sees this limit.
        assertThat(metrics.counter("github.limits.received").count()).isEqualTo(1);
    }

    @Test
    // Without a timeout the sync waits for this answer without end.
    @Timeout(10)
    void shouldGiveUpAReadWithoutAnAnswerAtItsTimeoutAndSendItOnce() {
        timeout = SHORT_TIMEOUT;
        github.silentAtCall = 1;

        assertThat(sync()).isEqualTo(SyncResult.Status.COMPLETED);

        assertEveryIssueStoredOnce();
        assertThat(github.askedAt).hasSize(CALLS);
        // The next call leaves only after the client gave up the first one. The time of a call starts before GitHub
        // receives it, so this counts from the start of the sync. The client counts in whole milliseconds.
        assertThat(github.askedAt.get(1))
                .isAfterOrEqualTo(syncStartedAt.plus(SHORT_TIMEOUT).minusMillis(10))
                // A slow first connection only makes this gap shorter.
                .isBefore(github.askedAt.get(0).plus(SHORT_TIMEOUT.multipliedBy(2)));
    }

    @Test
    void shouldReadAPageAgainWhenItsBodyBreaksOff() {
        github.brokenAtCall = 2;

        assertThat(sync()).isEqualTo(SyncResult.Status.COMPLETED);

        assertEveryIssueStoredOnce();
        assertThat(github.askedAt).hasSize(CALLS + 1);
    }

    @Test
    void shouldSendAPageThreeTimesAtMostWhenGitHubIsDown() {
        github.downFromCall = 3;

        assertThat(sync()).isEqualTo(SyncResult.Status.ABORTED_ERROR);

        assertThat(stored).hasSize(PAGE);
        assertThat(github.askedAt).hasSize(2 + 3);
        assertThat(metrics.counter("github.sync.errors.total", "category", "unavailable")
                        .count())
                .isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRenewBeforeTheFirstIssuePageOrItsRetry(boolean retry) {
        nextConnection = new ConnectionFencingToken(1L, IntegrationKind.GITHUB, 0L, 1L);
        changeAfterCall = retry ? 2 : 1;
        if (retry) github.retryAtCall = 2;

        assertThat(sync()).isEqualTo(SyncResult.Status.COMPLETED);

        assertEveryIssueStoredOnce();
        assertThat(github.askedAt).hasSize(retry ? CALLS + 1 : CALLS);
    }

    @Test
    void shouldAskForNoIssuePageAfterAReconnectDuringTheCount() {
        nextConnection = new ConnectionFencingToken(1L, IntegrationKind.GITHUB, 1L, 1L);
        changeAfterCall = 1;

        assertThatThrownBy(this::sync).isInstanceOf(ConnectionEndedException.class);

        assertThat(stored).isEmpty();
        assertThat(github.askedAt).hasSize(1);
    }

    @Test
    void shouldGoOnAfterTheFirstPageWithARenewedToken() {
        nextConnection = new ConnectionFencingToken(1L, IntegrationKind.GITHUB, 0L, 1L);

        assertThat(sync()).isEqualTo(SyncResult.Status.COMPLETED);

        assertEveryIssueStoredOnce();
        assertThat(github.askedAt).hasSize(CALLS);
    }

    @Test
    void shouldAskForNoSecondPageAfterAReconnect() {
        nextConnection = new ConnectionFencingToken(1L, IntegrationKind.GITHUB, 1L, 1L);

        assertThatThrownBy(this::sync).isInstanceOf(ConnectionEndedException.class);

        assertThat(stored)
                .containsExactlyElementsOf(
                        IntStream.rangeClosed(1, PAGE).boxed().toList());
        assertThat(github.askedAt).hasSize(2);
    }

    private void assertEveryIssueStoredOnce() {
        assertThat(stored)
                .containsExactlyElementsOf(
                        IntStream.rangeClosed(1, ISSUES).boxed().toList());
    }

    /** The issue sync with the client as the application builds it. Only the address of GitHub differs. */
    private SyncResult.Status sync() {
        var repository = new Repository();
        repository.setId(21L);
        repository.setNameWithOwner("example/repository");
        var repositories = mock(RepositoryRepository.class);
        when(repositories.findById(21L)).thenReturn(Optional.of(repository));
        lenient().when(repositories.findByIdWithOrganization(21L)).thenReturn(Optional.of(repository));
        var issues = mock(GitHubIssueProcessor.class);
        lenient().when(issues.process(any(), any())).thenAnswer(call -> {
            stored.add(call.<GitHubIssueDTO>getArgument(0).number());
            if (changeAfterCall == 0 && stored.size() == PAGE) connection = nextConnection;
            return null;
        });
        var manager = mock(PlatformTransactionManager.class);
        lenient().when(manager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        var classifier = new GitHubExceptionClassifier(metrics);
        var clients = mock(GitHubGraphQlClientProvider.class);
        var service = new GitHubIssueSyncService(
                repositories,
                reads(),
                new GitHubIssuePages(
                        issues, mock(GitHubTimelineRecorder.class), mock(GitHubIssueCommentProcessor.class)),
                mock(GitHubIssueCommentSyncService.class),
                SourceWritesFixture.over(new TransactionTemplate(manager), () -> connection),
                new GitHubSyncProperties(timeout, timeout, timeout, Duration.ZERO, Duration.ofMinutes(5), 10),
                new SyncSchedulerProperties(7, "0 0 3 * * *", 15, null, null),
                classifier,
                new GitHubGraphQlSyncCoordinator(clients, classifier));

        syncStartedAt = Instant.now();
        return service.syncForRepository(42L, 21L, null, null).result().status();
    }

    private GitHubReads reads() {
        var address = URI.create("http://127.0.0.1:" + server.getPort() + "/graphql");
        ExchangeFilterFunction http = (request, next) ->
                next.exchange(ClientRequest.from(request).url(address).build());
        var rows = new ConnectedWorkspaces();
        rows.connect(
                42L,
                () -> new ConnectedWorkspaces.Row(
                        connection, new GitHubPatConfig(null), new BearerToken("fixture", null)));
        var model = new GitHubGraphQlConfig(GitHubGraphQlTestMapper.create());
        var transport = GitHubCallsFixture.content(http, rows, model, metrics, Clock.systemUTC(), timeout);
        GitHubContent content = (grant, document, arguments, waiter) -> {
            var answer = transport.read(grant, document, arguments, waiter);
            if (changeAfterCall > 0 && github.askedAt.size() == changeAfterCall) connection = nextConnection;
            return answer;
        };
        var sources = mock(RepositorySources.class);
        var identity = new Connection(42L, 1L, IntegrationKind.GITHUB.path(), null);
        when(sources.requestGrant(42L)).thenReturn(Optional.of(new Connection.Grant(identity, 0L, 0L)));
        lenient().when(sources.renewed(any())).thenAnswer(call -> {
            Connection.Grant start = call.getArgument(0);
            if (connection.lifecycleGeneration() != start.lifecycleGeneration()
                    || connection.credentialGeneration() <= start.credentialGeneration()) return Optional.empty();
            return Optional.of(new Connection.Grant(
                    identity, connection.lifecycleGeneration(), connection.credentialGeneration()));
        });
        return new GitHubReads(sources, content, model, mock(GitHubGraphQlSyncCoordinator.class));
    }

    /** The two ways in which GitHub refuses a GraphQL call for a limit. */
    enum Limit {
        PRIMARY,
        SECONDARY
    }

    private static final class GitHub extends Dispatcher {
        private static final JsonMapper JSON = JsonMapper.builder().build();
        private static final int BUDGET = 5000;

        final List<Instant> askedAt = new ArrayList<>();
        int remaining = BUDGET;
        int refusals;
        int callsBeforeTheDeadline;
        int limitAtCall;
        int partialAtCall;
        int retryAtCall;
        int silentAtCall;
        int brokenAtCall;
        int downFromCall = Integer.MAX_VALUE;
        Limit limit = Limit.PRIMARY;
        private Instant reset = Instant.now().plus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        private @Nullable Instant deadline;

        /** GitHub names its reset in whole seconds. */
        Instant resetIn(Duration wait) {
            reset = Instant.now().plus(wait).truncatedTo(ChronoUnit.SECONDS).plusSeconds(1);
            return reset;
        }

        @Override
        public synchronized MockResponse dispatch(RecordedRequest request) {
            Instant now = Instant.now();
            askedAt.add(now);
            if (deadline != null && now.isBefore(deadline)) {
                callsBeforeTheDeadline++;
                return refuse(now);
            }
            if (!now.isBefore(reset)) {
                remaining = BUDGET;
                reset = now.plus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
            }
            if (askedAt.size() == silentAtCall) {
                return new MockResponse.Builder()
                        .onResponseStart(SocketEffect.Stall.INSTANCE)
                        .build();
            }
            if (askedAt.size() == limitAtCall) return refuse(now);
            if (askedAt.size() == retryAtCall) return answer("""
                    {"errors":[{"type":"INTERNAL_ERROR","message":"Unavailable"}],"data":null}
                    """);
            if (askedAt.size() >= downFromCall) {
                return new MockResponse.Builder().code(502).build();
            }
            remaining--;
            var data = issues(body(request));
            if (askedAt.size() == partialAtCall) {
                data = """
                        {"errors":[{"type":"FORBIDDEN","message":"Unavailable",
                        "path":["repository","issues","nodes",0,"assignees"]}],
                        """ + data.stripLeading().substring(1);
            }
            var answer = answer(data);
            return askedAt.size() == brokenAtCall
                    ? answer.newBuilder()
                            .onResponseBody(new SocketEffect.CloseSocket())
                            .build()
                    : answer;
        }

        private MockResponse refuse(Instant now) {
            refusals++;
            if (limit == Limit.SECONDARY) {
                deadline = now.plusSeconds(2);
                return new MockResponse.Builder()
                        .code(403)
                        .addHeader("Content-Type", "application/json")
                        .addHeader("Retry-After", "2")
                        .body("{\"message\":\"You have exceeded a secondary rate limit.\"}")
                        .build();
            }
            remaining = 0;
            deadline = resetIn(Duration.ofSeconds(1));
            return answer("{\"errors\":[{\"type\":\"RATE_LIMITED\",\"message\":\"API rate limit exceeded\"}]}");
        }

        private MockResponse answer(String body) {
            return new MockResponse.Builder()
                    .addHeader("Content-Type", "application/json")
                    .addHeader("X-RateLimit-Limit", Integer.toString(BUDGET))
                    .addHeader("X-RateLimit-Remaining", Integer.toString(remaining))
                    .addHeader("X-RateLimit-Used", Integer.toString(BUDGET - remaining))
                    .addHeader("X-RateLimit-Reset", Long.toString(reset.getEpochSecond()))
                    .addHeader("X-RateLimit-Resource", "graphql")
                    .body(body)
                    .build();
        }

        private static JsonNode body(RecordedRequest request) {
            ByteString body = request.getBody();
            assertThat(body).isNotNull();
            return JSON.readTree(body.utf8());
        }

        private String issues(JsonNode request) {
            JsonNode variables = request.path("variables");
            int first = variables.path("first").asInt(0);
            int start = variables.path("after").isString()
                    ? Integer.parseInt(variables.path("after").asString())
                    : 0;
            int end = Math.min(ISSUES, start + first);
            String nodes = IntStream.rangeClosed(start + 1, end)
                    .mapToObj("""
                            {"__typename":"Issue","id":"I_%1$d","fullDatabaseId":"%1$d","number":%1$d,"title":"Issue",
                            "body":"","state":"OPEN","url":"https://github.com/example/repository/issues/%1$d",
                            "createdAt":"2026-01-01T00:00:00Z","updatedAt":"2026-01-01T00:00:00Z"}
                            """::formatted)
                    .collect(Collectors.joining(","));
            return """
                    {"data":{"rateLimit":{"cost":1,"limit":%d,"remaining":%d,"resetAt":"%s"},
                    "repository":{"issues":{"totalCount":%d,"pageInfo":{"hasNextPage":%b,"endCursor":"%d"},
                    "nodes":[%s]}}}}
                    """.formatted(BUDGET, remaining, reset, ISSUES, end < ISSUES, end, nodes);
        }
    }
}
