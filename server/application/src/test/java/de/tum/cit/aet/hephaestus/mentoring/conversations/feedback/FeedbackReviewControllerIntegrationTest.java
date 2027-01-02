package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

class FeedbackReviewControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    MonitoredPullRequestData monitored;

    @Autowired
    FindingRepository findings;

    @Autowired
    WebTestClient client;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    Scenario scenario;
    String route;
    String owner;

    @BeforeEach
    void prepare() {
        databaseTestUtils.cleanDatabase();
        scenario = monitored.of(data.scenario());
        monitored.openToEverybody(scenario);
        route = route(scenario);
        owner = ReviewIntegrationData.memberToken(scenario);
    }

    private static String route(Scenario target) {
        return "/workspaces/" + target.workspace().getWorkspaceSlug() + "/practices/reviews/feedback";
    }

    private WebTestClient.ResponseSpec get(String path, String token) {
        return client.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    private UUID post(Scenario target, Instant at) {
        var check = data.operationalCheck(target, CheckOutcome.NOT_MET, at);
        data.commentAt(check, at);
        return findings.findSeen(check.getWorkspaceId(), List.of(check.getId()))
                .getFirst()
                .getId();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"?sort=INVALID", "?tool=github", "?size=101", "?size=0", "?page=-1", "?page=30000000&size=100"})
    void shouldRejectUnknownFilterValuesAndInvalidPageBounds(String query) {
        get(route + query, owner).expectStatus().isBadRequest();
    }

    @Test
    void shouldRequireCurrentWorkspaceAdministrationForTheListAndEachAnswer() {
        var id = post(scenario, Instant.now());
        long ws = scenario.workspace().getId();
        var member = data.member(ws);
        String token = "mock-jwt-member-" + member.getId();
        for (String path : List.of(route, route + "/destinations", route + "/" + id)) {
            get(path, token).expectStatus().isForbidden();
        }
        for (String role : List.of("ADMIN", "MEMBER")) {
            assertThat(jdbc.update(
                            "UPDATE membership SET role=? WHERE workspace_id=? AND account_id=?",
                            role,
                            ws,
                            member.getId()))
                    .isOne();
            get(route + "/" + id, token).expectStatus().isEqualTo(role.equals("ADMIN") ? 200 : 403);
        }
        var other = data.inAnotherWorkspace(scenario);
        get(route(other) + "/" + id, ReviewIntegrationData.memberToken(other))
                .expectStatus()
                .isNotFound();
        get(route + "/" + UUID.randomUUID(), owner).expectStatus().isNotFound();
    }

    @Test
    void shouldFilterBeforePaginationAndApplyTheSameTimeAndLocationToCounts() {
        var at = Instant.parse("2026-01-03T00:00:00Z");
        post(scenario, at.minusSeconds(1));
        var first = post(monitored.another(scenario), at);
        post(monitored.another(scenario), at.plusSeconds(5));
        post(monitored.another(scenario), at.plusSeconds(10));
        var filter = "?from=" + at + "&to=" + at.plusSeconds(10) + "&tool=GITHUB";
        get(route + filter + "&size=1&page=1", owner)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(2)
                .jsonPath("$.content[0].id")
                .isEqualTo(first.toString());
        get(route + "/destinations" + filter, owner)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[0].count")
                .isEqualTo(2);
        for (String query : List.of("tool=GITLAB", "withdrawn=true")) {
            get(route + "?" + query, owner)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.totalElements")
                    .isEqualTo(0);
        }
    }

    @Test
    void shouldNotRevealAPersonalReviewOrItsAnswer() {
        var at = Instant.now();
        var id = post(scenario, at);
        var path = route + "/" + id;
        var before = get(path, owner)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        var personal = data.check(monitored.another(scenario), CheckOutcome.NOT_MET, at);
        var hidden = data.commentAt(personal, at);
        jdbc.update(
                """
            INSERT INTO feedback_response (id,workspace_id,account_id,finding_version_id,resolution,comment,created_at)
            VALUES (?, ?, ?, ?, 'NOT_APPLICABLE', 'This answer stays private.', clock_timestamp())
            """,
                UUID.randomUUID(),
                scenario.workspace().getId(),
                scenario.account().getId(),
                hidden);
        get(route + "/" + hidden, owner).expectStatus().isNotFound();
        get(route, owner)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1);
        assertThat(get(path, owner)
                        .expectStatus()
                        .isOk()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody())
                .isNotNull()
                .isEqualTo(before);
    }
}
