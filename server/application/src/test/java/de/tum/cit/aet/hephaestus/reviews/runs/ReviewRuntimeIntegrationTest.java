package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.spi.ModelKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OpenWork;
import de.tum.cit.aet.hephaestus.context.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.context.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.context.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.context.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.learning.catalog.BundledPracticeCatalogLoader;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.contract.ChecksAdmitted;
import de.tum.cit.aet.hephaestus.reviews.model.Evidence;
import de.tum.cit.aet.hephaestus.reviews.review.AbstractCheckAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewDetailQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.ReviewCheckDetails;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.OwnItemTraceQueryService;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.ApplicationListener;
import org.springframework.context.PayloadApplicationEvent;
import org.springframework.context.event.ApplicationEventMulticaster;
import org.springframework.core.io.ClassPathResource;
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
    // A fixed answer for the public change in hephaestus-build/Hephaestus#6891. No model evaluates the diff.
    private record Change(String base, String head, String title, Map<String, String> diffs) {}

    private static final String WORKFLOW = """
        export const meta = {name: "Check the change", inputs: ["change"], roles: {}};
        export default async ({targets, each, read, log}) => each("check", targets, async target => {
          if (target.practice.key === "second-check") {
            log("failure", "The second check stopped before it could read the change.");
            throw new Error("failed branch");
          }
          const {pages} = await read("change", {op: "source", scope: "change"});
          log("status", "Read the change to scripts/check-story-plays.ts and its test.");
          const cite = (path, line, count) => {
            const {source, revision, text} = pages.find(page => page.path === path);
            const lines = text.split("\\n");
            const start = lines.findIndex(row => row.startsWith(line + "\\t+"));
            return {source, revision, from: start + 1, to: start + count,
              quote: lines.slice(start, start + count).join("\\n")};
          };
          return {kind: "check", judgment: {
            outcome: "MET", summary: "The change includes a test for a late read.",
            evidence: [{kind: "observed", statement: "The test checks that a settled read still decides the story.",
              quotes: [cite("scripts/check-story-plays.ts", 355, 1),
                cite("scripts/check-story-plays.test.ts", 386, 2)]}]
          }};
        });
        """;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData monitored;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private PracticeRepository practices;

    @Autowired
    private ReviewService service;

    @Autowired
    private RuntimeStarts starts;

    @Autowired
    private ReviewRequestTransactions transactions;

    @Autowired
    private ReviewRunRepository runs;

    @Autowired
    private ReviewTargetRepository targets;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private CheckRepository checks;

    @Autowired
    private EvidenceRepository evidence;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private ApplicationEventMulticaster multicaster;

    @Autowired
    private SourceOperations sources;

    @Test
    void shouldRefuseACallbackWhenTheWorkerCredentialIsMissing(@Value("${hephaestus.runtime.port}") int callback) {
        WebTestClient.bindToServer()
                .baseUrl("http://127.0.0.1:" + callback)
                .build()
                .post()
                .uri("/internal/runtime/record")
                .bodyValue(Map.of())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private RuntimeClient runtimeClient;

    @Autowired
    private ReviewCheckDetails checkDetails;

    @Autowired
    private RunHistory history;

    @Autowired
    private ReviewDetailQueryService details;

    @Autowired
    private OwnItemTraceQueryService own;

    @Autowired
    private OpenWork openWork;

    @Autowired
    private JsonMapper json;

    @Autowired
    private BundledPracticeCatalogLoader catalog;

    @Test
    void shouldAcceptTheCitedResultWhenTheOtherPracticeFails() throws IOException {
        exercise(ReviewAudience.PERSONAL);
    }

    @Test
    void shouldOpenTheOperationalReviewWhenTheOtherPracticeFails() throws IOException {
        exercise(ReviewAudience.OPERATIONAL);
    }

    private void exercise(ReviewAudience audience) throws IOException {
        var change = json.readValue(new ClassPathResource("reviews/6891.json").getContentAsByteArray(), Change.class);
        var practice = catalog.catalog().practices().stream()
                .filter(entry -> entry.slug().equals("ships-tests-with-the-change"))
                .findFirst()
                .orElseThrow()
                .definition();
        var scenario = monitored.of(data.scenario(practice.definition()));
        fixtureRows.update(
                "UPDATE github.pull_request SET base_sha=?, head_sha=?, title=?, body='' WHERE id=?",
                change.base(),
                change.head(),
                change.title(),
                StoredWorkFixtures.mirrorId(
                        jdbc, scenario.workspace().getId(), scenario.item().getId()));
        long workspace = scenario.workspace().getId();
        long author = Objects.requireNonNull(scenario.account().getId());
        long item = scenario.item().getId();
        var first = scenario.practice();
        first.setFeedbackMode(FeedbackMode.AUTOMATIC);
        practices.saveAndFlush(first);
        var second = versions.create(new PracticeVersionService.NewPractice(
                workspace, "second-check", first.getKind(), DefinitionTestFixtures.definition(), null, 1, author));
        second.setFeedbackMode(FeedbackMode.AUTOMATIC);
        practices.saveAndFlush(second);
        fixtureRows.update("UPDATE account SET ai_choice='CLOUD', ai_choice_at=now() WHERE id=?", author);
        var graph = publish(workspace, author);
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
                .audience(audience)
                .requestedById(author)
                .practiceIds(List.of(first.getId(), second.getId()))
                .build());
        var assignments =
                transactions.writeOfWorkspace(workspace, () -> runs.findByWorkspaceIdAndReviewId(workspace, review));
        assertThat(assignments).hasSize(1);
        var run = assignments.getFirst().getRunId();
        var permitted = supplyDiff(workspace, author, item, review, run, change, audience);

        // The check was flushed by the writer. Its inserting transaction must also publish the event.
        var atomic = new AtomicBoolean();
        ApplicationListener<ApplicationEvent> publication = message -> {
            if (message instanceof PayloadApplicationEvent<?> payload
                    && payload.getPayload() instanceof ChecksAdmitted event
                    && event.reviewId().equals(review)
                    && !event.checks().isEmpty()) {
                atomic.set(Boolean.TRUE.equals(fixtureRows.queryForObject(
                        """
                            SELECT xmin = pg_current_xact_id()::xid FROM review_check
                            WHERE workspace_id=? AND review_id=? AND id=?
                            """,
                        Boolean.class,
                        workspace,
                        review,
                        event.checks().getFirst().checkId())));
            }
        };
        multicaster.addApplicationListener(publication);
        try {
            starts.start(workspace, run);
            await().atMost(Duration.ofSeconds(30))
                    .until(() -> transactions.writeOfWorkspace(
                            workspace,
                            () -> runs.findByWorkspaceIdAndRunId(workspace, run)
                                            .orElseThrow()
                                            .getEndedAt()
                                    != null));
        } finally {
            multicaster.removeApplicationListener(publication);
        }
        transactions.writeOfWorkspace(workspace, () -> {
            var assignment = runs.findByWorkspaceIdAndRunId(workspace, run).orElseThrow();
            assertThat(assignment.getStartAckAt()).isNotNull();
            assertThat(fixtureRows.queryForObject(
                            "SELECT event->>'kind' FROM run_event WHERE workspace_id=? AND run_id=? AND position=?",
                            String.class,
                            workspace,
                            run,
                            assignment.getLastPosition()))
                    .isEqualTo("end");
            assertThat(reviews.findByIdAndWorkspaceId(review, workspace)
                            .orElseThrow()
                            .getStatus())
                    .isEqualTo(ReviewStatus.PARTIAL);
            var closed = targets.findByWorkspaceIdAndReviewIdOrderById(workspace, review);
            assertThat(closed)
                    .extracting(ReviewTarget::getPracticeId)
                    .containsExactlyInAnyOrder(first.getId(), second.getId());
            assertThat(closed)
                    .allSatisfy(target -> assertThat(target.getClosedAt()).isNotNull());
            var failed = closed.stream()
                    .filter(t -> t.getPracticeId() == second.getId())
                    .findFirst()
                    .orElseThrow();
            assertThat(failed.getCheckId()).isNull();
            assertThat(failed.getReason()).isEqualTo("WORKFLOW_FAILED");
            assertThat(events.of(ChecksAdmitted.class, ChecksAdmitted::reviewId, review))
                    .flatMap(ChecksAdmitted::withoutCheck)
                    .containsExactly(new ChecksAdmitted.WithoutCheck(
                            Objects.requireNonNull(second.getId()),
                            failed.getPracticeVersionId(),
                            failed.getPerson(),
                            failed.getRole(),
                            "WORKFLOW_FAILED"));
            assertThat(fixtureRows.queryForList(
                            "SELECT what FROM item_news WHERE workspace_id=? AND item_id=? AND news_id=?",
                            String.class,
                            workspace,
                            item,
                            "review started:" + review))
                    .containsExactly("review started");
            var accepted = closed.stream()
                    .filter(t -> t.getPracticeId() == first.getId())
                    .findFirst()
                    .orElseThrow();
            assertThat(accepted.getReason()).isNull();
            assertThat(checks.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(workspace, review))
                    .singleElement()
                    .satisfies(check -> {
                        assertThat(check.getId()).isEqualTo(accepted.getCheckId());
                        assertThat(check.getPracticeId()).isEqualTo(first.getId());
                        assertThat(check.getAboutAccountId()).isEqualTo(author);
                        assertThat(check.getItemId()).isEqualTo(item);
                        assertThat(check.getOutcome()).isEqualTo(CheckOutcome.MET);
                        var quotes = evidence.findByWorkspaceIdAndCheckIdInOrderByCheckIdAscOrdinalAsc(
                                workspace, List.of(check.getId()));
                        assertThat(quotes)
                                .extracting(Evidence::getQuote)
                                .containsExactlyInAnyOrder(
                                        "355\t+\t\tif (snapshot === TIMED_OUT) {",
                                        "386\t+\tconst settled = await awaitOutcome(lateRead([rendered, finished]),"
                                                + " STORY, 20, 5);\n"
                                                + "387\t+\tassert.equal(settled.outcome, \"passed\");");
                        assertThat(quotes).allSatisfy(quote -> {
                            assertThat(quote.getRevision()).isEqualTo(change.head());
                            assertThat(quote.getSourceDigest())
                                    .as("the source that the quote was verified in")
                                    .isNotNull();
                        });
                        assertThat(events.of(ChecksAdmitted.class, ChecksAdmitted::reviewId, review))
                                .as("one notice for each closed target")
                                .hasSize(2)
                                .filteredOn(event -> event.withoutCheck().isEmpty())
                                .singleElement()
                                .satisfies(event -> {
                                    assertThat(event.runId()).isEqualTo(run);
                                    assertThat(event.checks()).singleElement().satisfies(admitted -> {
                                        assertThat(admitted.checkId()).isEqualTo(check.getId());
                                        assertThat(admitted.aboutAccountId()).isEqualTo(author);
                                    });
                                });
                    });
            assertThat(atomic)
                    .as("The transaction that wrote the check also published ChecksAdmitted")
                    .isTrue();
            return true;
        });
        // The tool of the work decides this check, and each tool tests it. Here a person can open the work or not.
        var opening = AopTestUtils.<OpenWork>getUltimateTargetObject(openWork);
        doReturn(true).when(opening).opens(eq(workspace), any(), eq(item));
        if (audience == ReviewAudience.OPERATIONAL) {
            var reader = RunHistory.Reader.of(workspace, PersonActFixture.self(author), null, () -> true);
            assertThat(details.detailForRequester(workspace, review, author).runs())
                    .isEmpty();
            assertThatThrownBy(() -> history.events(reader, run, null, 1)).isInstanceOf(EntityNotFoundException.class);
            fixtureRows.update(
                    "UPDATE github.connected_repository SET repository_visibility_confirmed_at=now(),"
                            + " public_observation_at=now(), "
                            + WorkspaceTestFixtures.WITH_CURRENT_ACCESS + " WHERE workspace_id=?",
                    workspace);
            var previous = SecurityContextHolder.getContext();
            var actor = SecurityContextHolder.createEmptyContext();
            actor.setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("test")
                    .header("alg", "none")
                    .subject(Long.toString(author))
                    .build()));
            SecurityContextHolder.setContext(actor);
            UUID check;
            try {
                check = ReviewRunFixture.export(
                        json, details, checkDetails, history, workspace, author, review, run, graph);
                permitted.set(false);
                var hidden = checkDetails.check(workspace, check, author);
                assertThat(hidden.evidenceHidden()).isTrue();
                assertThat(hidden.summary()).isNull();
                assertThat(hidden.evidence()).isNull();
                permitted.set(true);
                assertThat(checkDetails.check(workspace, check, author).evidenceHidden())
                        .isFalse();
            } finally {
                SecurityContextHolder.setContext(previous);
            }
            var step = history.events(reader, run, null, 100).content().stream()
                    .map(RunEventDTO::detailId)
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElseThrow();
            var target = details.detailForRequester(workspace, review, author)
                    .outcomes()
                    .getFirst()
                    .target();
            transactions.writeOfWorkspace(workspace, () -> {
                publisher.publishEvent(new SourceErased(workspace, "diff/" + item));
                return true;
            });
            assertThat(details.detailForRequester(workspace, review, author).outcomes())
                    .isEmpty();
            assertThatThrownBy(() -> history.events(reader, run, null, 1)).isInstanceOf(EntityNotFoundException.class);
            assertThat(history.step(reader, run, step)).isEqualTo(new RunDetailDTO("deleted", null));
            assertThatThrownBy(() -> checkDetails.check(workspace, check, author))
                    .isInstanceOf(EntityNotFoundException.class);
            assertThat(history.evidence(reader, run, target)).isEqualTo(new RunDetailDTO("deleted", null));
        } else {
            var detail = details.detailForRequester(workspace, review, author);
            assertThat(detail.outcomes()).isEmpty();
            assertThat(detail.runs()).isEmpty();
            fixtureRows.update(
                    "UPDATE github.connected_repository SET repository_visibility_confirmed_at=now(),"
                            + " public_observation_at=now(), "
                            + WorkspaceTestFixtures.WITH_CURRENT_ACCESS + " WHERE workspace_id=?",
                    workspace);
            var previous = SecurityContextHolder.getContext();
            var actor = SecurityContextHolder.createEmptyContext();
            actor.setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("test")
                    .header("alg", "none")
                    .subject(Long.toString(author))
                    .build()));
            SecurityContextHolder.setContext(actor);
            try {
                var mine = own.followed(workspace, review);
                assertThat(mine.runs()).extracting(RunSummaryDTO::run).containsExactly(run);
                assertThat(mine.outcomes())
                        .extracting(RunOutcomeDTO::state)
                        .containsExactlyInAnyOrder("check", "unchecked");
                assertThat(mine.outcomes())
                        .allSatisfy(row -> assertThat(row.practiceName()).isNotBlank());
                assertThat(mine.checks()).hasSize(1);
                var reader = RunHistory.Reader.of(workspace, PersonActFixture.self(author), review, () -> false);
                var step = history.events(reader, run, null, 100).content().stream()
                        .map(RunEventDTO::detailId)
                        .filter(Objects::nonNull)
                        .findFirst()
                        .orElseThrow();
                assertThat(history.step(reader, run, step).state()).isEqualTo("available");
                doReturn(false).when(opening).opens(eq(workspace), any(), eq(item));
                assertThatThrownBy(() -> history.events(reader, run, null, 100))
                        .isInstanceOf(EntityNotFoundException.class);
                assertThatThrownBy(() -> history.step(reader, run, step)).isInstanceOf(EntityNotFoundException.class);
                doReturn(true).when(opening).opens(eq(workspace), any(), eq(item));
                assertThatThrownBy(() -> history.step(
                                RunHistory.Reader.of(workspace, PersonActFixture.self(author), null, () -> true),
                                run,
                                step))
                        .isInstanceOf(EntityNotFoundException.class);
            } finally {
                SecurityContextHolder.setContext(previous);
            }
        }
    }

    private JsonNode publish(long workspace, long author) {
        var compiled = runtimeClient.compile(workspace, author, "default", WORKFLOW, json.readTree("""
                {"inputs":["change"],"roles":[],"kinds":["github.pull_request"],"parts":["record"],"relations":[]}
                """));
        var digest = CanonicalDigest.sha256Hex(compiled.required("source").asString());
        transactions.writeOfWorkspace(
                workspace,
                () -> fixtureRows.update(
                        """
                    WITH published AS (
                        INSERT INTO workflow_version(workspace_id, workflow_key, version, digest, files, runtime_package, created_at)
                        SELECT ?, 'default', COALESCE(MAX(version), 0) + 1, ?, jsonb_build_object('workflow.ts', ?::text),
                            ?::jsonb, now()
                        FROM workflow_version WHERE workspace_id=? AND workflow_key='default'
                        RETURNING workspace_id, workflow_key, id
                    )
                    INSERT INTO workflow_head(workspace_id, workflow_key, active_version_id, setting_revision)
                    SELECT workspace_id, workflow_key, id, 1 FROM published
                    ON CONFLICT (workspace_id, workflow_key) DO UPDATE
                    SET active_version_id=EXCLUDED.active_version_id, setting_revision=workflow_head.setting_revision + 1
                    """, workspace, digest, WORKFLOW, json.writeValueAsString(compiled), workspace));
        return compiled.required("graph");
    }

    private AtomicBoolean supplyDiff(
            long workspace, long author, long item, UUID review, UUID run, Change change, ReviewAudience audience) {
        var owner = new SourceOperations.Access(workspace, author, "review", review.toString(), 1, audience.name());
        var reader = new SourceOperations.Access(workspace, author, "run", run.toString(), 1, audience.name());
        String work = Long.toString(item);
        var dependencies = List.of("diff/" + work);
        var entries = change.diffs().entrySet().stream()
                .map(diff -> new SourceOperations.Entry(
                        diff.getKey(),
                        change.head(),
                        diff.getKey(),
                        diff.getValue(),
                        null,
                        change.base(),
                        null,
                        List.of(),
                        new SourceKind("scm.pull-request.diff"),
                        CitationSide.NEW,
                        List.of()))
                .toList();
        when(sources.capture(eq(owner), eq(work), anyString())).thenAnswer(call -> {
            String revision = call.getArgument(2);
            var now = Instant.now();
            return Optional.of(new SourceOperations.Snapshot(
                    revision,
                    now,
                    now.plusSeconds(600),
                    dependencies,
                    List.of(author),
                    List.of(new SourceOperations.Section("change", "complete", entries, List.of())),
                    "receipt"));
        });
        var permitted = new AtomicBoolean(true);
        when(sources.permits(any(), eq(work), anyString(), eq(dependencies)))
                .thenAnswer(call -> permitted.get() && List.of(owner, reader).contains(call.getArgument(0)));
        return permitted;
    }
}
