package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewTabCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

class ReviewTabCountsIntegrationTest extends BaseIntegrationTest {
    private Instant at;
    private static final List<String> FIELDS = List.of("reviews", "checks", "findings", "feedback");
    private static final List<String> LISTS = List.of("?", "/feedback?");
    private static final ReviewTabCountsDTO EMPTY = new ReviewTabCountsDTO(0, 0, 0, 0);
    private static final ReviewTabCountsDTO ONE_EACH = new ReviewTabCountsDTO(1, 1, 1, 1);

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData monitored;

    @Autowired
    private Clock clock;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient jdbc;

    @Autowired
    private SqlRequestTrace trace;

    @Autowired
    private WebTestClient http;

    private Scenario scenario;
    private String root;
    private String owner;

    @BeforeEach
    void setUp() {
        scenario = monitored.of(data.scenario());
        at = clock.instant().minus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        assertThat(jdbc.sql("""
            UPDATE github.connected_repository SET visibility_class='WORKSPACE',proof_state='PROVEN',
                proof_reason='PUBLIC_ON_PROVIDER',repository_visibility_confirmed_at=statement_timestamp(),
                public_observation_at=statement_timestamp(),%s WHERE workspace_id=:ws
            """.formatted(WITH_CURRENT_ACCESS))
                        .param("ws", scenario.workspace().getId())
                        .update())
                .isPositive();
        root = "/workspaces/" + scenario.workspace().getWorkspaceSlug();
        owner = ReviewIntegrationData.memberToken(scenario);
    }

    @Test
    void shouldMatchTheTotalsOfEmptyListsInThisWorkspace() {
        seed(data.inAnotherWorkspace(scenario), at);
        assertParity("", EMPTY);
    }

    @Test
    void shouldCountThePopulatedListsWithoutReadingTheirRows() {
        var ids = seed(scenario, at);
        var scope = "reviewId=" + ids.getFirst();
        var counts = trace.measure(http, client -> body(get(client, "/tab-counts?" + scope, owner)));
        var totals = assertCounts(counts.value(), ONE_EACH);
        for (int index = 0; index < LISTS.size(); index++) {
            var list = body(get(http, LISTS.get(index) + "size=1&" + scope, owner));
            assertThat(list.path("totalElements").asLong()).isEqualTo(totals.get(index));
            assertThat(list.path("content").path(0).path("id").asString()).isEqualTo(ids.get(index));
        }
        assertWorkLists(ONE_EACH);
        assertThat(counts.sql())
                .anyMatch(sql -> sql.contains("count(DISTINCT c.criterion_id)"))
                .anyMatch(sql -> sql.contains("SELECT f.item_id, count(*)"));
        assertThat(counts.sql())
                .noneMatch(sql -> sql.contains("SELECT q.* FROM review")
                        || sql.contains("SELECT c.* FROM reviews.review_check")
                        || sql.contains("SELECT child.* FROM")
                        || sql.contains("SELECT f.* FROM filtered"));
    }

    @Test
    void shouldMatchTheListsForTheHalfOpenDateWindow() {
        seed(scenario, at.minusSeconds(1));
        seed(monitored.another(scenario), at);
        seed(monitored.another(scenario), at.plusSeconds(60));
        assertParity("from=" + at + "&to=" + at.plusSeconds(60), new ReviewTabCountsDTO(1, 3, 3, 1));
    }

    @Test
    void shouldMatchTheListsForTheSelectedPractice() {
        seed(scenario, at);
        seed(data.onOtherPractice(monitored.another(scenario)), at);
        assertParity("practiceSlug=" + scenario.practice().key(), new ReviewTabCountsDTO(1, 2, 2, 1));
    }

    @Test
    void shouldCountTheLastNinetyDaysAcrossReviewsOnlyForTheWorkTabs() {
        var selected = seed(scenario, at);
        seed(monitored.another(scenario), at.plusSeconds(1));
        seed(monitored.another(scenario), at.minus(91, ChronoUnit.DAYS));
        assertParity("reviewId=" + selected.getFirst(), new ReviewTabCountsDTO(1, 2, 2, 1));
    }

    @Test
    void shouldCountOnlyTheSummaryOfABoardReview() {
        var review = data.answered(scenario, at, ReviewAudience.BOARD);
        var scope = "reviewId=" + review.getId();

        assertParity(scope, new ReviewTabCountsDTO(1, 0, 0, 0));
        get(http, "?" + scope, owner)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].id")
                .isEqualTo(review.getId().toString())
                .jsonPath("$.content[0].contentState")
                .isEqualTo("HIDDEN");
        assertParity(scope + "&practiceSlug=" + scenario.practice().key(), EMPTY);
    }

    @Test
    void shouldRefuseTheSameWorkspaceMemberAsTheLists() {
        var ids = seed(scenario, at);
        var member = data.member(scenario.workspace().getId());
        var token = "mock-jwt-member-" + member.getId();
        var scope = "reviewId=" + ids.getFirst();
        for (var list : LISTS) {
            get(http, list + scope, token).expectStatus().isForbidden().expectBody(Void.class);
        }
        get(http, "/tab-counts?" + scope, token).expectStatus().isForbidden().expectBody(Void.class);
    }

    private List<String> seed(Scenario target, Instant at) {
        var review = data.answered(target, at, ReviewAudience.OPERATIONAL);
        var version = data.commentAt(review, at);
        return List.of(review.getId().toString(), version.toString());
    }

    private void assertWorkLists(ReviewTabCountsDTO expected) {
        var questions = body(workList("questions?work=EVERYONE")).path("questions");
        long count = 0;
        for (var question : questions.values()) {
            var work = question.path("work");
            for (var key : List.of("met", "partlyMet", "notMet", "inconclusive", "notApplicable"))
                count += work.path(key).asLong();
        }
        assertThat(count).isEqualTo(expected.checks());
        var findings = body(workList("findings?work=EVERYONE"));
        assertThat(findings.path("nextCursor").isMissingNode()
                        || findings.path("nextCursor").isNull())
                .isTrue();
        assertThat(findings.path("content").size()).isEqualTo(expected.findings());
    }

    private WebTestClient.ResponseSpec workList(String path) {
        return http.get()
                .uri(root + "/reviews/" + path)
                .headers(h -> h.setBearerAuth(owner))
                .exchange();
    }

    private void assertParity(String scope, ReviewTabCountsDTO expected) {
        var totals = assertCounts(body(get(http, "/tab-counts?" + scope, owner)), expected);
        assertWorkLists(expected);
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
                .containsExactly(expected.reviews(), expected.checks(), expected.findings(), expected.feedback());
        return List.of(expected.reviews(), expected.feedback());
    }

    private WebTestClient.ResponseSpec get(WebTestClient client, String path, String token) {
        return client.get()
                .uri(root + "/practices/reviews" + path)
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
