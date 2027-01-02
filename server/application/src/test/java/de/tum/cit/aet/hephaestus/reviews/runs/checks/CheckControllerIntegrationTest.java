package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.ai.models.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.disputes.reviewoutput.dto.CheckMarkDTO;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;

class CheckControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    @Autowired
    @FixtureSql.Rows
    JdbcClient jdbc;

    @Autowired
    RepositoryReadAccess access;

    @Autowired
    CheckPresentation presentation;

    Scenario scenario;

    long scenarioAccountId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        scenarioAccountId = Objects.requireNonNull(scenario.account().getId());
    }

    String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug();
    }

    WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }

    @Test
    void shouldReturnNoDetailsWhenTheResultOrCitationIsUnavailable() {
        var check = data.check(scenario, CheckOutcome.MET, Instant.now());
        for (String path : List.of(
                UUID.randomUUID() + "/evidence/HEADER",
                check.getId() + "/evidence/CITATION?index=2147483647",
                check.getId() + "/evidence/PROBLEM?problemId=" + UUID.randomUUID(),
                check.getId() + "/evidence/QUESTION?index=-1")) {
            get("/practices/checks/" + path)
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .valueEquals("Cache-Control", "no-store")
                    .expectBody(String.class)
                    .isEqualTo("{\"kind\":\"UNAVAILABLE\"}");
        }
        get("/practices/checks/" + check.getId() + "/evidence/CITATION?index=oops")
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @Test
    void detailUsesDecimalItemAndVersionIds() {
        var r = data.check(scenario, CheckOutcome.MET, Instant.now());
        get("/practices/checks/" + r.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.id")
                .isEqualTo(r.getId().toString())
                .jsonPath("$.reviewId")
                .isEqualTo(r.getReviewId().toString())
                .jsonPath("$.item.id")
                .isEqualTo(Long.toString(r.getItemId()))
                .jsonPath("$.practiceVersionId")
                .isEqualTo(Long.toString(Objects.requireNonNull(r.getPracticeVersionId())))
                .jsonPath("$.outcome")
                .isEqualTo("MET");
    }

    private ReviewCheck capturedCheck(CheckOutcome outcome, Instant at) {
        return data.checkWithCustody(
                scenario,
                outcome,
                at,
                at,
                "version-" + UUID.randomUUID(),
                new HistoryCustody(true, false, List.of(), List.of(), List.of()));
    }

    private void reviewedPullRequest(MonitoredPullRequestData monitored) {
        scenario = monitored.of(scenario);
        long workspaceId = scenario.workspace().getId();
        long connectionId = Objects.requireNonNull(scenario.item().getActingConnectionId());
        int updated = jdbc.sql("""
                UPDATE github.connected_repository SET visibility_class = 'WORKSPACE', proof_state = 'PROVEN',
                    proof_reason = 'PUBLIC_ON_PROVIDER', repository_visibility_confirmed_at = statement_timestamp(),
                    public_observation_at = statement_timestamp(), %s
                WHERE workspace_id = :ws AND connection_id = :connection
                """.formatted(WITH_CURRENT_ACCESS))
                .param("ws", workspaceId)
                .param("connection", connectionId)
                .update();
        assertThat(updated).isOne();
        assertThat(access.features(workspaceId, scenarioAccountId).keySet())
                .extracting(RepositoryReadAccess.Source::connectionId)
                .containsOnly(connectionId);
    }

    @Test
    void shouldShowWhatTheNextResultRecordedOfAProblemWhileItIsUnmarked(
            @Autowired MonitoredPullRequestData monitored, @Autowired CheckMarkService marks) {
        reviewedPullRequest(monitored);
        long ws = scenario.workspace().getId();
        var now = Instant.now();
        var prior = capturedCheck(CheckOutcome.NOT_MET, now.minusSeconds(30));
        var next = capturedCheck(CheckOutcome.MET, now.minusSeconds(20));
        var path = "/practices/checks/" + prior.getId();
        get(path).expectStatus().isOk().expectBody().jsonPath("$.followUps").isEmpty();
        var problem = jdbc.sql("""
            INSERT INTO problem_absence(workspace_id, check_id, problem_id)
            SELECT workspace_id, :next, problem_id
            FROM finding WHERE workspace_id=:ws AND check_id=:prior RETURNING problem_id
            """)
                .param("ws", ws)
                .param("prior", prior.getId())
                .param("next", next.getId())
                .query(UUID.class)
                .single();
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.followUps[0].priorProblemId")
                .isEqualTo(problem.toString())
                .jsonPath("$.followUps[0].checkId")
                .isEqualTo(next.getId().toString())
                .jsonPath("$.followUps[0].comparison")
                .isEqualTo("ABSENT")
                .jsonPath("$.followUps[0].itemVersion")
                .isEqualTo(Objects.requireNonNull(next.getRevision()))
                .jsonPath("$.followUps[0].problemId")
                .doesNotExist()
                .jsonPath("$.followUps[0].reviewedHead")
                .doesNotExist();
        marks.create(ws, next.getId(), CheckMarkKind.INCORRECT, scenarioAccountId, "Wrong comparison.");
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.followUps")
                .isEmpty()
                .jsonPath("$.summary")
                .isEqualTo(Objects.requireNonNull(prior.getSummary()));
    }

    @Test
    void onlyAConfirmedSharedMessageAppearsOnAnOperationalCheck(
            @Autowired MonitoredPullRequestData monitored, @Autowired FindingRepository findings) {
        reviewedPullRequest(monitored);
        var at = Instant.now().minusSeconds(30).truncatedTo(ChronoUnit.MICROS);
        var check = data.operationalResultWithCustody(
                scenario,
                CheckOutcome.NOT_MET,
                at,
                at,
                "version-" + UUID.randomUUID(),
                new HistoryCustody(true, false, List.of(), List.of(), List.of()));
        long ws = scenario.workspace().getId();
        var finding = findings.findSeen(ws, List.of(check.getId())).getFirst();
        assertThat(presentation.boundFeedback(check)).isEmpty();
        data.comment(check, finding);
        assertThat(presentation.boundFeedback(check)).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(finding.getId());
            assertThat(row.withdrawn()).isFalse();
            assertThat(row.deliveredAt()).isNotNull();
        });

        // A receipt without a readable provider copy gives the author no comment text.
        get("/practices/checks/" + check.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.feedback")
                .isEmpty();
        String opened = "/practices/checks/" + check.getId() + "/evidence/";
        get(opened + "HEADER")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.kind")
                .isEqualTo("HEADER")
                .jsonPath("$.source.title")
                .isEqualTo("Standing work")
                .jsonPath("$.version")
                .isEqualTo("b".repeat(40));

        get(opened + "COMMENT")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.kind")
                .isEqualTo("UNAVAILABLE");

        var other = data.scenario();
        var foreign = data.check(other, CheckOutcome.MET, Instant.now());
        get("/practices/checks/" + foreign.getId() + "/evidence/HEADER")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.kind")
                .isEqualTo("UNAVAILABLE");
    }

    @Test
    void foreignWorkspaceResultIsNotVisible() {
        var other = data.scenario();
        var r = data.check(other, CheckOutcome.MET, Instant.now());
        get("/practices/checks/" + r.getId()).expectStatus().isNotFound().expectBody(Void.class);
    }

    @Test
    void anotherDevelopersResultIsNotVisible() {
        var r = data.check(scenario, CheckOutcome.MET, Instant.now());
        var other = data.member(scenario.workspace().getId());
        http.get()
                .uri(root() + "/practices/checks/" + r.getId())
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + other.getId()))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldListOnlyTheCallersOwnResultsWhenAnotherMemberAsksForTheSameWork() {
        var own = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        var other = data.member(scenario.workspace().getId());
        String byItem = root() + "/practices/checks?itemId=" + own.getItemId();

        get("/practices/checks?itemId=" + own.getItemId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[*].id")
                .value(ids -> assertThat(ids.toString()).contains(own.getId().toString()));
        http.get()
                .uri(byItem)
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + other.getId()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[*].id")
                .value(ids ->
                        assertThat(ids.toString()).doesNotContain(own.getId().toString()));
    }

    @Test
    void shouldLabelEachListedResultByItsOutcomeCurrentnessAndOrigin() {
        var own = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        get("/practices/checks?itemId=" + own.getItemId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].outcomeLabel.code")
                .isEqualTo("practice.outcome.not-met")
                .jsonPath("$.content[0].outcomeLabel.text")
                .isEqualTo("Not met")
                .jsonPath("$.content[0].currentnessLabel.code")
                .value(code -> assertThat(code.toString()).startsWith("practice.currentness."))
                .jsonPath("$.content[0].originLabel.code")
                .value(code -> assertThat(code.toString()).startsWith("review.origin."));
    }

    @Test
    void currentAndReplacedResultsRemainInHistory() {
        data.check(scenario, CheckOutcome.MET, Instant.now().minusSeconds(60));
        data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        get("/practices/checks")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(2);
    }

    @Test
    void shouldShowOnlyTheOwnerTheReasonWhileTheIncorrectMarkIsActive() {
        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, Instant.now());
        var reason = "The change already has a regression test.";
        var detailPath = "/practices/checks/" + check.getId();
        var marksPath = root() + "/practices/reviews/checks/" + check.getId() + "/marks";
        var created = http.post()
                .uri(marksPath)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .bodyValue(Map.of("kind", "INCORRECT", "reason", reason))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(CheckMarkDTO.class)
                .returnResult()
                .getResponseBody();
        var mark = Objects.requireNonNull(created);

        var other = data.member(scenario.workspace().getId());
        http.get()
                .uri(root() + detailPath)
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + other.getId()))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        get(detailPath)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.outcome")
                .isEqualTo("NOT_MET")
                .jsonPath("$.markedIncorrectAt")
                .isNotEmpty()
                .jsonPath("$.markedIncorrectReason")
                .isEqualTo(reason);

        http.method(HttpMethod.DELETE)
                .uri(marksPath + "/" + mark.id())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .bodyValue(Map.of("reason", "The mark was applied to the wrong check."))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        get(detailPath)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.markedIncorrectAt")
                .value(value -> assertThat(value).isNull())
                .jsonPath("$.markedIncorrectReason")
                .value(value -> assertThat(value).isNull());
    }

    @Test
    void unauthenticatedRequestIsRejected() {
        http.get()
                .uri(root() + "/practices/checks")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }
}
