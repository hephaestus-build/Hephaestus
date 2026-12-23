package de.tum.cit.aet.hephaestus.work.scm.gitlab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.platform.security.ScmEgressProperties;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.scm.common.ProviderGraphQlClientFactory;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabRateLimitTracker;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService.ServerAccess;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabGraphQlConfig;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.credentials.GitLabCredentialHealthFilter;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issuedependency.GitLabIssueDependencySyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.label.GitLabLabelProcessor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.label.GitLabLabelSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.workspaces.scm.gitlab.common.GitLabProperties;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import mockwebserver3.SocketEffect;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.reactive.function.client.WebClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * How many requests one sync of a project sends when GitLab has enough budget, little budget, or a limit in the middle.
 * The sync reads {@value #LABEL_PAGES} pages of labels by GraphQL and the links of {@value #ISSUES} issues by REST with
 * one token, from a GitLab that counts both together and sends its real headers. A change of the client may lower these
 * numbers and must not raise them.
 */
class GitLabSyncCallCountTest extends BaseUnitTest {

    private static final long WORKSPACE = 1L;
    private static final int LABEL_PAGES = 8;
    private static final int ISSUES = 10;

    @Mock
    private GitLabTokenService tokens;

    @Mock
    private GitLabLabelProcessor labels;

    @Mock
    private LabelRepository labelRepository;

    @Mock
    private IssueRepository issueRepository;

    @Mock
    private RepositoryRepository repositories;

    @Mock
    private GitLabProjectAdmission admission;

    private final Repository project = TestEntities.repository(5L, "acme/widgets");
    private final MockWebServer server = new MockWebServer();
    private final MeterRegistry meters = new SimpleMeterRegistry();

    @BeforeEach
    void setUp() throws IOException {
        server.start();
        project.setNativeId(4242L);
        GitLabAdmissionTestFixtures.permit(admission, WORKSPACE, project, 7L);
        lenient().when(tokens.access(WORKSPACE)).thenReturn(new ServerAccess(origin(), "synthetic-token"));
        lenient().when(labels.process(any(), any(), any(), any())).thenReturn(new Label());
        lenient().when(issueRepository.findAllIssuesByRepositoryId(5L)).thenReturn(issues());
        lenient().when(issueRepository.findByIdWithBlockedBy(anyLong())).thenReturn(Optional.empty());
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    @Test
    void shouldAskOnceForEachPageWhenTheBudgetIsEnough() {
        var gitlab = new CountingGitLab(2000);

        var results = sync(gitlab, Duration.ofSeconds(30));

        assertThat(gitlab.counts()).isEqualTo(new Counts(LABEL_PAGES + ISSUES, 0, 0));
        assertThat(results).containsExactly(SyncResult.completed(LABEL_PAGES), SyncResult.completed(0));
    }

    @Test
    void shouldWaitForTheNextWindowWhenTheBudgetIsLittle() {
        var gitlab = new CountingGitLab(10);

        var results = sync(gitlab, Duration.ofSeconds(30));

        // The labels wait before the budget is spent. REST reads no budget, so its last two requests are refused.
        assertThat(gitlab.counts()).isEqualTo(new Counts(LABEL_PAGES + ISSUES, 2, 1));
        assertThat(results).containsExactly(SyncResult.completed(LABEL_PAGES), SyncResult.completedWithWarnings(0));
    }

    @Test
    void shouldRepeatThePageOnceAfterALimitInGraphQl() {
        var gitlab = new CountingGitLab(2000);
        gitlab.limitAt = 4;

        var results = sync(gitlab, Duration.ofSeconds(30));

        assertThat(gitlab.counts()).isEqualTo(new Counts(LABEL_PAGES + 1 + ISSUES, 1, 1));
        assertThat(meters.counter("gitlab.sync.errors.total", "category", "rate_limited")
                        .count())
                .as("the page waits and succeeds, and the limit still counts")
                .isEqualTo(1);
        assertThat(results).containsExactly(SyncResult.completed(LABEL_PAGES), SyncResult.completed(0));
    }

    @Test
    void shouldSendNoMoreThanOneRequestForEachIssueAfterALimitInRest() {
        var gitlab = new CountingGitLab(2000);
        gitlab.limitAt = LABEL_PAGES + 4;

        var results = sync(gitlab, Duration.ofSeconds(30));

        // REST does not stop at a limit: GitLab refuses the fourth issue and each one after it.
        assertThat(gitlab.counts()).isEqualTo(new Counts(LABEL_PAGES + ISSUES, ISSUES - 3, 0));
        assertThat(results).containsExactly(SyncResult.completed(LABEL_PAGES), SyncResult.completedWithWarnings(0));
    }

    @Test
    void shouldEndAtTheTimeoutOfTheReadWhenGitLabNeverAnswers() {
        var gitlab = new CountingGitLab(2000);
        gitlab.silentAt = 4;
        server.setDispatcher(gitlab);
        var timeout = Duration.ofSeconds(1);
        var began = Instant.now();

        var result = labelSync(new GitLabRateLimitTracker(meters), timeout).syncLabelsForRepository(WORKSPACE, project);

        assertThat(gitlab.counts()).as("the page is not asked again").isEqualTo(new Counts(4, 0, 0));
        assertThat(result).isEqualTo(SyncResult.abortedError(3));
        assertThat(Duration.between(began, Instant.now()))
                .as("one timeout, not one for each attempt")
                .isBetween(timeout, timeout.multipliedBy(3));
    }

    private List<SyncResult> sync(CountingGitLab gitlab, Duration timeout) {
        server.setDispatcher(gitlab);
        var tracker = new GitLabRateLimitTracker(meters);
        var links = new GitLabIssueDependencySyncService(
                issueRepository, repositories, tokens, tracker, WebClient::builder, admission);
        return List.of(
                labelSync(tracker, timeout).syncLabelsForRepository(WORKSPACE, project),
                links.syncDependenciesForRepository(WORKSPACE, project));
    }

    private GitLabLabelSyncService labelSync(GitLabRateLimitTracker tracker, Duration timeout) {
        var environment = new MockEnvironment().withProperty("hephaestus.e2e.scm-origin", origin());
        environment.setActiveProfiles("e2e");
        var config = new GitLabGraphQlConfig(
                tracker,
                new ScmServerEndpointPolicy(environment, WebClient.builder(), new ScmEgressProperties(List.of())),
                Clock.systemUTC(),
                meters);
        var factory = new ProviderGraphQlClientFactory();
        var health = new GitLabCredentialHealthFilter(
                new StaticListableBeanFactory().getBeanProvider(ConnectionProblemRecorder.class));
        var clients = new GitLabGraphQlClientProvider(
                config.gitLabGraphQlClient(
                        config.gitLabGraphQlWebClient(JsonMapper.builder().build(), WebClient.builder()), factory),
                tokens,
                tracker,
                factory,
                health);
        return new GitLabLabelSyncService(
                clients,
                new GitLabGraphQlResponseHandler(new GitLabExceptionClassifier(meters)),
                labels,
                labelRepository,
                new GitLabProperties(origin(), timeout, timeout, Duration.ZERO),
                admission);
    }

    private String origin() {
        return "http://127.0.0.1:" + server.getPort();
    }

    private List<Issue> issues() {
        return IntStream.rangeClosed(1, ISSUES)
                .mapToObj(number -> {
                    var issue = new Issue();
                    issue.setId(1000L + number);
                    issue.setNumber(number);
                    issue.setRepository(project);
                    return issue;
                })
                .toList();
    }

    /** @param waits how often the sync sat out a window before it went on */
    private record Counts(int requests, int refusals, int waits) {}

    /**
     * A GitLab that allows {@code limit} requests in one minute, for GraphQL and REST together. A window that is nearly
     * spent ends within three seconds, so that a test does not wait a minute.
     */
    private static final class CountingGitLab extends Dispatcher {
        private static final Pattern CURSOR = Pattern.compile("\"after\":\"([0-9]+)\"");
        private static final int NEARLY_SPENT = 5;

        private final int limit;
        /** The number of the request before which another client spends the rest of the window. */
        private int limitAt = Integer.MAX_VALUE;

        private int silentAt = Integer.MAX_VALUE;

        private int requests;
        private int refusals;
        private int windows;
        private int used;
        private @Nullable Instant reset;

        CountingGitLab(int limit) {
            this.limit = limit;
        }

        synchronized Counts counts() {
            return new Counts(requests, refusals, windows - 1);
        }

        @Override
        public synchronized MockResponse dispatch(RecordedRequest request) {
            requests++;
            var now = Instant.now();
            // The header names full seconds, so the window ends a little before the second that it names.
            if (reset == null || !now.isBefore(reset.minusMillis(100))) {
                windows++;
                used = 0;
                reset = now.plusSeconds(60).truncatedTo(ChronoUnit.SECONDS);
            }
            if (requests == silentAt) {
                return new MockResponse.Builder()
                        .onResponseStart(SocketEffect.Stall.INSTANCE)
                        .build();
            }
            if (requests == limitAt) spend(limit, now);
            if (used >= limit) {
                refusals++;
                long wait = Duration.between(now, reset).toSeconds() + 1;
                return withBudget(new MockResponse.Builder())
                        .code(429)
                        .addHeader("Retry-After", Long.toString(wait))
                        .addHeader("Content-Type", "text/plain")
                        .body("Retry later")
                        .build();
            }
            spend(used + 1, now);
            var body = "/api/graphql".equals(request.getTarget()) ? labelPage(request) : "[]";
            return withBudget(new MockResponse.Builder())
                    .addHeader("Content-Type", "application/json")
                    .body(body)
                    .build();
        }

        private void spend(int nowUsed, Instant now) {
            boolean becomesLow = limit - used >= NEARLY_SPENT && limit - nowUsed < NEARLY_SPENT;
            used = nowUsed;
            if (becomesLow) reset = now.plusSeconds(3).truncatedTo(ChronoUnit.SECONDS);
        }

        private MockResponse.Builder withBudget(MockResponse.Builder response) {
            return response.addHeader("RateLimit-Limit", Integer.toString(limit))
                    .addHeader("RateLimit-Observed", Integer.toString(used))
                    .addHeader("RateLimit-Remaining", Integer.toString(limit - used))
                    .addHeader("RateLimit-Reset", Long.toString(reset == null ? 0 : reset.getEpochSecond()));
        }

        private static String labelPage(RecordedRequest request) {
            var asked = CURSOR.matcher(
                    request.getBody() == null ? "" : request.getBody().utf8());
            int page = asked.find() ? Integer.parseInt(asked.group(1)) + 1 : 1;
            return """
                    {"data":{"project":{"id":"gid://gitlab/Project/4242","labels":{
                      "nodes":[{"id":"gid://gitlab/ProjectLabel/%1$d","title":"label-%1$d","color":"#ff0000"}],
                      "pageInfo":{"hasNextPage":%2$b,"endCursor":"%1$d"}}}}}
                    """.formatted(page, page < LABEL_PAGES);
        }
    }
}
