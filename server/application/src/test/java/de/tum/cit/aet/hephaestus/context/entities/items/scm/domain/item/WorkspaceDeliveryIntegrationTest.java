package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubDeliveries;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubTimelineRecorder;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssueEventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.dto.GitHubIssueEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestEventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.HeadCheckRunsRecorder;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.GitHubPullRequestEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.GitHubPullRequestReviewEventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.dto.GitHubPullRequestReviewEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.dto.GitLabIssueEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.dto.GitLabMergeRequestEventDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Each receiver has to observe the delivery, even when the shared row is already current. */
class WorkspaceDeliveryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ApplicationContext app;

    @Autowired
    private IdentityProviderRepository servers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private GitHubIssueEventHandler issues;

    @Autowired
    private GitLabIssueProcessor gitLabIssues;

    @Autowired
    private GitLabMergeRequestProcessor merges;

    private long a;
    private long b;
    private long outside;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
    }

    private StoredWorkFixtures.Place connect(boolean github) {
        var type = github ? IdentityProviderType.GITHUB : IdentityProviderType.GITLAB;
        String url = github ? "https://github.com" : "https://gitlab.example.test";
        var server = servers.findByTypeAndServerUrl(type, url)
                .orElseGet(() -> servers.saveAndFlush(new IdentityProvider(type, url)));
        var place = StoredWorkFixtures.place(
                jdbc,
                server,
                github ? "HephaestusTest/TestRepository" : "org/repo",
                github ? 998279771L : 246765L,
                "PUBLIC");
        if (!github) WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, place.id());
        a = workspace(github, "first", url);
        b = workspace(github, "second", url);
        outside = workspace(github, "outside", url);
        for (long id : List.of(a, b)) {
            StoredWorkFixtures.connect(jdbc, id, WorkspaceTestFixtures.sourceId(id), place);
        }
        return place;
    }

    private long workspace(boolean github, String slug, String url) {
        var workspace = github
                ? WorkspaceTestFixtures.persistInstallationWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.installationWorkspace(1234L, "HephaestusTest")
                                .withSlug(slug),
                        1234L)
                : WorkspaceTestFixtures.persistGitLabWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.gitLabPatWorkspace(slug).withSlug(slug),
                        url);
        return workspace.getId();
    }

    private ObjectNode payload(String name) throws IOException {
        return (ObjectNode) mapper.readTree(
                new ClassPathResource("integrations/" + name + ".json").getContentAsString(StandardCharsets.UTF_8));
    }

    private List<Long> observers(String event) {
        return jdbc.query("SELECT workspace_id FROM item_event WHERE name=?", (row, n) -> row.getLong(1), event);
    }

    private void both(String event, LongConsumer send) {
        send.accept(a);
        assertThat(observers(event)).containsExactly(a);
        send.accept(b);
        send.accept(b);
        assertThat(observers(event)).containsExactlyInAnyOrder(a, b);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void issueEdit(boolean reverse) throws Exception {
        connect(true);
        var opened = mapper.treeToValue(payload("github/issues.opened"), GitHubIssueEventDTO.class);
        both("github.issue.opened", id -> handleIn(id, issues, opened));
        long first = reverse ? b : a;
        long second = reverse ? a : b;
        var edit = mapper.treeToValue(payload("github/issues.edited"), GitHubIssueEventDTO.class);
        handleIn(first, issues, edit);
        assertThat(observers("github.issue.updated")).containsExactly(first);
        handleIn(outside, issues, edit);
        handleIn(second, issues, edit);
        handleIn(second, issues, edit);
        assertThat(observers("github.issue.updated")).containsExactlyInAnyOrder(a, b);
    }

    @Test
    void concurrentEdit() throws Exception {
        connect(true);
        var opened = mapper.treeToValue(payload("github/issues.opened"), GitHubIssueEventDTO.class);
        both("github.issue.opened", id -> handleIn(id, issues, opened));
        var edit = mapper.treeToValue(payload("github/issues.edited"), GitHubIssueEventDTO.class);
        var gate = new CountDownLatch(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var attempts = List.of(a, b).stream()
                    .map(id -> pool.submit(OrganizationJobs.captureCall(() -> {
                        gate.countDown();
                        assertThat(gate.await(10, TimeUnit.SECONDS)).isTrue();
                        handleIn(id, issues, edit);
                        return id;
                    })))
                    .toList();
            for (var attempt : attempts) attempt.get(30, TimeUnit.SECONDS);
        }
        assertThat(observers("github.issue.updated")).containsExactlyInAnyOrder(a, b);
    }

    @Test
    void olderEditDoesNotReportTheNewerVersion() throws Exception {
        connect(true);
        var opened = mapper.treeToValue(payload("github/issues.opened"), GitHubIssueEventDTO.class);
        both("github.issue.opened", id -> handleIn(id, issues, opened));
        var data = payload("github/issues.edited");
        var old = mapper.treeToValue(data, GitHubIssueEventDTO.class);
        data.withObject("issue").put("body", "Latest").put("updated_at", "2026-03-01T10:00:00Z");
        var latest = mapper.treeToValue(data, GitHubIssueEventDTO.class);
        handleIn(a, issues, latest);
        handleIn(b, issues, old);
        assertThat(observers("github.issue.updated")).containsExactly(a);
        assertThat(jdbc.queryForObject("SELECT body FROM github.issue WHERE number=20", String.class))
                .isEqualTo("Latest");
        handleIn(b, issues, latest);
        assertThat(observers("github.issue.updated")).containsExactlyInAnyOrder(a, b);
    }

    @Test
    void issueLabel() throws Exception {
        connect(true);
        var data = payload("github/issues.opened");
        data.withObject("issue").putArray("labels");
        var opened = mapper.treeToValue(data, GitHubIssueEventDTO.class);
        both("github.issue.opened", id -> handleIn(id, issues, opened));
        var label = payload("github/issues.labeled");
        label.withObject("issue").put("updated_at", "2025-11-01T21:43:45Z");
        var labeled = mapper.treeToValue(label, GitHubIssueEventDTO.class);
        both("github.issue.updated", id -> handleIn(id, issues, labeled));
    }

    private GitHubPullRequestEventHandler pullHandler() {
        return new GitHubPullRequestEventHandler(
                app.getBean(ProcessingContextFactory.class),
                app.getBean(GitHubPullRequestProcessor.class),
                mock(GitHubPullRequestSyncService.class),
                app.getBean(TransactionTemplate.class),
                app.getBean(GitHubTimelineRecorder.class),
                app.getBean(GitHubDeliveries.class));
    }

    @Test
    void pullEdit() throws Exception {
        connect(true);
        var handler = pullHandler();
        var data = payload("github/pull_request.opened");
        var opened = mapper.treeToValue(data, GitHubPullRequestEventDTO.class);
        both("github.pull_request.opened", id -> handleIn(id, handler, opened));
        data.put("action", "edited");
        data.putObject("changes")
                .putObject("title")
                .put("from", data.path("pull_request").path("title").asString());
        data.withObject("pull_request").put("title", "New title").put("updated_at", "2026-03-01T10:00:00Z");
        var edited = mapper.treeToValue(data, GitHubPullRequestEventDTO.class);
        both("github.pull_request.edited", id -> handleIn(id, handler, edited));
    }

    @Test
    void syncReportsTheNewHeadToEachReaderOnce() throws Exception {
        var place = connect(true);
        var handler = pullHandler();
        var data = payload("github/pull_request.opened");
        var opened = mapper.treeToValue(data, GitHubPullRequestEventDTO.class);
        both("github.pull_request.opened", id -> handleIn(id, handler, opened));
        var repository =
                app.getBean(RepositoryRepository.class).findById(place.id()).orElseThrow();
        var processor = app.getBean(GitHubPullRequestProcessor.class);
        var pull = data.withObject("pull_request").put("updated_at", "2026-03-01T10:00:00Z");
        String next = "a".repeat(40);
        pull.withObject("head").put("sha", next);
        var updated = Objects.requireNonNull(
                mapper.treeToValue(data, GitHubPullRequestEventDTO.class).pullRequest());
        LongConsumer sync = id -> OrganizationJobs.workspace(id)
                .run(() -> processor.process(
                        updated,
                        de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext
                                .forSync(id, repository, IdentityProviderType.GITHUB)));
        both("github.pull_request.synchronized", sync);
        sync.accept(a);
        assertThat(jdbc.queryForList(
                        "SELECT item_version FROM item_event WHERE name='github.pull_request.synchronized'",
                        String.class))
                .hasSize(2)
                .allSatisfy(version -> assertThat(version).contains(":" + next + ":"));
    }

    @Test
    void submittedReview() throws Exception {
        connect(true);
        var review = mapper.treeToValue(
                payload("github/pull_request_review.submitted"), GitHubPullRequestReviewEventDTO.class);
        var handler = app.getBean(GitHubPullRequestReviewEventHandler.class);
        both("github.pull_request_review.submitted", id -> handleIn(id, handler, review));
    }

    @Test
    void finishedChecks() throws Exception {
        var place = connect(true);
        var opened = mapper.treeToValue(payload("github/pull_request.opened"), GitHubPullRequestEventDTO.class);
        var handler = pullHandler();
        both("github.pull_request.opened", id -> handleIn(id, handler, opened));
        var repository =
                app.getBean(RepositoryRepository.class).findById(place.id()).orElseThrow();
        var at = Instant.now();
        var run = new HeadCheckRuns.Run(
                "compile",
                null,
                "success",
                true,
                null,
                null,
                at,
                new HeadCheckRuns.Occurrence(HeadCheckRuns.Kind.CHECK_RUN, "CR_1", null, "completed", "success"));
        var runs = new HeadCheckRuns(
                Objects.requireNonNull(
                                Objects.requireNonNull(opened.pullRequest()).head())
                        .sha(),
                List.of(run),
                true,
                at,
                null);
        var recorder = app.getBean(HeadCheckRunsRecorder.class);
        both(
                "github.pull_request.checks_completed",
                id -> OrganizationJobs.workspace(id)
                        .run(() -> recorder.observe(
                                place.id(),
                                runs,
                                de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common
                                        .ProcessingContext.forSync(id, repository, IdentityProviderType.GITHUB),
                                EventSteps.untracked())));
    }

    @Test
    void gitLabIssue() throws Exception {
        var place = connect(false);
        var project = app.getBean(ProjectRepository.class).findById(place.id()).orElseThrow();
        var data = payload("gitlab/issue.open");
        var opened = mapper.treeToValue(data, GitLabIssueEventDTO.class);
        both(
                "gitlab.work_item.opened",
                id -> OrganizationJobs.workspace(id)
                        .run(() -> gitLabIssues.process(opened, ProcessingContext.forWebhook(id, project, "open"))));
        data.withObject("object_attributes")
                .put("action", "update")
                .put("title", "Edited")
                .put("updated_at", "2026-03-01T10:00:00Z");
        data.putObject("changes").putObject("title").put("previous", "Original").put("current", "Edited");
        var edited = mapper.treeToValue(data, GitLabIssueEventDTO.class);
        both(
                "gitlab.work_item.updated",
                id -> OrganizationJobs.workspace(id)
                        .run(() -> gitLabIssues.processUpdated(
                                edited, ProcessingContext.forWebhook(id, project, "update"))));
        data.withObject("object_attributes")
                .put("action", "close")
                .put("state", "closed")
                .put("closed_at", "2026-03-02T10:00:00Z")
                .put("updated_at", "2026-03-02T10:00:00Z");
        var close = mapper.treeToValue(data, GitLabIssueEventDTO.class);
        both(
                "gitlab.work_item.closed",
                id -> OrganizationJobs.workspace(id)
                        .run(() ->
                                gitLabIssues.processClosed(close, ProcessingContext.forWebhook(id, project, "close"))));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void gitLabPush(boolean reportsPreviousHead) throws Exception {
        var place = connect(false);
        var project = app.getBean(ProjectRepository.class).findById(place.id()).orElseThrow();
        var data = payload("gitlab/merge_request.open");
        var opened = mapper.treeToValue(data, GitLabMergeRequestEventDTO.class);
        both(
                "gitlab.merge_request.opened",
                id -> OrganizationJobs.workspace(id)
                        .run(() -> merges.process(opened, ProcessingContext.forWebhook(id, project, "open"))));
        var attrs =
                data.withObject("object_attributes").put("action", "update").put("updated_at", "2026-03-01T10:00:00Z");
        data.remove("changes");
        if (reportsPreviousHead)
            attrs.put("oldrev", attrs.path("last_commit").path("id").asString());
        attrs.withObject("last_commit").put("id", "c".repeat(40));
        var push = mapper.treeToValue(data, GitLabMergeRequestEventDTO.class);
        both(
                "gitlab.merge_request.synchronized",
                id -> OrganizationJobs.workspace(id)
                        .run(() -> merges.process(push, ProcessingContext.forWebhook(id, project, "update"))));
        assertThat(observers("gitlab.merge_request.edited")).isEmpty();
    }

    @Test
    void editWithoutDiffReportsOnlyAVersionChange() throws Exception {
        connect(true);
        var handler = pullHandler();
        var data = payload("github/pull_request.opened");
        var opened = mapper.treeToValue(data, GitHubPullRequestEventDTO.class);
        both("github.pull_request.opened", id -> handleIn(id, handler, opened));
        data.put("action", "edited");
        data.remove("changes");
        data.withObject("pull_request").put("title", "New title").put("updated_at", "2026-03-01T10:00:00Z");
        var edited = mapper.treeToValue(data, GitHubPullRequestEventDTO.class);
        both("github.pull_request.changed", id -> handleIn(id, handler, edited));
        assertThat(observers("github.pull_request.edited")).isEmpty();
    }

    @Test
    void anEditWithAndWithoutAFieldListIsOneEventInEitherOrder() throws Exception {
        connect(true);
        var handler = pullHandler();
        var data = payload("github/pull_request.opened");
        var opened = mapper.treeToValue(data, GitHubPullRequestEventDTO.class);
        both("github.pull_request.opened", id -> handleIn(id, handler, opened));
        data.put("action", "edited");
        data.remove("changes");
        var pull = data.withObject("pull_request");
        var title = pull.path("title").asString();
        pull.put("title", "New title").put("updated_at", "2026-03-01T10:00:00Z");
        var snapshot = mapper.treeToValue(data, GitHubPullRequestEventDTO.class);
        data.putObject("changes").putObject("title").put("from", title);
        var edit = mapper.treeToValue(data, GitHubPullRequestEventDTO.class);

        handleIn(a, handler, snapshot);
        handleIn(b, handler, edit);
        handleIn(a, handler, edit);
        handleIn(b, handler, snapshot);
        assertThat(observers("github.pull_request.changed")).containsExactly(a);
        assertThat(observers("github.pull_request.edited")).containsExactly(b);
    }

    @Test
    void gitLabMergeRequest() throws Exception {
        var place = connect(false);
        var project = app.getBean(ProjectRepository.class).findById(place.id()).orElseThrow();
        var data = payload("gitlab/merge_request.open");
        var attrs = data.withObject("object_attributes").put("draft", true).put("title", "Draft: Change");
        var opened = mapper.treeToValue(data, GitLabMergeRequestEventDTO.class);
        both(
                "gitlab.merge_request.opened",
                id -> OrganizationJobs.workspace(id)
                        .run(() -> merges.process(opened, ProcessingContext.forWebhook(id, project, "open"))));
        attrs.put("action", "update")
                .put("title", "Change")
                .put("draft", false)
                .put("updated_at", "2026-03-01T10:00:00Z");
        var changes = data.putObject("changes");
        changes.putObject("title").put("previous", "Draft: Change").put("current", "Change");
        changes.putObject("draft").put("previous", true).put("current", false);
        var edited = mapper.treeToValue(data, GitLabMergeRequestEventDTO.class);
        both(
                "gitlab.merge_request.edited",
                id -> OrganizationJobs.workspace(id)
                        .run(() -> merges.process(edited, ProcessingContext.forWebhook(id, project, "update"))));
        assertThat(observers("gitlab.merge_request.ready")).containsExactlyInAnyOrder(a, b);
    }
}
