package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewTabCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PracticeKinds;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

class ReviewTabCountsIntegrationTest extends BaseIntegrationTest {
    private static final Instant AT = Instant.parse("2026-01-15T12:00:00Z");
    private static final List<String> FIELDS = List.of("reviews", "checks", "problems", "feedback");
    private static final List<String> LISTS = List.of("?", "/checks?", "/problems?openOnly=false&", "/feedback?");
    private static final ReviewTabCountsDTO EMPTY = new ReviewTabCountsDTO(0, 0, 0, 0);
    private static final ReviewTabCountsDTO ONE_EACH = new ReviewTabCountsDTO(1, 1, 1, 1);

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private FindingRepository findings;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient jdbc;

    @Autowired
    private SqlRequestTrace trace;

    @Autowired
    private WebTestClient http;

    private Scenario scenario;
    private BoardReviewRows rows;
    private String root;
    private String owner;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        rows = new BoardReviewRows(jdbc);
        root = "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews";
        owner = ReviewIntegrationData.memberToken(scenario);
    }

    @Test
    void shouldMatchTheTotalsOfEmptyListsInThisWorkspace() {
        seed(data.inAnotherWorkspace(scenario), AT);
        assertParity("", EMPTY);
    }

    @Test
    void shouldCountThePopulatedListsWithoutReadingTheirRows() {
        var ids = seed(scenario, AT);
        var scope = "reviewId=" + ids.getFirst();
        var counts = trace.measure(http, client -> body(get(client, "/tab-counts?" + scope, owner)));
        var totals = assertCounts(counts.value(), ONE_EACH);
        for (int index = 0; index < LISTS.size(); index++) {
            var list = body(get(http, LISTS.get(index) + "size=1&" + scope, owner));
            assertThat(list.path("totalElements").asLong()).isEqualTo(totals.get(index));
            assertThat(list.path("content").path(0).path("id").asString()).isEqualTo(ids.get(index));
        }
        assertThat(counts.sql().stream()
                        .filter(sql ->
                                sql.contains("SELECT count(*)") || sql.contains("count(*) AS count FROM filtered")))
                .hasSize(4);
        assertThat(counts.sql())
                .noneMatch(sql -> sql.contains("SELECT q.* FROM review")
                        || sql.contains("SELECT r.* FROM review_check")
                        || sql.contains("SELECT child.* FROM")
                        || sql.contains("SELECT f.* FROM filtered"));
    }

    @Test
    void shouldMatchTheListsForTheHalfOpenDateWindow() {
        seed(scenario, AT.minusSeconds(1));
        seed(data.onOtherWork(scenario), AT);
        seed(data.onOtherWork(scenario), AT.plusSeconds(60));
        assertParity("from=" + AT + "&to=" + AT.plusSeconds(60), ONE_EACH);
    }

    @Test
    void shouldMatchTheListsForTheSelectedPractice() {
        var practice = versions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                "another-practice",
                PracticeKinds.of(scenario.item().getKind()),
                DefinitionTestFixtures.definition(),
                null,
                0,
                scenario.account().getId()));
        seed(scenario, AT);
        seed(new Scenario(scenario.workspace(), scenario.account(), practice, scenario.item()), AT);
        assertParity("practiceSlug=" + scenario.practice().getSlug(), ONE_EACH);
    }

    @Test
    void shouldApplyTheSelectedResultToTheProblemsTab() {
        var selected = seed(scenario, AT);
        seed(data.onOtherWork(scenario), AT.plusSeconds(1));
        assertParity("checkId=" + selected.get(1), new ReviewTabCountsDTO(2, 2, 1, 2));
    }

    @Test
    void shouldCountOnlyTheSummaryOfABoardReview() {
        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, AT);
        rows.asBoardReview(check.getReviewId());
        var scope = "reviewId=" + check.getReviewId();

        assertParity(scope, new ReviewTabCountsDTO(1, 0, 0, 0));
        get(http, "?" + scope, owner)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].id")
                .isEqualTo(check.getReviewId().toString())
                .jsonPath("$.content[0].contentState")
                .isEqualTo("HIDDEN");
        assertParity(scope + "&practiceSlug=" + scenario.practice().getSlug(), EMPTY);
    }

    @Test
    void shouldRefuseTheSameWorkspaceMemberAsTheLists() {
        var ids = seed(scenario, AT);
        var member = data.member(scenario.workspace().getId());
        var token = "mock-jwt-member-" + member.getId();
        var scope = "reviewId=" + ids.getFirst();
        for (var list : LISTS) {
            get(http, list + scope, token).expectStatus().isForbidden().expectBody(Void.class);
        }
        get(http, "/tab-counts?" + scope, token).expectStatus().isForbidden().expectBody(Void.class);
    }

    private List<String> seed(Scenario target, Instant at) {
        return withFeedback(data.operationalCheck(target, CheckOutcome.NOT_MET, at));
    }

    private List<String> withFeedback(ReviewCheck check) {
        var problem = findings.findSeen(check.getWorkspaceId(), List.of(check.getId()))
                .getFirst();
        var feedback = rows.feedback(check.getReviewId(), check, "PRACTICE_PAGE", "READY", null, false);
        return List.of(
                check.getReviewId().toString(),
                check.getId().toString(),
                problem.requireProblemId().toString(),
                feedback.toString());
    }

    private void assertParity(String scope, ReviewTabCountsDTO expected) {
        var totals = assertCounts(body(get(http, "/tab-counts?" + scope, owner)), expected);
        for (int index = 0; index < LISTS.size(); index++) {
            get(http, LISTS.get(index) + "size=1&" + scope, owner)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.totalElements")
                    .isEqualTo(totals.get(index));
        }
    }

    private static List<Long> assertCounts(JsonNode body, ReviewTabCountsDTO expected) {
        assertThat(body.propertyNames()).containsExactlyInAnyOrderElementsOf(FIELDS);
        var totals = FIELDS.stream().map(field -> body.path(field).asLong()).toList();
        assertThat(totals)
                .containsExactly(expected.reviews(), expected.checks(), expected.problems(), expected.feedback());
        return totals;
    }

    private WebTestClient.ResponseSpec get(WebTestClient client, String path, String token) {
        return client.get()
                .uri(root + path)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    private static JsonNode body(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(response.expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }
}
