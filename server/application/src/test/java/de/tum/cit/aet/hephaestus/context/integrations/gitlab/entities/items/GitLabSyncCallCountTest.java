package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmWorkItemIndex;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabListReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issuedependency.GitLabIssueDependencySyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label.GitLabLabelProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label.GitLabLabelSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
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
import org.springframework.web.reactive.function.client.WebClient;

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
    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final Duration SHORT_WINDOW = Duration.ofSeconds(5);

    @Mock
    private GitLabLabelProcessor labels;

    @Mock
    private GitLabIssueRepository issueRepository;

    @Mock
    private ProjectRepository projects;

    @Mock
    private GitLabProjectAdmission admission;

    private final Project project = new Project();
    private final MockWebServer server = new MockWebServer();

    @BeforeEach
    void setUp() throws IOException {
        server.start();
        project.setId(5L);
        project.setNativeId(4242L);
        project.setPathWithNamespace("acme/widgets");
        GitLabAdmissionTestFixtures.permit(admission, WORKSPACE, project, 7L);
        lenient().when(labels.process(any(), any(), any())).thenReturn(true);
        lenient().when(issueRepository.findLive(5L)).thenReturn(issues());
        lenient().when(issueRepository.lockById(anyLong())).thenReturn(Optional.empty());
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    @Test
    void shouldAskOnceForEachPageWhenTheBudgetIsEnough() {
        var gitlab = new CountingGitLab(2000, WINDOW);

        var results = sync(gitlab, Duration.ofSeconds(30));

        assertThat(gitlab.counts()).isEqualTo(new Counts(LABEL_PAGES + ISSUES, 0, 0));
        assertThat(results).containsExactly(SyncResult.completed(LABEL_PAGES), SyncResult.completed(0));
    }

    @Test
    void shouldWaitForTheNextWindowWhenTheBudgetIsLittle() {
        var gitlab = new CountingGitLab(10, SHORT_WINDOW);

        var results = sync(gitlab, Duration.ofSeconds(30));

        // The labels wait before the budget is spent. The links do not look at it, so GitLab refuses the ninth issue.
        assertThat(gitlab.counts()).isEqualTo(new Counts(LABEL_PAGES + ISSUES - 1, 1, 1));
        assertThat(results).containsExactly(SyncResult.completed(LABEL_PAGES), SyncResult.abortedRateLimit(0));
    }

    @Test
    void shouldRepeatThePageOnceAfterALimitInGraphQl() {
        var gitlab = new CountingGitLab(2000, SHORT_WINDOW);
        gitlab.limitAt = 4;

        var results = sync(gitlab, Duration.ofSeconds(30));

        assertThat(gitlab.counts()).isEqualTo(new Counts(LABEL_PAGES + 1 + ISSUES, 1, 1));
        assertThat(results).containsExactly(SyncResult.completed(LABEL_PAGES), SyncResult.completed(0));
    }

    @Test
    void shouldSendNothingMoreAfterALimitInRest() {
        var gitlab = new CountingGitLab(2000, WINDOW);
        gitlab.limitAt = LABEL_PAGES + 4;

        var results = sync(gitlab, Duration.ofSeconds(30));

        assertThat(gitlab.counts()).isEqualTo(new Counts(LABEL_PAGES + 4, 1, 0));
        assertThat(results).containsExactly(SyncResult.completed(LABEL_PAGES), SyncResult.abortedRateLimit(0));
    }

    @Test
    void shouldEndAtTheTimeoutOfTheReadWhenGitLabNeverAnswers() {
        var gitlab = new CountingGitLab(2000, WINDOW);
        gitlab.silentAt = 4;
        server.setDispatcher(gitlab);
        var timeout = Duration.ofSeconds(1);
        var began = Instant.now();

        var result = labelSync(calls(), timeout).syncLabels(WORKSPACE, project);

        assertThat(gitlab.counts()).as("the page is not asked again").isEqualTo(new Counts(4, 0, 0));
        assertThat(result).isEqualTo(SyncResult.abortedError(3));
        assertThat(Duration.between(began, Instant.now()))
                .as("one timeout, not one for each attempt")
                .isBetween(timeout, timeout.multipliedBy(3));
    }

    private List<SyncResult> sync(CountingGitLab gitlab, Duration timeout) {
        server.setDispatcher(gitlab);
        var calls = calls();
        var links = new GitLabIssueDependencySyncService(
                issueRepository, projects, calls, mock(ScmWorkItemIndex.class), admission);
        return List.of(
                labelSync(calls, timeout).syncLabels(WORKSPACE, project),
                links.syncDependenciesForRepository(WORKSPACE, project));
    }

    private GitLabCalls calls() {
        return GitLabCallsFixture.over(
                GitLabCallsFixture.connected(WORKSPACE, origin(), "synthetic-token"), WebClient::builder);
    }

    private GitLabLabelSyncService labelSync(GitLabCalls calls, Duration timeout) {
        return new GitLabLabelSyncService(
                new GitLabListReader(
                        new GitLabGraphQlClientProvider(calls),
                        new GitLabGraphQlResponseHandler(new SimpleMeterRegistry()),
                        new GitLabSyncProperties(timeout, timeout, Duration.ZERO)),
                labels,
                admission);
    }

    private String origin() {
        return "http://127.0.0.1:" + server.getPort();
    }

    private List<GitLabIssue> issues() {
        return IntStream.rangeClosed(1, ISSUES)
                .mapToObj(number -> {
                    var issue = new GitLabIssue();
                    issue.setId(1000L + number);
                    issue.setIid(number);
                    issue.setProject(project);
                    return issue;
                })
                .toList();
    }

    /** @param waits how often the sync sat out a window before it went on */
    private record Counts(int requests, int refusals, int waits) {}

    /**
     * A GitLab that allows {@code limit} requests in one window, for GraphQL and REST together. GitLab's window is one
     * minute. A test that waits for the next one takes a shorter one.
     */
    private static final class CountingGitLab extends Dispatcher {
        private static final Pattern CURSOR = Pattern.compile("\"after\":\"([0-9]+)\"");

        private final int limit;
        private final Duration window;
        /** The number of the request before which another client spends the rest of the window. */
        private int limitAt = Integer.MAX_VALUE;

        private int silentAt = Integer.MAX_VALUE;

        private int requests;
        private int refusals;
        private int windows;
        private int used;
        private @Nullable Instant reset;

        CountingGitLab(int limit, Duration window) {
            this.limit = limit;
            this.window = window;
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
                reset = now.plus(window).truncatedTo(ChronoUnit.SECONDS);
            }
            if (requests == silentAt) {
                return new MockResponse.Builder()
                        .onResponseStart(SocketEffect.Stall.INSTANCE)
                        .build();
            }
            if (requests == limitAt) used = limit;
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
            used++;
            var body = "/api/graphql".equals(request.getTarget()) ? labelPage(request) : "[]";
            return withBudget(new MockResponse.Builder())
                    .addHeader("Content-Type", "application/json")
                    .body(body)
                    .build();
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
