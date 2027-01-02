package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Spot;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Answer;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Claim;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Coverage;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Output;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Place;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewQuestionsDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewQuestionsDTO.OpenFindingDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewQuestionsDTO.QuestionCheckDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries.Scope;
import de.tum.cit.aet.hephaestus.reviews.evidence.ReviewEvidence.Proof;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAdmission;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter.Measurement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

@OwnerScope.StoredOwnerOperation
class StaffReviewReadCostIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {
    private static final Scope EVERYONE = new Scope(false, null);
    private static final Instant SINCE = Instant.now().minus(90, ChronoUnit.DAYS);
    private static final String WORKFLOW = "review-comments";
    private static final String QUESTION = """
        {"key":"clarity-%1$d","question":"Is comment %1$d clear?",
         "expectation":"Say what to change.","instructions":"Judge the comment.",
         "subject":"comment","responsible":{"scope":"SUBJECT","role":"author"},
         "basis":[{"kind":"PRACTICE","practice":"%2$s"}],"learning":["%2$s"],"form":"RUBRIC","options":[
           {"key":"unclear","label":"Unclear","description":"It does not.","interpretation":"NOT_MET"},
           {"key":"clear","label":"Clear","description":"It does.","interpretation":"MET"}]}
        """;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private PublishedCriteria published;

    @Autowired
    private MonitoredPullRequestData monitored;

    @Autowired
    private ReviewAdmission admission;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private QuestionRepository rows;

    @Autowired
    private CheckSummaryRepository summaries;

    @Autowired
    private SqlStatementCounter sql;

    @Autowired
    private CheckReaders.Snapshot snapshot;

    @Autowired
    private SqlRequestTrace requests;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private WebTestClient http;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private Scenario scenario;
    private long workspace;
    private long reader;
    private long writer;
    private long account;
    private long entry;
    private final List<UUID> reviews = new ArrayList<>();

    @Override
    public long serviceWorkspaceId() {
        return workspace;
    }

    @BeforeEach
    void openWorkToAnotherMember() {
        scenario = monitored.of(data.scenario());
        workspace = scenario.workspace().getId();
        reader = Objects.requireNonNull(data.member(workspace).getId());
        account = Objects.requireNonNull(scenario.account().getId());
        entry = scenario.practice().id();
        writer = author(account);
        assertThat(jdbc.update("""
                UPDATE github.connected_repository SET visibility_class='WORKSPACE',proof_state='PROVEN',
                    proof_reason='PUBLIC_ON_PROVIDER',repository_visibility_confirmed_at=statement_timestamp(),
                    public_observation_at=statement_timestamp(),%s WHERE workspace_id=?
                """.formatted(WITH_CURRENT_ACCESS), workspace)).isPositive();
    }

    @Test
    void shouldReadTwoAndThirtyTwoVisibleAnswersFindingsAndQuestionsAtTheSameCost() {
        var first = publish(1, 2);
        long question = first.criterion("clarity-1").id();
        addReview(first);
        addReview(first);
        var small = costs(question, 2);
        while (reviews.size() < 31) addReview(first);
        // Keep the first question. The last review also answers thirty new questions about the same practice.
        addReview(publish(2, 32));
        assertThat(costs(question, 32)).containsExactlyInAnyOrderEntriesOf(small);
    }

    private Map<String, Long> costs(long question, int count) {
        var costs = new LinkedHashMap<String, Long>();
        var answers = repository(() -> rows.answers(workspace, reader, EVERYONE, question, SINCE, null, 33));
        assertThat(answers.value())
                .extracting(QuestionRepository.Answer::review)
                .containsExactlyInAnyOrderElementsOf(reviews);
        costs.put("answers", indexed(answers));
        var pieces = repository(() -> summaries.pieces(workspace, reader, EVERYONE, SINCE));
        assertThat(pieces.value().stream()
                        .map(piece -> piece.question().criterion())
                        .distinct())
                .hasSize(count);
        costs.put("questions", indexed(pieces));
        var shown = get("questions?work=EVERYONE", new ParameterizedTypeReference<ReviewQuestionsDTO>() {});
        assertThat(shown.value().questions()).hasSize(count);
        costs.put("questions over HTTP", indexed(shown));
        var page = get(
                "questions/" + question + "/checks?work=EVERYONE&size=32",
                new ParameterizedTypeReference<CursorPageDTO<QuestionCheckDTO>>() {});
        assertThat(page.value().content())
                .extracting(QuestionCheckDTO::reviewId)
                .containsExactlyInAnyOrderElementsOf(reviews);
        costs.put("answers over HTTP", indexed(page));
        for (boolean filtered : List.of(false, true)) {
            var findings = repository(
                    () -> rows.findings(workspace, reader, EVERYONE, filtered ? Set.of(entry) : null, SINCE, null, 33));
            assertThat(findings.value())
                    .extracting(QuestionRepository.Finding::review)
                    .containsExactlyInAnyOrderElementsOf(reviews);
            String filter = filtered ? "&entry=" + scenario.practice().key() : "";
            costs.put("findings" + filter, indexed(findings));
            var visible = get(
                    "findings?work=EVERYONE&size=32" + filter,
                    new ParameterizedTypeReference<CursorPageDTO<OpenFindingDTO>>() {});
            assertThat(visible.value().content())
                    .extracting(OpenFindingDTO::reviewId)
                    .containsExactlyInAnyOrderElementsOf(reviews);
            costs.put("findings over HTTP" + filter, indexed(visible));
        }
        return costs;
    }

    private <T> Measurement<T> repository(Supplier<T> read) {
        return snapshot.read(() -> sql.measure(read));
    }

    private long indexed(Measurement<?> read) {
        assertThat(plans.fullScans(read.sql())).isEmpty();
        assertThat(plans.indexScans(read.sql())).isNotEmpty();
        return read.statements();
    }

    private <T> Measurement<T> get(String path, ParameterizedTypeReference<T> type) {
        return requests.measure(
                http,
                client -> Objects.requireNonNull(client.get()
                        .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/reviews/" + path)
                        .headers(h -> h.setBearerAuth("mock-jwt-member-" + reader))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(type)
                        .returnResult()
                        .getResponseBody()));
    }

    private PublishedCriteria.Published publish(int version, int count) {
        String questions = IntStream.rangeClosed(1, count)
                .mapToObj(i -> QUESTION.formatted(i, scenario.practice().key()))
                .collect(Collectors.joining(","));
        return published.publish(workspace, WORKFLOW, version, """
            {"name":"Review comments","reads":[{"partType":"comment","required":true}],"criteria":[%s]}
            """.formatted(questions));
    }

    private void addReview(PublishedCriteria.Published workflow) {
        if (!reviews.isEmpty()) scenario = monitored.another(scenario);
        reviews.add(transaction(() -> {
            var at = Instant.now();
            var review = data.activeReview(scenario, account, ReviewStatus.RUNNING, at, null);
            long item = scenario.item().getId();
            var run = data.run(workspace, review.getId(), at, at, null);
            items.lock(workspace, item);
            var by = new CriterionChecks.By(
                    workspace,
                    review.getId(),
                    run,
                    WORKFLOW,
                    workflow.version(),
                    item,
                    Objects.requireNonNull(review.getItemVersion()),
                    review.getOrderedAt(),
                    Set.of());
            var place = new Place("comment", "1");
            String digest = CanonicalDigest.sha256Hex("Fix this.");
            var proof = new Proof(
                    "LOCATION",
                    false,
                    item,
                    null,
                    "v1",
                    "comment",
                    "1",
                    null,
                    1,
                    1,
                    "Fix this.",
                    "On line 4: ",
                    null,
                    digest,
                    null,
                    null,
                    null,
                    List.of(writer));
            var coverage = new ArrayList<Coverage>();
            var answers = new ArrayList<Answer>();
            for (var criterion : workflow.questions().all()) {
                boolean unclear = criterion.key().equals("clarity-1");
                String option = unclear ? "unclear" : "clear";
                coverage.add(new Coverage(criterion.id(), criterion.versionId(), true, List.of(place), List.of()));
                answers.add(new Answer(
                        UUID.randomUUID(),
                        criterion.id(),
                        criterion.versionId(),
                        "RUBRIC",
                        place,
                        null,
                        "ANSWERED",
                        null,
                        option,
                        null,
                        null,
                        null,
                        at,
                        List.of(writer),
                        List.of(new Output(
                                "MODEL",
                                "judge",
                                null,
                                "call",
                                "ANSWERED",
                                option,
                                null,
                                null,
                                0.9,
                                0.8,
                                List.of(0.2, 0.8))),
                        List.of(proof),
                        unclear ? List.of(1) : List.of()));
            }
            String slug = scenario.practice().key();
            var claim = new Claim(
                    1,
                    null,
                    "NEGATIVE",
                    "ACTIVE",
                    "The comment does not say what to change.",
                    "MINOR",
                    "The reader has to guess.",
                    List.of(slug),
                    List.of(slug),
                    List.of(proof.asSubject()));
            admission.admit(
                    by,
                    new RunAnswers(coverage, answers, List.of(claim), Map.of(new Spot(item, "comment", "1"), digest)),
                    at);
            return review.getId();
        }));
    }

    private long author(long accountId) {
        return transaction(() -> Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO provider_user(server_id,provider_user_key,provider_team_id)
                SELECT server_id,provider_user_key,provider_team_id FROM identity WHERE account_id=?
                ON CONFLICT (server_id,provider_user_key,provider_team_id) DO UPDATE SET server_id=excluded.server_id
                RETURNING id
                """, Long.class, accountId)));
    }

    private <T> T transaction(Supplier<T> work) {
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofWorkspaceJob(workspace);
            return work.get();
        }));
    }
}
