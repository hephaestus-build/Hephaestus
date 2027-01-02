package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OpenWork;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflowState;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflows;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Run with node test/review.ts from runtime. Its workers and this JVM share a fresh service token. */
@EnabledIfEnvironmentVariable(named = "HEPHAESTUS_REVIEW_TEST", matches = "true")
class ReviewRuntimeIntegrationTest extends AbstractCheckAdmissionIntegrationTest {
    private static final String DESCRIPTION = """
            The check settles a late read before it decides.
            A test covers a read that settles after the deadline.""";

    // A fixed answer about the stored description. No model reads it.
    private static final String ANSWERS = """
            import type { Method } from "@hephaestus/workflow";

            export default (async (kit) => {
              const sources = await kit.sources();
              kit.log("status", "Read the description of the change.");
              await kit.check(["tested"], {
                label: "Look for a test",
                evidence: sources,
                by: kit.rule(() => {
                  const body = sources.flatMap(({pages}) => pages).find(({path}) => path === "text");
                  if (!body) return {inconclusive: true, because: "The description is not there."};
                  const quotes = body.text.split("\\n").map((quote, row) =>
                    ({source: body.source, revision: body.revision, from: row + 1, to: row + 1, quote}));
                  return {answer: "met", because: "The change includes a test for a late read.", quotes};
                }),
              });
            }) satisfies Method;
            """;

    private static final String STOPS = """
            import type { Method } from "@hephaestus/workflow";

            export default (async (kit) => {
              const sources = await kit.sources();
              if (sources.length > 0) throw new Error("failed branch");
              await kit.check(["tested"], {
                label: "Look for a test",
                evidence: sources,
                by: kit.rule(() => ({inconclusive: true, because: "There is nothing to read."})),
              });
            }) satisfies Method;
            """;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData monitored;

    @Autowired
    private PublishedCriteria published;

    @Autowired
    private ReviewWorkflows workflows;

    @Autowired
    private ReviewService service;

    @Autowired
    private RuntimeStarts starts;

    @Autowired
    private ReviewRequestTransactions transactions;

    @Autowired
    private ReviewRunRepository runs;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private SourceOperations sources;

    @ParameterizedTest
    @ValueSource(strings = {"record", "dispatch"})
    void shouldRefuseACallbackWhenTheWorkerCredentialIsMissing(
            String operation, @Value("${hephaestus.runtime.port}") int callback) {
        WebTestClient.bindToServer()
                .baseUrl("http://127.0.0.1:" + callback)
                .build()
                .post()
                .uri("/internal/runtime/" + operation)
                .bodyValue(Map.of())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Autowired
    private RuntimeClient runtimeClient;

    @Autowired
    private RunHistory history;

    @Autowired
    private WebTestClient http;

    @Autowired
    private OpenWork openWork;

    @Autowired
    private JsonMapper json;

    @Test
    void shouldStoreTheAnswerWithItsQuotesWhenTheOtherWorkflowStops() {
        var scenario = monitored.of(data.scenario());
        long workspace = scenario.workspace().getId();
        OrganizationJobs.workspace(workspace).call(() -> {
            reviewed(scenario);
            return true;
        });
    }

    private void reviewed(ReviewIntegrationData.Scenario scenario) {
        long workspace = scenario.workspace().getId();
        long author = Objects.requireNonNull(scenario.account().getId());
        long item = scenario.item().getId();
        fixtureRows.update(
                "UPDATE github.pull_request SET title='A late read no longer fails the check', body=?,"
                        + " node_id='PR_' || id WHERE id=?",
                DESCRIPTION,
                StoredWorkFixtures.mirrorId(jdbc, workspace, item));
        giveRepositoryAccess(workspace);
        fixtureRows.update("UPDATE account SET ai_choice='CLOUD', ai_choice_at=now() WHERE id=?", author);
        String criteria = """
                    {"name":"Tests of a change","on":{"item":"pull_request","events":[]},
                     "reads":[{"partType":"text","required":true}],
                     "criteria":[{"key":"tested","question":"Does a test cover the change?",
                       "expectation":"A test covers it.",
                       "instructions":"Read the description.","basis":[{"kind":"PRACTICE","practice":"%s"}],
                       "responsible":{"scope":"ITEM","role":"author"},"form":"DECISION",
                       "options":[
                         {"key":"not_met","label":"No test","description":"No test covers it.","interpretation":"NOT_MET"},
                         {"key":"met","label":"Tested","description":"A test covers it.","interpretation":"MET"}]}]}
                    """.formatted(scenario.practice().key());
        publish(workspace, author, "answers", criteria, ANSWERS);
        publish(workspace, author, "stops", criteria, STOPS);
        when(budget.canRequest(workspace)).thenReturn(true);
        when(models.models(eq(workspace), anyList()))
                .thenReturn(List.of(new BoundModelSlot(
                        "review",
                        ModelKind.CHAT,
                        new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test", null, Map.of()))));
        var review = service.request(ReviewRequest.builder()
                .workspaceId(workspace)
                .itemId(item)
                .origin(ReviewOrigin.REQUEST)
                .kind(ReviewKind.ITEM)
                .requestedById(author)
                .workflows(List.of("answers", "stops"))
                .build());
        var started = transactions.writeOfWorkspace(workspace, () -> {
            assertThat(reviews.findByIdAndWorkspaceId(review, workspace)
                            .orElseThrow()
                            .getSealedAt())
                    .isNull();
            return runs.findByWorkspaceIdAndReviewId(workspace, review).stream()
                    .map(ReviewRun::getRunId)
                    .toList();
        });
        assertThat(started).as("one run for each Workflow").hasSize(2);
        capture(workspace, author, item, review, started);

        started.forEach(run -> starts.start(workspace, run));
        // The workspace is bound to this thread.
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(60))
                .until(() -> transactions.writeOfWorkspace(
                        workspace,
                        () -> runs.findByWorkspaceIdAndReviewId(workspace, review).stream()
                                .allMatch(run -> run.getEndedAt() != null)));

        transactions.writeOfWorkspace(workspace, () -> {
            assertThat(reviews.findByIdAndWorkspaceId(review, workspace)
                            .orElseThrow()
                            .getStatus())
                    .isEqualTo(ReviewStatus.PARTIAL);
            assertThat(jdbc.queryForObject("""
                            SELECT r.sealed_at = min(c.recorded_at)
                            FROM review r JOIN reviews.review_check c
                              ON c.workspace_id = r.workspace_id AND c.review_id = r.id
                            WHERE r.workspace_id = ? AND r.id = ?
                            GROUP BY r.sealed_at
                            """, Boolean.class, workspace, review))
                    .as("Finishing a partial review keeps the time of its first answer")
                    .isTrue();
            assertThat(workflows.of(workspace, review))
                    .extracting(
                            ReviewWorkflows.Selected::key,
                            ReviewWorkflows.Selected::state,
                            ReviewWorkflows.Selected::reason)
                    .containsExactlyInAnyOrder(
                            tuple("answers", ReviewWorkflowState.ANSWERED, null),
                            tuple("stops", ReviewWorkflowState.WITHHELD, "WORKFLOW_FAILED"));
            return true;
        });
        assertThat(fixtureRows.queryForList(
                        "SELECT what FROM item_news WHERE workspace_id=? AND item_id=? AND news_id=?",
                        String.class,
                        workspace,
                        item,
                        "review started:" + review))
                .containsExactly("review started");

        assertThat(fixtureRows.queryForList(
                        "SELECT option_key||': '||explanation FROM reviews.review_check WHERE workspace_id=? AND review_id=?",
                        String.class,
                        workspace,
                        review))
                .containsExactly("met: The change includes a test for a late read.");
        assertThat(fixtureRows.queryForList(
                        "SELECT e.quote FROM reviews.evidence e JOIN reviews.review_check c ON c.id=e.check_id"
                                + " WHERE c.workspace_id=? AND c.review_id=?",
                        String.class,
                        workspace,
                        review))
                .containsExactlyInAnyOrderElementsOf(DESCRIPTION.lines().toList());

        var opening = AopTestUtils.<OpenWork>getUltimateTargetObject(openWork);
        doReturn(true).when(opening).opens(eq(workspace), any(), eq(item));
        signedIn(author, () -> shouldOpenTheStepsOnlyWithTheWork(scenario, author, item, review, opening));
    }

    /** The Review is about the author alone, so that person opens its runs while the tool of the work opens the work. */
    private void shouldOpenTheStepsOnlyWithTheWork(
            ReviewIntegrationData.Scenario scenario, long author, long item, UUID review, OpenWork opening) {
        long workspace = scenario.workspace().getId();
        var mine = http.get()
                .uri(
                        "/workspaces/{workspace}/evaluation/traces/mine/{review}",
                        scenario.workspace().getWorkspaceSlug(),
                        review)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody();
        assertThat(Objects.requireNonNull(mine)
                        .required("live")
                        .required("workflows")
                        .valueStream()
                        .map(row -> row.required("key").asString()))
                .containsExactlyInAnyOrder("answers", "stops");
        var visible = mine.required("runs")
                .valueStream()
                .map(row -> UUID.fromString(row.required("run").asString()))
                .toList();
        assertThat(visible).hasSize(2);
        var reader = RunHistory.Reader.of(workspace, PersonActFixture.self(author), true, () -> false);
        var steps = visible.stream()
                .flatMap(run -> history.events(reader, run, null, 100).content().stream()
                        .map(RunEventDTO::detailId)
                        .filter(Objects::nonNull)
                        .limit(1)
                        .map(step -> Map.entry(run, step)))
                .toList();
        assertThat(steps).isNotEmpty();
        var step = steps.getFirst();
        assertThat(history.step(reader, step.getKey(), step.getValue()).state()).isEqualTo("available");
        doReturn(false).when(opening).opens(eq(workspace), any(), eq(item));
        assertThatThrownBy(() -> history.events(reader, step.getKey(), null, 100))
                .isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> history.step(reader, step.getKey(), step.getValue()))
                .isInstanceOf(EntityNotFoundException.class);
        doReturn(true).when(opening).opens(eq(workspace), any(), eq(item));
        var staff = RunHistory.Reader.of(workspace, PersonActFixture.self(author), false, () -> true);
        assertThatThrownBy(() -> history.step(staff, step.getKey(), step.getValue()))
                .isInstanceOf(EntityNotFoundException.class);
    }

    private static void signedIn(long account, Runnable reads) {
        var previous = SecurityContextHolder.getContext();
        var actor = SecurityContextHolder.createEmptyContext();
        actor.setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject(Long.toString(account))
                .build()));
        SecurityContextHolder.setContext(actor);
        try {
            reads.run();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private void giveRepositoryAccess(long workspace) {
        fixtureRows.update(
                "UPDATE github.connected_repository SET repository_visibility_confirmed_at=now(),"
                        + " public_observation_at=now(), "
                        + WorkspaceTestFixtures.WITH_CURRENT_ACCESS + " WHERE workspace_id=?",
                workspace);
    }

    private void publish(long workspace, long author, String workflow, String criteria, String method) {
        var compiled =
                runtimeClient.compile(workspace, author, workflow, method, json.readTree(criteria), json.readTree("""
                {"inputs":["text"],"roles":[],"kinds":["github.pull_request"],"partTypes":["text"],"relations":[]}
                """));
        published.publish(workspace, workflow, 1, criteria, json.writeValueAsString(compiled));
    }

    /** The source of the item answers with its version. The Workflow then reads the stored description. */
    private void capture(long workspace, long author, long item, UUID review, List<UUID> started) {
        var audience = ReviewAudience.PERSONAL;
        long account = ReviewKind.ITEM.evidenceReader(audience, author);
        var owner = new SourceOperations.Access(workspace, account, "review", review.toString(), 1, audience.name());
        var readers = Stream.concat(
                        Stream.of(owner),
                        started.stream()
                                .map(run -> new SourceOperations.Access(
                                        workspace, account, "run", run.toString(), 1, audience.name())))
                .toList();
        String work = Long.toString(item);
        var dependencies = List.of("diff/" + work);
        when(sources.capture(eq(owner), eq(work), anyString())).thenAnswer(call -> {
            String revision = call.getArgument(2);
            var now = Instant.now();
            return Optional.of(new SourceOperations.Snapshot(
                    revision, now, now.plusSeconds(600), dependencies, List.of(author), List.of(), "receipt"));
        });
        when(sources.permits(any(), eq(work), anyString(), eq(dependencies)))
                .thenAnswer(call -> readers.contains(call.getArgument(0)));
        when(sources.permitsReader(any(), eq(author), eq(work), anyString(), eq(dependencies)))
                .thenReturn(true);
    }
}
