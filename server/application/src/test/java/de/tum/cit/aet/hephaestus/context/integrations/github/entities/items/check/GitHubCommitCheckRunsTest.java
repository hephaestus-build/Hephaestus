package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubApp;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlTestMapper;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHCheckSuiteConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHStatusCheckRollup;
import de.tum.cit.aet.hephaestus.context.sync.inbox.RejectedInboxWrite;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.graphql.GraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.GraphQlTransportException;
import org.springframework.graphql.client.HttpGraphQlClient;
import reactor.core.publisher.Mono;

class GitHubCommitCheckRunsTest extends BaseUnitTest {

    private static final String SHA = "d".repeat(40);
    private static final Instant READ_AT = Instant.parse("2026-10-26T12:00:00Z");
    private static final long NO_APP = 0;
    private static final long OWN_APP = 4242;

    private static final GitHubSyncProperties SYNC = new GitHubSyncProperties(
            Duration.ofSeconds(30),
            Duration.ofSeconds(60),
            Duration.ofSeconds(120),
            Duration.ZERO,
            Duration.ofMinutes(5),
            10);

    private final GitHubGraphQlClientProvider clients = mock(GitHubGraphQlClientProvider.class);

    private static final String LINT_RUNNING = "\"status\": \"IN_PROGRESS\", \"conclusion\": null";
    private static final String LINT_PASSED = "\"status\": \"COMPLETED\", \"conclusion\": \"SUCCESS\"";

    @Test
    void shouldReadCheckRunsAndCommitStatusesAsTheCommitsRuns() {
        HeadCheckRuns runs = GitHubCommitCheckRuns.toRuns(
                        SHA, rollup(false, "FAILURE", LINT_RUNNING), suites("COMPLETED", 3), NO_APP, READ_AT)
                .orElseThrow();

        assertThat(runs.sha()).isEqualTo(SHA);
        assertThat(runs.observedAt()).isEqualTo(READ_AT);
        assertThat(runs.runs())
                .containsExactly(
                        new HeadCheckRuns.Run(
                                "server tests",
                                "GitHub Actions",
                                "failure",
                                true,
                                "https://github.com/acme/web/actions/runs/1/job/2",
                                Instant.parse("2026-10-26T11:50:00Z"),
                                Instant.parse("2026-10-26T11:58:00Z"),
                                new HeadCheckRuns.Occurrence(
                                        HeadCheckRuns.Kind.CHECK_RUN, "run1", 15L, "completed", "failure")),
                        new HeadCheckRuns.Run(
                                "lint",
                                "Linter App",
                                "in_progress",
                                false,
                                null,
                                null,
                                null,
                                new HeadCheckRuns.Occurrence(
                                        HeadCheckRuns.Kind.CHECK_RUN, "run1-lint", null, "in_progress", null)),
                        new HeadCheckRuns.Run(
                                "ci/jenkins",
                                null,
                                "success",
                                true,
                                "https://jenkins.example/job/7",
                                null,
                                Instant.parse("2026-10-26T11:59:00Z"),
                                new HeadCheckRuns.Occurrence(
                                        HeadCheckRuns.Kind.COMMIT_STATUS, "report", null, "success", null)));
        // GitHub reports a failure while lint still runs: the list is not all that is to come.
        assertThat(runs.complete()).isFalse();
        assertThat(runs.finished()).isFalse();
    }

    @Test
    void distinguishesRerunsAndRepeatedReportsWithIdenticalDisplayFields() {
        var suites = suites("COMPLETED", 3);
        var original = GitHubCommitCheckRuns.toRuns(SHA, rollup(false, "FAILURE", LINT_PASSED), suites, NO_APP, READ_AT)
                .orElseThrow();
        for (var changed : List.of(
                rollup(false, "FAILURE", LINT_PASSED, "rerun", "report"),
                rollup(false, "FAILURE", LINT_PASSED, "run1", "another"))) {
            var next = GitHubCommitCheckRuns.toRuns(SHA, changed, suites, NO_APP, READ_AT)
                    .orElseThrow();
            assertThat(next.runsDigest()).isNotEqualTo(original.runsDigest());
        }
        assertThat(GitHubCommitCheckRuns.toRuns(
                        SHA, rollup(false, "FAILURE", LINT_PASSED, "", "report"), suites, NO_APP, READ_AT))
                .hasValueSatisfying(part -> assertThat(part.finished()).isFalse());
    }

    @Test
    void shouldCallAListCompleteOnlyWhenNothingGitHubKnowsOfIsStillToCome() {
        assertThat(GitHubCommitCheckRuns.toRuns(
                        SHA, rollup(false, "FAILURE", LINT_PASSED), suites("COMPLETED", 3), NO_APP, READ_AT))
                .hasValueSatisfying(runs -> assertThat(runs.finished()).isTrue());
        // Every listed run ended, but a suite with runs is still under way and can add a run that waits
        // for another.
        assertThat(GitHubCommitCheckRuns.toRuns(
                        SHA, rollup(false, "FAILURE", LINT_PASSED), suites("IN_PROGRESS", 2), NO_APP, READ_AT))
                .hasValueSatisfying(runs -> assertThat(runs.complete()).isFalse());
        // An app that never posts a run leaves its empty suite queued for ever.
        assertThat(GitHubCommitCheckRuns.toRuns(
                        SHA, rollup(false, "SUCCESS", LINT_PASSED), suites("QUEUED", 0), NO_APP, READ_AT))
                .hasValueSatisfying(runs -> assertThat(runs.complete()).isTrue());
        assertThat(GitHubCommitCheckRuns.toRuns(
                        SHA, rollup(true, "FAILURE", LINT_PASSED), suites("COMPLETED", 3), NO_APP, READ_AT))
                .hasValueSatisfying(runs -> assertThat(runs.complete()).isFalse());
        assertThat(GitHubCommitCheckRuns.toRuns(
                        SHA, rollup(false, "EXPECTED", LINT_PASSED), suites("COMPLETED", 3), NO_APP, READ_AT))
                .hasValueSatisfying(runs -> assertThat(runs.complete()).isFalse());
        assertThat(GitHubCommitCheckRuns.toRuns(SHA, rollup(false, "SUCCESS", LINT_PASSED), null, NO_APP, READ_AT))
                .hasValueSatisfying(runs -> assertThat(runs.complete()).isFalse());
    }

    @Test
    void shouldLeaveHephaestusOwnSuiteAndRunOutOfTheCommitsRuns() {
        // Hephaestus's own check run is still under way, and GitHub's rollup is pending because of it.
        HeadCheckRuns runs = GitHubCommitCheckRuns.toRuns(
                        SHA, rollupWithOwnRun("PENDING"), suitesWithOwn("IN_PROGRESS"), OWN_APP, READ_AT)
                .orElseThrow();

        assertThat(runs.runs()).extracting(HeadCheckRuns.Run::name).containsExactly("server tests");
        assertThat(runs.finished()).isTrue();
        // Without the app id configured, the same run keeps the list unfinished.
        assertThat(GitHubCommitCheckRuns.toRuns(
                        SHA, rollupWithOwnRun("PENDING"), suitesWithOwn("IN_PROGRESS"), NO_APP, READ_AT))
                .hasValueSatisfying(unknown -> assertThat(unknown.finished()).isFalse());
    }

    @Test
    void shouldCallTheListIncompleteWhileASuiteWaitsForApprovalOfItsWorkflows() {
        // A fork pull request: the gated suites complete as ACTION_REQUIRED with no runs, and the
        // rollup reads success.
        String json = """
            {"pageInfo": {"hasNextPage": false},
             "nodes": [
               {"status": "COMPLETED", "conclusion": "SUCCESS", "checkRuns": {"totalCount": 2}},
               {"status": "COMPLETED", "conclusion": "ACTION_REQUIRED", "checkRuns": {"totalCount": 0}}]}
            """;
        var awaiting = GitHubGraphQlTestMapper.create().readValue(json, GHCheckSuiteConnection.class);

        HeadCheckRuns runs = GitHubCommitCheckRuns.toRuns(
                        SHA, rollup(false, "SUCCESS", LINT_PASSED), awaiting, NO_APP, READ_AT)
                .orElseThrow();

        assertThat(runs.complete()).isFalse();
        assertThat(runs.finished()).isFalse();
        assertThat(runs.limitation()).isEqualTo(HeadCheckRuns.AWAITING_APPROVAL);
        // A suite whose runs ended asking for action ran its CI: its runs say so, and nothing waits for
        // approval.
        var ran = GitHubGraphQlTestMapper.create()
                .readValue(json.replace("\"totalCount\": 0", "\"totalCount\": 1"), GHCheckSuiteConnection.class);
        assertThat(GitHubCommitCheckRuns.toRuns(SHA, rollup(false, "SUCCESS", LINT_PASSED), ran, NO_APP, READ_AT))
                .hasValueSatisfying(read -> assertThat(read.limitation()).isNull());
    }

    @Test
    void shouldReadNothingWhenGitHubReturnsNoRollupForTheCommit() {
        assertThat(GitHubCommitCheckRuns.toRuns(SHA, null, suites("COMPLETED", 3), NO_APP, READ_AT))
                .isEmpty();
    }

    @Test
    void shouldReadEachPageOfTheRunsAndSayWhenALaterPageIsMissing() {
        var client = mock(HttpGraphQlClient.class);
        var first = mock(GraphQlClient.RequestSpec.class);
        var second = mock(GraphQlClient.RequestSpec.class);
        when(clients.forConnection(eq(1L), any(), any())).thenReturn(client);
        when(client.documentName(anyString())).thenReturn(first);
        when(first.variable(anyString(), any())).thenReturn(first);
        when(first.variable("after", "next")).thenReturn(second);
        when(first.execute()).thenAnswer(_ -> {
            var page = rollup(true, "SUCCESS", LINT_PASSED);
            page.getContexts().getPageInfo().setEndCursor("next");
            return Mono.just(answer(page));
        });
        when(second.execute())
                .thenAnswer(_ -> Mono.just(laterPage(rollup(false, "SUCCESS", LINT_PASSED, "run9", "report9"))))
                .thenAnswer(_ -> Mono.just(laterPage(rollup(false, "SUCCESS", LINT_PASSED, "run1", "report9"))))
                .thenAnswer(_ -> Mono.just(laterPage(rollup(false, "FAILURE", LINT_PASSED, "run9", "report9"))))
                .thenReturn(Mono.error(new GraphQlTransportException(
                        "fixture transport failure", new IOException(), mock(GraphQlRequest.class))));
        List<HeadCheckRuns> stored = new ArrayList<>();

        reader().read(1L, "acme/web", SHA, stored::add);
        reader().read(1L, "acme/web", SHA, stored::add);

        assertThat(stored.getFirst().runs()).hasSize(6);
        assertThat(stored.getFirst().complete()).isTrue();
        assertThat(stored.get(1).runs()).hasSize(4);
        assertThat(stored.get(1).finished()).as("overlapping pages").isFalse();

        reader().read(1L, "acme/web", SHA, stored::add);
        assertThat(stored.get(2).runs()).hasSize(3);
        assertThat(stored.get(2).finished()).as("rollup changed between pages").isFalse();

        reader().read(1L, "acme/web", SHA, stored::add);
        assertThat(stored).as("transport failure stores nothing").hasSize(3);
    }

    private static ClientGraphQlResponse answer(GHStatusCheckRollup page) {
        var response = laterPage(page);
        var suites = mock(ClientResponseField.class);
        when(response.field("repository.object.checkSuites")).thenReturn(suites);
        when(suites.toEntity(GHCheckSuiteConnection.class)).thenReturn(suites("COMPLETED", 3));
        return response;
    }

    /** The suites come with the first page. */
    private static ClientGraphQlResponse laterPage(GHStatusCheckRollup page) {
        var response = mock(ClientGraphQlResponse.class);
        var oid = mock(ClientResponseField.class);
        var rollup = mock(ClientResponseField.class);
        when(response.isValid()).thenReturn(true);
        when(response.field("repository.object.oid")).thenReturn(oid);
        when(oid.getValue()).thenReturn(SHA);
        when(response.field("repository.object.statusCheckRollup")).thenReturn(rollup);
        when(rollup.toEntity(GHStatusCheckRollup.class)).thenReturn(page);
        return response;
    }

    @Test
    void shouldReadNothingWhenGitHubCannotBeReached() {
        var client = mock(HttpGraphQlClient.class);
        var request = mock(GraphQlClient.RequestSpec.class);
        when(client.documentName(anyString())).thenReturn(request);
        when(request.variable(anyString(), any())).thenReturn(request);
        when(request.execute())
                .thenReturn(Mono.error(new GraphQlTransportException(
                        "fixture transport failure", new IOException(), mock(GraphQlRequest.class))));
        when(clients.forConnection(eq(1L), any(), any())).thenReturn(client);

        assertNothingRead();
    }

    @Test
    void shouldReadNothingWhenGitHubNoLongerKnowsTheInstallation() {
        when(clients.forConnection(eq(1L), any(), any())).thenThrow(new InstallationNotFoundException(42L));

        assertNothingRead();
        assertThatThrownBy(() -> reader().read(1L, "acme/web", SHA, runs -> {}, true))
                .isInstanceOf(InstallationNotFoundException.class);
    }

    @ParameterizedTest
    @MethodSource(RejectedInboxWrite.REFUSALS)
    void shouldPassOnAWriteTheInboxRefusedDuringTheRead(RuntimeException refused) {
        List<String> after = new ArrayList<>();

        assertThatThrownBy(() -> RejectedInboxWrite.during(refused, attempt -> {
                    when(clients.forConnection(eq(1L), any(), any())).thenAnswer(call -> {
                        attempt.claim("credential");
                        return mock(HttpGraphQlClient.class);
                    });
                    reader().read(1L, "acme/web", SHA, runs -> {});
                    after.add("the handler went on");
                }))
                .isSameAs(refused);

        assertThat(after).isEmpty();
    }

    @Test
    void shouldPassOnTheEndOfTheConnectionDuringTheReadSoThatTheEventIsDeliveredAgain() {
        var client = mock(HttpGraphQlClient.class);
        var request = mock(GraphQlClient.RequestSpec.class);
        var response = mock(ClientGraphQlResponse.class);
        var rollup = mock(ClientResponseField.class);
        var suites = mock(ClientResponseField.class);
        when(clients.forConnection(eq(1L), any(), any())).thenReturn(client);
        when(client.documentName(anyString())).thenReturn(request);
        when(request.variable(anyString(), any())).thenReturn(request);
        when(request.execute()).thenReturn(Mono.just(response));
        when(response.isValid()).thenReturn(true);
        var oid = mock(ClientResponseField.class);
        when(response.field("repository.object.oid")).thenReturn(oid);
        when(oid.getValue()).thenReturn(SHA);
        when(response.field("repository.object.statusCheckRollup")).thenReturn(rollup);
        when(rollup.toEntity(GHStatusCheckRollup.class)).thenReturn(rollup(false, "SUCCESS", LINT_PASSED));
        when(response.field("repository.object.checkSuites")).thenReturn(suites);
        when(suites.toEntity(GHCheckSuiteConnection.class)).thenReturn(suites("COMPLETED", 3));
        var ended = reader(SourceWritesFixture.endedDuringTheRead(new PassThroughTransactionTemplate()));
        List<HeadCheckRuns> stored = new ArrayList<>();

        assertThatThrownBy(() -> ended.read(1L, "acme/web", SHA, stored::add))
                .isInstanceOf(ConnectionEndedException.class);

        assertThat(stored).isEmpty();
    }

    private void assertNothingRead() {
        List<HeadCheckRuns> stored = new ArrayList<>();
        reader().read(1L, "acme/web", SHA, stored::add);
        assertThat(stored).isEmpty();
    }

    private GitHubCommitCheckRuns reader() {
        return reader(SourceWritesFixture.over(new PassThroughTransactionTemplate()));
    }

    private GitHubCommitCheckRuns reader(SourceWrites sourceWrites) {
        return new GitHubCommitCheckRuns(clients, SYNC, mock(GitHubApp.class), sourceWrites);
    }

    private static GHCheckSuiteConnection suitesWithOwn(String ownStatus) {
        String json = """
            {"pageInfo": {"hasNextPage": false},
             "nodes": [
               {"status": "COMPLETED", "app": {"databaseId": 15368}, "checkRuns": {"totalCount": 1}},
               {"status": "%s", "app": {"databaseId": 4242}, "checkRuns": {"totalCount": 1}}]}
            """.formatted(ownStatus);
        return GitHubGraphQlTestMapper.create().readValue(json, GHCheckSuiteConnection.class);
    }

    private static GHStatusCheckRollup rollupWithOwnRun(String state) {
        String json = """
            {
              "state": "%s",
              "contexts": {
                "pageInfo": {"hasNextPage": false},
                "nodes": [
                  {
                    "__typename": "CheckRun",
                    "id": "run1", "name": "server tests",
                    "status": "COMPLETED",
                    "conclusion": "SUCCESS",
                    "detailsUrl": null,
                    "startedAt": null,
                    "completedAt": null,
                    "checkSuite": {"app": {"name": "GitHub Actions", "databaseId": 15368}}
                  },
                  {
                    "__typename": "CheckRun",
                    "id": "own", "name": "Hephaestus",
                    "status": "IN_PROGRESS",
                    "conclusion": null,
                    "detailsUrl": null,
                    "startedAt": null,
                    "completedAt": null,
                    "checkSuite": {"app": {"name": "Hephaestus", "databaseId": 4242}}
                  }
                ]
              }
            }
            """.formatted(state);
        return GitHubGraphQlTestMapper.create().readValue(json, GHStatusCheckRollup.class);
    }

    private static GHCheckSuiteConnection suites(String status, int runs) {
        String json = """
            {"pageInfo": {"hasNextPage": false},
             "nodes": [
               {"status": "COMPLETED", "checkRuns": {"totalCount": 2}},
               {"status": "%s", "checkRuns": {"totalCount": %d}}]}
            """.formatted(status, runs);
        return GitHubGraphQlTestMapper.create().readValue(json, GHCheckSuiteConnection.class);
    }

    private static GHStatusCheckRollup rollup(boolean hasNextPage, String state, String lint) {
        return rollup(hasNextPage, state, lint, "run1", "report");
    }

    private static GHStatusCheckRollup rollup(
            boolean hasNextPage, String state, String lint, String runId, String statusId) {
        String json = """
                {
                  "state": "%s",
                  "contexts": {
                    "pageInfo": {"hasNextPage": %s},
                    "nodes": [
                      {
                        "__typename": "CheckRun",
                        "id": "run1", "name": "server tests",
                        "status": "COMPLETED",
                        "conclusion": "FAILURE",
                        "detailsUrl": "https://github.com/acme/web/actions/runs/1/job/2",
                        "startedAt": "2026-10-26T11:50:00Z",
                        "completedAt": "2026-10-26T11:58:00Z",
                        "checkSuite": {"app": {"name": "GitHub Actions", "databaseId": 15}}
                      },
                      {
                        "__typename": "CheckRun",
                        "id": "run2", "name": "lint",
                        %s,
                        "detailsUrl": null,
                        "startedAt": null,
                        "completedAt": null,
                        "checkSuite": {"app": {"name": "Linter App"}}
                      },
                      {
                        "__typename": "StatusContext",
                        "id": "report", "context": "ci/jenkins",
                        "state": "SUCCESS",
                        "targetUrl": "https://jenkins.example/job/7",
                        "createdAt": "2026-10-26T11:59:00Z"
                      }
                    ]
                  }
                }
                """.formatted(state, hasNextPage, lint)
                .replace("run1", runId)
                .replace("run2", runId + "-lint")
                .replace("report", statusId);
        return GitHubGraphQlTestMapper.create().readValue(json, GHStatusCheckRollup.class);
    }
}
